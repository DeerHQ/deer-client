package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.RowSink;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.EngineTableWriter;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Copia una tabella o una query di una connessione nel database di una
 * query federata, come {@code schema.tabella}: la lettura è in streaming
 * dalla sessione d'origine, con il limite di righe del dialetto d'origine; la
 * scrittura passa dallo scrittore in blocco del motore locale. Alla fine la
 * tabella ha un commento che dice da dove viene e quando è stata presa, e la
 * copia si ricorda in {@link LocalDataStore} per aggiornarla. Una copia
 * interrotta non lascia una tabella a metà, e un aggiornamento che non riesce
 * lascia la copia di prima, con la sua data e le sue righe.
 *
 * <p>Il motore non va mai in rete: niente estensioni che leggono un altro
 * database, solo JDBC dalla sessione d'origine.
 */
public final class FederatedCopy {
    private final AtomicLong rows = new AtomicLong();
    private volatile DatabaseSession source;
    private volatile boolean cancelled;

    /**
     * Che cosa copiare.
     *
     * @param sourceProfile la connessione d'origine
     * @param sql la query da leggere (una tabella è {@code SELECT * FROM tabella})
     * @param schema lo schema nel database federato
     * @param table la tabella nel database federato
     * @param rowLimit il massimo di righe, 0 per tutte
     */
    public record Spec(ConnectionProfile sourceProfile, String sql, String schema, String table, int rowLimit) {}

    /** Le righe copiate fin qui. */
    public long rows() {
        return rows.get();
    }

    /** Ferma la copia: la lettura si interrompe e la tabella torna quella di prima, se c'era. */
    public void cancel() {
        cancelled = true;
        DatabaseSession s = source;
        if (s != null) {
            s.cancel();
        }
    }

    /** Lo schema proposto per una connessione: il suo nome in minuscolo, con {@code _} al posto dei segni. */
    public static String schemaFor(ConnectionProfile profile) {
        String s = profile.name().toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}_]+", "_")
                .replaceAll("^_+|_+$", "");
        return s.isEmpty() ? "origine" : Character.isDigit(s.charAt(0)) ? "c_" + s : s;
    }

    /**
     * Il nome di una tabella scritta come in una query, senza schema né virgolette: di
     * {@code "public"."clienti.oggi"} è {@code clienti.oggi}. Virgolette doppie, accenti gravi e
     * parentesi quadre, con il segno di chiusura raddoppiato dentro il nome; un nome ancora a metà
     * vale per ciò che c'è.
     */
    static String tableName(String qualified) {
        String t = qualified.strip();
        String last = "";
        int i = 0;
        while (i < t.length()) {
            StringBuilder part = new StringBuilder();
            char open = t.charAt(i);
            if (open == '"' || open == '`' || open == '[') {
                char close = open == '[' ? ']' : open;
                i++;
                while (i < t.length()) {
                    char c = t.charAt(i++);
                    if (c != close) {
                        part.append(c);
                    } else if (i < t.length() && t.charAt(i) == close) {
                        part.append(c);
                        i++;
                    } else {
                        break;
                    }
                }
            }
            while (i < t.length() && t.charAt(i) != '.') {
                part.append(t.charAt(i++));
            }
            last = part.toString().strip();
            i++;
            while (i < t.length() && Character.isWhitespace(t.charAt(i))) {
                i++;
            }
        }
        return t.endsWith(".") ? "" : last;
    }

    /**
     * Il nome proposto per una copia: {@code name}, o {@code name_2} e così via se nello schema c'è già
     * la copia di un'altra origine, che andrebbe persa. Per la stessa origine il nome resta: è un
     * aggiornamento.
     *
     * @param copies le copie che ci sono già
     * @param sourceId il profilo d'origine
     * @param sql la query della copia nuova
     */
    static String freeName(List<LocalDataStore.Copy> copies, String schema, String name, String sourceId,
            String sql) {
        String free = name;
        for (int n = 2; taken(copies, schema, free, sourceId, sql); n++) {
            free = name + "_" + n;
        }
        return free;
    }

    private static boolean taken(List<LocalDataStore.Copy> copies, String schema, String name, String sourceId,
            String sql) {
        return copies.stream().anyMatch(c -> c.schema().equalsIgnoreCase(schema) && c.table().equalsIgnoreCase(name)
                && !(c.sourceProfileId().equals(sourceId) && c.sql().equals(sql)));
    }

    /** La query che legge davvero, con il limite nel dialetto d'origine. */
    public static String limitedSql(AppContext app, Spec spec) {
        var plugin = app.plugins().byId(spec.sourceProfile().driverId()).orElseThrow();
        String sql = deer.client.db.DatabasePlugin.stripTerminator(spec.sql());
        return spec.rowLimit() > 0 ? plugin.limitQuery(sql, spec.rowLimit()) : sql;
    }

    /**
     * Esegue la copia. Va chiamato dal thread dell'interfaccia, che può
     * chiedere la password della connessione d'origine.
     *
     * @param federation il profilo del database federato
     * @return le righe copiate
     */
    public CompletableFuture<Long> run(AppContext app, LocalEngine.Engine engine, ConnectionProfile federation,
            Spec spec) {
        if (deer.client.core.ReadOnlyMode.isOn()) {
            return CompletableFuture.failedFuture(new deer.client.engine.ReadOnlyModeException("transfer",
                    "la copia nel database federato"));
        }
        String sql = limitedSql(app, spec);
        return app.sessions().connect(spec.sourceProfile()).thenCompose(session -> {
            source = session;
            if (cancelled) {
                return CompletableFuture.failedFuture(new DatabaseException(I18n.t("federation.cancelled")));
            }
            Connection c;
            try {
                c = LocalEngine.open(app, engine, federation);
            } catch (SQLException | DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
            EngineTableWriter writer = new EngineTableWriter(c, engine.plugin(), engine.files(), spec.schema(),
                    spec.table());
            RowSink sink = new RowSink() {
                @Override
                public void start(List<ColumnInfo> columns) throws IOException {
                    checkCancelled();
                    writer.start(columns);
                }

                @Override
                public void row(List<Object> values) throws IOException {
                    checkCancelled();
                    writer.row(values);
                    rows.incrementAndGet();
                }

                @Override
                public void end() throws IOException {
                    writer.end();
                }
            };
            ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), false)
                    .withWholeValues(true);
            return session.stream(sql, exec, sink).handleAsync((n, error) -> {
                try {
                    if (error != null) {
                        writer.discard();
                        throw error instanceof CompletionException ce ? ce : new CompletionException(error);
                    }
                    String when = LocalDateTime.now().format(DataFilesDialog.WHEN);
                    // Il commento sta nella stessa transazione delle righe: si conferma alla chiusura.
                    comment(c, engine, spec, when, n);
                    writer.close();
                    // Nella coda del file, che la chiusura dell'app aspetta.
                    LocalDataStore.changing(app.writes(), LocalDataStore.path(app),
                            () -> LocalDataStore.update(app, s -> {
                                var f = s.federation(federation.id()).orElse(new LocalDataStore.Federation(
                                        federation.id(), List.of(), List.of()));
                                return s.with(f.withCopy(new LocalDataStore.Copy(spec.schema(), spec.table(),
                                        spec.sourceProfile().id(), spec.sql(), spec.rowLimit(), when, n)));
                            })).join();
                    return n;
                } catch (IOException e) {
                    throw new CompletionException(e);
                } finally {
                    try {
                        c.close();
                    } catch (SQLException ignored) {
                        // La copia è già scritta o già scartata.
                    }
                }
            }, app.background());
        });
    }

    /** La sessione dimentica un annullamento arrivato prima che cominci a eseguire. */
    private void checkCancelled() throws IOException {
        if (cancelled) {
            throw new IOException(I18n.t("federation.cancelled"));
        }
    }

    /** Il commento della tabella: copia locale di quale connessione, quando, quante righe. */
    private static void comment(Connection c, LocalEngine.Engine engine, Spec spec, String when, long n) {
        String text = I18n.t("federation.comment", spec.sourceProfile().name(), when, n,
                spec.rowLimit() > 0 && n >= spec.rowLimit() ? " " + I18n.t("federation.commentLimited", spec.rowLimit())
                        : "");
        engine.plugin().commentSql(new MetaNode(MetaKind.TABLE, spec.table(), null, spec.schema(), null, null, "",
                false), text).ifPresent(sql -> {
                    try (Statement st = c.createStatement()) {
                        st.execute(sql);
                    } catch (SQLException ignored) {
                        // Il commento è un promemoria: l'ora resta comunque nelle copie locali.
                    }
                });
    }
}
