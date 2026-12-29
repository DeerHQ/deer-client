package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Le pagine della scheda Dati di una tabella lette per chiave primaria
 * (keyset): la prima pagina chiede {@code pageSize + 1} righe ordinate per
 * chiave, le successive quelle con chiave maggiore dell'ultima mostrata.
 * Così il database manda solo le righe che servono (non 5.000 alla prima
 * richiesta), e le pagine restano stabili: nessuna riga persa o ripetuta,
 * anche se tra una pagina e l'altra passa del tempo.
 *
 * <p>Vale solo per le query generate dalla scheda Dati, mai per quelle
 * scritte dall'utente, e solo se:
 * <ul>
 *   <li>l'oggetto è una tabella con chiave primaria nota;</li>
 *   <li>l'utente non ha scelto un ordine (campo ORDER BY o intestazioni):
 *       allora l'ordine è quello della chiave;</li>
 *   <li>le colonne della chiave hanno tipi che si confrontano in modo esatto
 *       (interi, decimali, testo, {@code OTHER} come {@code uuid}): niente
 *       virgola mobile, date, binari o LOB;</li>
 *   <li>il plugin dice che l'ordine e il confronto delle colonne della chiave
 *       seguono le stesse regole ({@link DatabasePlugin#keysetOrders}).</li>
 * </ul>
 * Negli altri casi chi la usa resta al modo di prima.
 *
 * @param plugin il plugin del database, per il dialetto del limite e il quoting
 * @param table la tabella
 * @param where il filtro scritto dall'utente, con o senza {@code WHERE}; vuoto se non c'è
 * @param key le colonne della chiave primaria, in ordine
 */
public record KeysetPaging(DatabasePlugin plugin, MetaNode table, String where, List<ColumnDef> key) {

    public KeysetPaging {
        where = where == null ? "" : where.strip();
        key = List.copyOf(key);
        if (key.isEmpty()) {
            throw new IllegalArgumentException("Serve almeno una colonna chiave");
        }
    }

    /**
     * Le pagine per chiave della tabella, se si possono usare.
     *
     * @param plugin il plugin del database
     * @param info la struttura della tabella, o {@code null} se non è ancora nota
     * @param where il filtro dell'utente
     * @param orderBy l'ordine scelto dall'utente; se non è vuoto le pagine per chiave non si usano
     * @return le pagine per chiave, o vuoto se si resta al modo di prima
     */
    public static Optional<KeysetPaging> of(DatabasePlugin plugin, TableInfo info, String where, String orderBy) {
        if (info == null || info.table().kind() != MetaKind.TABLE || info.primaryKey().isEmpty()
                || (orderBy != null && !orderBy.isBlank())) {
            return Optional.empty();
        }
        List<ColumnDef> key = new ArrayList<>();
        for (String name : info.primaryKey()) {
            Optional<ColumnDef> column = info.column(name);
            if (column.isEmpty() || !comparable(column.get().jdbcType()) || !plugin.keysetOrders(column.get(), info)) {
                return Optional.empty();
            }
            key.add(column.get());
        }
        return Optional.of(new KeysetPaging(plugin, info.table(), where, key));
    }

    /**
     * Vero se la struttura, da sola, permette le pagine per chiave in almeno
     * una sessione. Non tocca il database: la risposta della sessione la dà
     * {@link DatabaseSession#keysetPaging}, che può ancora dire di no.
     */
    public static boolean possible(DatabasePlugin plugin, TableInfo info, String where, String orderBy) {
        return info != null && of(plugin, info.withBinaryTextOrder(true), where, orderBy).isPresent();
    }

    /** I tipi che si confrontano in modo esatto, nello stesso modo nell'ordine e nel filtro. */
    static boolean comparable(int jdbcType) {
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.NUMERIC, Types.DECIMAL,
                    Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR, Types.OTHER -> true;
            default -> false;
        };
    }

    /** L'ordine delle pagine: le colonne della chiave, crescenti. */
    public String orderBy() {
        return String.join(", ", key.stream().map(c -> plugin.quoteIdentifier(c.name())).toList());
    }

    /**
     * La prima pagina: {@code pageSize + 1} righe ordinate per chiave; la riga
     * in più dice se ce ne sono altre.
     */
    public BoundStatement first(int pageSize) {
        String filter = plugin.escapeJdbcOperators(where);
        return new BoundStatement(plugin.dataQuery(table, filter, orderBy(), Math.max(1, pageSize) + 1), List.of());
    }

    /**
     * La pagina dopo la riga {@code last}: le righe con chiave maggiore, con
     * lo stesso filtro e lo stesso ordine.
     *
     * @param columns le colonne del risultato, per trovare la chiave nella riga
     * @param last l'ultima riga mostrata, con i valori letti dal database (non mascherati)
     * @throws DatabaseException se la riga non contiene tutta la chiave
     */
    public BoundStatement after(List<ColumnInfo> columns, List<Object> last, int pageSize) throws DatabaseException {
        List<Object> values = new ArrayList<>();
        for (ColumnDef column : key) {
            int index = indexOf(columns, column.name());
            if (index < 0 || index >= last.size()) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.KEYSET_NOT_IN_RESULT, column.name()));
            }
            Object read = last.get(index);
            // Con i tipi per valore, il testo intero letto fa da chiave anche in una colonna numerica.
            Object value = plugin.typesValues() && read instanceof String && !ValueFormatter.isPreview(read)
                    ? read : DataEditor.bindable(read, column, plugin);
            if (value == null || value instanceof BoundStatement.Typed t && t.value() == null) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.KEYSET_EMPTY, column.name()));
            }
            values.add(value);
        }
        // (k1 > ?) OR (k1 = ? AND k2 > ?) OR ...: niente confronti tra tuple, che non tutti i motori hanno.
        List<String> alternatives = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        for (int i = 0; i < key.size(); i++) {
            List<String> parts = new ArrayList<>();
            for (int j = 0; j < i; j++) {
                parts.add(plugin.quoteIdentifier(key.get(j).name()) + " = " + plugin.keyParameter(key.get(j)));
                params.add(values.get(j));
            }
            parts.add(plugin.quoteIdentifier(key.get(i).name()) + " > " + plugin.keyParameter(key.get(i)));
            params.add(values.get(i));
            alternatives.add(parts.size() == 1 ? parts.getFirst() : "(" + String.join(" AND ", parts) + ")");
        }
        String after = String.join(" OR ", alternatives);
        String user = plugin.escapeJdbcOperators(stripWhere(where));
        // Chiude la parentesi su una riga nuova per tenerla fuori da un eventuale commento finale.
        String condition = user.isEmpty() ? after : "(" + user + "\n)\nAND (" + after + ")";
        return new BoundStatement(plugin.dataQuery(table, condition, orderBy(), Math.max(1, pageSize) + 1), params);
    }

    /** Una pagina e l'ultima riga con la chiave intera, se c'è ancora una pagina. */
    public record Page(ExecutionResult.Rows rows, List<Object> last) {}

    /** Le colonne da leggere intere nell'ultima riga della pagina. */
    BitSet keyIndexes(List<ColumnInfo> columns) {
        BitSet indexes = new BitSet(columns.size());
        for (ColumnDef column : key) {
            int index = indexOf(columns, column.name());
            if (index >= 0) {
                indexes.set(index);
            }
        }
        return indexes;
    }

    private static int indexOf(List<ColumnInfo> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).label().equals(name)) {
                return i;
            }
        }
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).label().equalsIgnoreCase(name)) {
                return i;
            }
        }
        return -1;
    }

    private static String stripWhere(String text) {
        String s = text.strip();
        if (s.length() >= 5 && s.substring(0, 5).toUpperCase(Locale.ROOT).equals("WHERE")
                && (s.length() == 5 || Character.isWhitespace(s.charAt(5)))) {
            return s.substring(5).strip();
        }
        return s;
    }
}
