package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.JdbcMetadata;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Cerca un testo nelle colonne di tutte le tabelle di uno schema, senza
 * distinguere maiuscole e minuscole ({@code UPPER(c) LIKE UPPER('%testo%')}).
 * Le colonne che non sono testo si convertono come dice il plugin
 * ({@link DatabasePlugin#searchableText}). Gira su una connessione in più della sessione, così
 * l'editor resta libero; ogni tabella legge al massimo un certo numero di
 * righe. Una colonna che il server non sa confrontare si lascia fuori; una
 * tabella che dà errore (permessi, blocchi) si segnala e si salta. {@link #cancel()} ferma la ricerca.
 *
 * <p>Il testo si cerca alla lettera: {@code %} e {@code _} non sono caratteri jolly ({@link
 * DatabasePlugin#containsPattern}).
 */
public final class DataSearch {

    /**
     * Il risultato di una tabella.
     *
     * @param table la tabella
     * @param rows righe trovate, al massimo il limite
     * @param more vero se il conteggio si è fermato al limite, e le righe sono di più
     * @param query la query che le mostra tutte, da aprire nell'editor
     * @param error l'errore, vuoto se la ricerca è andata
     * @param reason il motivo di un errore del client; {@code null} per un errore del database
     */
    public record Hit(MetaNode table, long rows, boolean more, String query, String error,
            Explanation reason) {
        /** Un risultato senza un motivo del client. */
        public Hit(MetaNode table, long rows, String query, String error) {
            this(table, rows, false, query, error, null);
        }
    }

    private final DatabaseSession session;
    private final AtomicReference<Statement> running = new AtomicReference<>();
    private volatile boolean cancelled;

    public DataSearch(DatabaseSession session) {
        this.session = session;
    }

    /** Ferma la ricerca. */
    public void cancel() {
        cancelled = true;
        Statement st = running.get();
        if (st != null) {
            try {
                st.cancel();
            } catch (SQLException ignored) {
                // Il driver non sa annullare: la ricerca si ferma alla tabella successiva.
            }
        }
    }

    /** Le lettere che il testo di un numero può avere: l'esponente, {@code NaN} e {@code Infinity}. */
    private static final String NUMBER_LETTERS = "eEnNaAiIfFtTyY";

    /**
     * Falso se nessun numero può contenere il testo: «Roma» in una colonna di
     * interi non c'è, e non si converte ogni riga per scoprirlo.
     */
    static boolean mayContain(ColumnDef column, String text) {
        return switch (column.jdbcType()) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.NUMERIC, Types.DECIMAL ->
                    text.codePoints().noneMatch(c -> Character.isLetter(c) && NUMBER_LETTERS.indexOf(c) < 0);
            default -> true;
        };
    }

    /**
     * La condizione di ricerca su alcune colonne, senza {@code WHERE}.
     *
     * @param columns le espressioni di {@link DatabasePlugin#searchableText}
     * @return per esempio {@code UPPER("nome") LIKE UPPER('%ros%') OR ...}
     */
    public static String condition(DatabasePlugin plugin, List<String> columns, String text) {
        // Il letterale lo scrive il plugin, che conosce gli escape del motore: questa
        // condizione finisce nella query mostrata all'utente e aperta nell'editor.
        DatabasePlugin.ContainsPattern like = plugin.containsPattern(text);
        String literal = plugin.stringLiteral(like.pattern());
        return String.join(" OR ", columns.stream()
                .map(c -> "UPPER(" + c + ") LIKE UPPER(" + literal + ")" + like.escape()).toList());
    }

    /**
     * La stessa condizione con un parametro per colonna al posto del testo:
     * è quella che la ricerca esegue, così il testo non entra mai nell'SQL.
     *
     * @return per esempio {@code UPPER("nome") LIKE UPPER(?) OR ...}
     */
    static String parameterCondition(DatabasePlugin plugin, List<String> columns, String text) {
        String escape = plugin.containsPattern(text).escape();
        return String.join(" OR ", columns.stream().map(c -> "UPPER(" + c + ") LIKE UPPER(?)" + escape).toList());
    }

    /**
     * Cerca.
     *
     * @param catalog catalogo, o {@code null}
     * @param schema schema, o {@code null} per i database senza schemi
     * @param text il testo, non vuoto
     * @param limitPerTable righe massime lette da ogni tabella
     * @param onTable riceve il risultato di ogni tabella con almeno una riga o un errore, da un thread in background
     * @return tutti i risultati con almeno una riga o un errore
     */
    public CompletableFuture<List<Hit>> run(String catalog, String schema, String text, int limitPerTable,
            Consumer<Hit> onTable) {
        if (text == null || text.isBlank()) {
            return CompletableFuture.failedFuture(new ExplainedDatabaseException(
                    Explanation.of(EngineProblem.SEARCH_EMPTY)));
        }
        int limit = Math.max(1, limitPerTable);
        DatabasePlugin plugin = session.plugin();
        return CompletableFuture.supplyAsync(() -> {
            List<Hit> hits = new ArrayList<>();
            try (SideConnection.Lease lease = session.leaseSideConnection()) {
                Connection c = lease.connection();
                List<MetaNode> tables;
                Map<String, List<ColumnDef>> columns;
                try {
                    DatabaseMetaData md = c.getMetaData();
                    tables = JdbcMetadata.tables(md, catalog, schema);
                    columns = plugin.dataSearchColumns(md, catalog, schema, tables);
                } catch (SQLException e) {
                    lease.failed(e);
                    throw e;
                }
                for (MetaNode table : tables) {
                    if (cancelled) {
                        break;
                    }
                    List<String> text0 = columns.getOrDefault(table.name(), List.of()).stream()
                            .filter(col -> !plugin.columnTypesBind() || mayContain(col, text))
                            .flatMap(col -> plugin.searchableText(col).stream()).toList();
                    if (text0.isEmpty()) {
                        continue;
                    }
                    Hit hit = searchTable(lease, plugin, table, text0, text, limit);
                    if (hit.rows() > 0 || !hit.error().isEmpty()) {
                        hits.add(hit);
                        onTable.accept(hit);
                    }
                }
            } catch (SQLException | DatabaseException e) {
                throw new CompletionException(e instanceof DatabaseException d ? d : DatabaseException.of(
                        (SQLException) e));
            }
            if (cancelled) {
                throw new CompletionException(new ExplainedDatabaseException(
                        Explanation.of(EngineProblem.SEARCH_CANCELLED)));
            }
            return List.copyOf(hits);
        }, r -> Thread.ofVirtual().name("ricerca-dati").start(r));
    }

    private Hit searchTable(SideConnection.Lease lease, DatabasePlugin plugin, MetaNode table, List<String> columns,
            String text, int limit) {
        String open;
        try {
            open = plugin.dataQuery(table, condition(plugin, columns, text), "", 0);
        } catch (IllegalArgumentException e) {
            return new Hit(table, 0, false, "", e.getMessage(), Explanation.find(e).orElse(null));
        }
        try {
            return count(lease, plugin, table, columns, text, limit, open);
        } catch (SQLException | RuntimeException e) {
            // L'errore di una tabella resta nel suo risultato: se è caduta la connessione, non si riusa.
            lease.failed(e);
            if (cancelled) {
                return new Hit(table, 0, open, "");
            }
            recover(lease);
            List<String> good = comparable(lease, plugin, table, columns, text);
            if (!good.isEmpty() && good.size() < columns.size()) {
                return searchTable(lease, plugin, table, good, text, limit);
            }
            return new Hit(table, 0, open, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private Hit count(SideConnection.Lease lease, DatabasePlugin plugin, MetaNode table, List<String> columns,
            String text, int limit, String open) throws SQLException {
        // Una riga oltre il limite dice se ce ne sono altre.
        int read = limit == Integer.MAX_VALUE ? limit : limit + 1;
        try (PreparedStatement st = prepare(lease, plugin.dataSearchQuery(table,
                parameterCondition(plugin, columns, text), read), columns.size(), plugin.containsPattern(text).pattern())) {
            running.set(st);
            st.setMaxRows(read);
            long n = 0;
            try (ResultSet rs = st.executeQuery()) {
                while (n < read && rs.next()) {
                    n++;
                }
            }
            return new Hit(table, Math.min(n, limit), n > limit, open, "", null);
        } finally {
            running.set(null);
        }
    }

    private static PreparedStatement prepare(SideConnection.Lease lease, String sql, int params, String pattern)
            throws SQLException {
        PreparedStatement st = lease.connection().prepareStatement(sql);
        try {
            for (int i = 1; i <= params; i++) {
                st.setString(i, pattern);
            }
            return st;
        } catch (SQLException | RuntimeException e) {
            st.close();
            throw e;
        }
    }

    /**
     * Le colonne che il server sa confrontare, provate una alla volta dopo un
     * errore. {@code 1 = 0} non legge righe: risponde sui tipi, non sui dati. Vuoto
     * se la tabella non si legge comunque, e allora l'errore è suo.
     */
    private List<String> comparable(SideConnection.Lease lease, DatabasePlugin plugin, MetaNode table,
            List<String> columns, String text) {
        String pattern = plugin.containsPattern(text).pattern();
        if (columns.size() < 2 || !accepts(lease, plugin.dataSearchQuery(table, "1 = 0", 1), 0, pattern)) {
            return List.of();
        }
        return columns.stream().filter(c -> !cancelled && accepts(lease, plugin.dataSearchQuery(table,
                "1 = 0 AND (" + parameterCondition(plugin, List.of(c), text) + ")", 1), 1, pattern)).toList();
    }

    private boolean accepts(SideConnection.Lease lease, String sql, int params, String pattern) {
        try (PreparedStatement st = prepare(lease, sql, params, pattern)) {
            running.set(st);
            st.executeQuery().close();
            return true;
        } catch (SQLException | RuntimeException e) {
            lease.failed(e);
            recover(lease);
            return false;
        } finally {
            running.set(null);
        }
    }

    /** Senza auto-commit un errore può far fallire la transazione: le letture dopo ne cominciano un'altra. */
    private static void recover(SideConnection.Lease lease) {
        try {
            if (!lease.connection().getAutoCommit()) {
                lease.connection().rollback();
            }
        } catch (SQLException e) {
            lease.failed(e);
        }
    }
}
