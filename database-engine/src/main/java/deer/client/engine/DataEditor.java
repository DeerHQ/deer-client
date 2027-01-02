package deer.client.engine;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.ArrayElements;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.DbProblem;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.IndexDef;
import deer.client.db.ServerParameter;
import deer.client.db.TableInfo;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * Trasforma le modifiche fatte nella griglia dell'editor dati in istruzioni
 * parametrizzate su una tabella. Gli identificatori si quotano con il plugin,
 * i valori viaggiano sempre come parametri.
 *
 * <p>Una riga si identifica con la chiave primaria; se la tabella non ne ha,
 * con il primo indice {@code UNIQUE} le cui colonne sono tutte {@code NOT NULL}.
 * Senza nessuna delle due, aggiornare e cancellare non è possibile: solo
 * inserire. Un valore {@code null} nella chiave diventa {@code IS NULL}.
 *
 * <p>Le istruzioni si eseguono con
 * {@link DatabaseSession#apply(List, ExecutionOptions)}, che controlla che
 * ogni {@code UPDATE} e {@code DELETE} tocchi esattamente una riga.
 */
public final class DataEditor {
    /**
     * Il testo che, scritto in una cella, vuol dire {@code NULL}. Anche una
     * cella vuota di una colonna non testuale vale {@code NULL}; in una
     * colonna testuale la cella vuota è la stringa vuota.
     */
    public static final String NULL_MARKER = "[NULL]";

    /**
     * Il valore che, in un {@link RowChange.Insert} o nei valori nuovi di un
     * {@link RowChange.Update}, vuol dire «il predefinito della colonna»: nell'istruzione
     * diventa la parola chiave {@code DEFAULT}, senza parametro; un inserimento non nomina la
     * colonna se è calcolata o se il database non ha quella parola tra i valori. Negli aggiornamenti
     * si rifiuta se il database non lo supporta. Nella chiave di una riga non ha senso e si rifiuta.
     *
     * <p>Non è una stringa: un testo {@value #DEFAULT_TEXT} letto da una tabella, o scelto in un
     * elenco, è un dato come gli altri.
     */
    public static final Object DEFAULT_MARKER = new Object() {
        @Override
        public String toString() {
            return DEFAULT_TEXT;
        }
    };

    /** Come si mostra {@link #DEFAULT_MARKER} in una cella. */
    public static final String DEFAULT_TEXT = "[DEFAULT]";

    /** Un'ora con lo scostamento in fondo: {@code 10:11:12.5+01:00}. */
    private static final Pattern OFFSET = Pattern.compile(":\\d{2}(?:\\.\\d+)?(?:Z|[+-]\\d{2}:\\d{2})$");
    private static final Set<String> TRUE = Set.of("true", "t", "1", "yes", "y", "si", "sì", "vero");
    private static final Set<String> FALSE = Set.of("false", "f", "0", "no", "n", "falso");

    private final DatabasePlugin plugin;
    private final TableInfo table;
    private final List<String> keyColumns;

    /**
     * @param plugin il plugin della connessione, per quotare gli identificatori
     * @param table la tabella, letta con {@link MetadataService#tableInfo}
     */
    public DataEditor(DatabasePlugin plugin, TableInfo table) {
        this.plugin = plugin;
        this.table = table;
        this.keyColumns = plugin.enforcesRowKeys() ? findKey(table) : List.of();
    }

    /** Come sopra, con le righe riconosciute per una chiave scelta: ogni aggiornamento deve toccarne una sola. */
    public DataEditor(DatabasePlugin plugin, TableInfo table, List<String> key) {
        this.plugin = plugin;
        this.table = table;
        this.keyColumns = List.copyOf(key);
    }

    /** La tabella modificata. */
    public TableInfo table() {
        return table;
    }

    /**
     * Le colonne che identificano una riga: la chiave primaria, oppure un
     * indice {@code UNIQUE} su colonne {@code NOT NULL}. Vuota se non c'è nessuna
     * delle due.
     */
    public List<String> keyColumns() {
        return keyColumns;
    }

    /** Vero se le righe si possono aggiornare e cancellare, cioè se c'è una chiave. */
    public boolean canUpdateRows() {
        return !keyColumns.isEmpty();
    }

    private static List<String> findKey(TableInfo table) {
        if (!table.primaryKey().isEmpty()) {
            return table.primaryKey();
        }
        for (IndexDef index : table.indexes()) {
            boolean usable = index.uniqueEverywhere() && !index.columns().isEmpty() && index.columns().stream()
                    .allMatch(c -> table.column(c).map(col -> !col.nullable()).orElse(false));
            if (usable) {
                return index.columns();
            }
        }
        return List.of();
    }

    /** Le istruzioni di tutte le modifiche, nell'ordine dato. */
    public List<BoundStatement> statements(List<? extends RowChange> changes) throws DatabaseException {
        List<BoundStatement> out = new ArrayList<>(changes.size());
        for (RowChange change : changes) {
            out.add(statement(change));
        }
        return out;
    }

    /**
     * L'istruzione di una modifica.
     *
     * @throws DatabaseException se una colonna non esiste, se manca un valore
     *     della chiave, se la tabella non ha una chiave per aggiornare o
     *     cancellare, o se un valore non è valido per la sua colonna
     */
    public BoundStatement statement(RowChange change) throws DatabaseException {
        String target = plugin.qualified(table.table());
        List<Object> params = new ArrayList<>();
        return switch (change) {
            case RowChange.Insert insert -> {
                List<ColumnDef> cols = columnsOf(insert.values()).stream()
                        .filter(c -> !isDefault(insert.values().get(c.name()))
                                || plugin.acceptsDefaultInValues() && !c.generated())
                        .toList();
                if (cols.isEmpty()) {
                    yield new BoundStatement("INSERT INTO " + target + " DEFAULT VALUES", List.of());
                }
                List<String> names = new ArrayList<>();
                List<String> marks = new ArrayList<>();
                for (ColumnDef c : cols) {
                    names.add(plugin.quoteIdentifier(c.name()));
                    Object v = insert.values().get(c.name());
                    if (isDefault(v)) {
                        marks.add("DEFAULT");
                    } else {
                        marks.add(writeValue(v, c, params));
                    }
                }
                yield new BoundStatement("INSERT INTO " + target + " (" + String.join(", ", names) + ") VALUES ("
                        + String.join(", ", marks) + ")", params);
            }
            case RowChange.Update update -> {
                List<ColumnDef> cols = columnsOf(update.newValues());
                if (cols.isEmpty()) {
                    throw new ExplainedDatabaseException(Explanation.of(EngineProblem.NOTHING_CHANGES));
                }
                List<String> sets = new ArrayList<>();
                for (ColumnDef c : cols) {
                    Object v = update.newValues().get(c.name());
                    if (isDefault(v)) {
                        if (!plugin.acceptsDefaultInUpdate()) {
                            throw new ExplainedDatabaseException(
                                    Explanation.of(EngineProblem.DEFAULT_IN_UPDATE_UNSUPPORTED));
                        }
                        sets.add(plugin.quoteIdentifier(c.name()) + " = DEFAULT");
                    } else {
                        sets.add(plugin.quoteIdentifier(c.name()) + " = " + writeValue(v, c, params));
                    }
                }
                String where = where(update.keyValues(), params);
                yield new BoundStatement("UPDATE " + target + " SET " + String.join(", ", sets) + " WHERE " + where,
                        params);
            }
            case RowChange.Delete delete -> {
                String where = where(delete.keyValues(), params);
                yield new BoundStatement("DELETE FROM " + target + " WHERE " + where, params);
            }
        };
    }

    /** Vero se in una riga nuova il valore della colonna lo dà il database, se non lo si scrive. */
    public boolean filledByDatabase(ColumnDef column) {
        return plugin.filledByDatabase(table, column);
    }

    /** Vero se il valore è {@link #DEFAULT_MARKER}: la colonna prende il suo predefinito. */
    public static boolean isDefault(Object value) {
        return value == DEFAULT_MARKER;
    }

    private List<ColumnDef> columnsOf(Map<String, Object> values) throws DatabaseException {
        for (String name : values.keySet()) {
            if (table.column(name).isEmpty()) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.NO_COLUMN_IN, name,
                        table.table().qualifiedName()));
            }
        }
        return table.columns().stream().filter(c -> values.containsKey(c.name())).toList();
    }

    /**
     * La query che rilegge il valore di una colonna in una riga, trovata per
     * chiave: serve a leggere su richiesta un LOB che la griglia non ha letto
     * ({@link ValueFormatter.Lob}).
     *
     * @param column la colonna da leggere
     * @param keyValues i valori delle colonne chiave della riga
     * @throws DatabaseException se la colonna non esiste, se la tabella non ha
     *     una chiave o se manca un valore della chiave
     */
    public BoundStatement valueQuery(String column, Map<String, Object> keyValues) throws DatabaseException {
        ColumnDef col = table.column(column).orElseThrow(() -> new ExplainedDatabaseException(
                Explanation.of(EngineProblem.NO_COLUMN_IN_TABLE, column, table.table().qualifiedName())));
        List<Object> params = new ArrayList<>();
        String where = where(keyValues, params);
        return new BoundStatement("SELECT " + plugin.quoteIdentifier(col.name()) + " FROM "
                + plugin.qualified(table.table()) + " WHERE " + where, params);
    }

    /**
     * Come sono adesso le righe da modificare, per
     * {@link DatabaseSession#apply(List, RowChecks, ExecutionOptions)}.
     *
     * @param changes le modifiche, con in {@code keyValues} i valori letti di tutte le colonne da confrontare
     */
    public RowChecks checks(List<? extends RowChange> changes) throws DatabaseException {
        return new RowChecks(this, plugin, changes);
    }

    /** La query che rilegge le colonne date delle righe, trovate per chiave. */
    BoundStatement rowsQuery(List<String> columns, List<Map<String, Object>> rows) throws DatabaseException {
        List<Object> params = new ArrayList<>();
        List<String> parts = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            parts.add("(" + where(row, params) + ")");
        }
        return new BoundStatement("SELECT " + String.join(", ", columns.stream().map(plugin::quoteIdentifier).toList())
                + " FROM " + plugin.qualified(table.table()) + " WHERE " + String.join(" OR ", parts), params);
    }

    private String where(Map<String, Object> keyValues, List<Object> params) throws DatabaseException {
        if (keyColumns.isEmpty()) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.NO_ROW_IDENTITY,
                    table.table().qualifiedName()));
        }
        List<String> parts = new ArrayList<>();
        for (String key : keyColumns) {
            if (!keyValues.containsKey(key)) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.KEY_VALUE_MISSING, key));
            }
            ColumnDef col = table.column(key).orElseThrow();
            if (isDefault(keyValues.get(key))) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.KEY_NOT_DEFAULT, key));
            }
            Object value = parameter(keyValues.get(key), col);
            if (value == null || value instanceof BoundStatement.Typed t && t.value() == null) {
                parts.add(plugin.quoteIdentifier(key) + " IS NULL");
            } else {
                parts.add(plugin.quoteIdentifier(key) + " = ?");
                params.add(value);
            }
        }
        return String.join(" AND ", parts);
    }

    private String writeValue(Object value, ColumnDef column, List<Object> params) throws DatabaseException {
        Object bound = parameter(value, column);
        String expression = plugin.writeValueExpression(bound, column);
        if (expression != null) {
            return expression;
        }
        params.add(bound);
        return "?";
    }

    private Object parameter(Object value, ColumnDef column) throws DatabaseException {
        // Un binario torna com'è arrivato: H2 dà così un documento JSON, e il testo esadecimale non lo è.
        if (value instanceof CopiedValue c && (plugin.typesValues() || c.value() instanceof byte[])) {
            return c.value();
        }
        Object v = bindable(value instanceof CopiedValue c ? c.toString() : value, column, plugin);
        if (v instanceof Double d && d.isNaN() && !plugin.storesNaN()) {
            throw new ExplainedDatabaseException(
                    Explanation.of(EngineProblem.INVALID_VALUE, d, column.name(), column.typeName()));
        }
        return v;
    }

    /**
     * Converte il testo di una cella nel valore da passare al driver, secondo
     * il tipo JDBC della colonna.
     *
     * <ul>
     *   <li>{@code null} e {@link #NULL_MARKER} diventano {@code NULL};</li>
     *   <li>nelle colonne testuali il testo resta com'è, anche vuoto;</li>
     *   <li>nelle altre il testo vuoto diventa {@code NULL};</li>
     *   <li>interi: {@link Integer} se ci sta, altrimenti {@link Long};
     *       {@code DECIMAL} e {@code NUMERIC}: {@link BigDecimal}; virgola mobile: {@link Double};</li>
     *   <li>booleani: {@code true/false}, {@code t/f}, {@code 1/0}, {@code sì/no}, {@code yes/no};</li>
     *   <li>date e ore in ISO 8601: {@code 2024-03-01}, {@code 13:45:00},
     *       {@code 2024-03-01 13:45:00} o con la {@code T}, con lo scostamento per i
     *       tipi con fuso; se il plugin tiene le date come testo
     *       ({@link DatabasePlugin#storesTemporalAsText()}) il valore si controlla e
     *       resta stringa; lì, e se il server rilegge il proprio testo
     *       ({@link DatabasePlugin#exactTemporalText()}), restano stringa anche
     *       {@code infinity}, gli anni avanti Cristo ({@code 0044-03-15 BC}) e quelli oltre il 9999;</li>
     *   <li>binari: {@code 0x} o {@code \\x} (come li scrive PostgreSQL) seguito da cifre esadecimali diventa {@code byte[]};</li>
     *   <li>ogni altro tipo resta stringa.</li>
     * </ul>
     *
     * @throws IllegalArgumentException se il testo non è valido per il tipo,
     *     con un messaggio da mostrare all'utente
     */
    public Object coerce(String text, ColumnDef column) {
        String special = special(text, column, plugin);
        return special != null ? special : coerce(text, column, plugin.standardType(column.jdbcType()),
                plugin.storesTemporalAsText(),
                plugin.exactTemporalText(), plugin.timeIsDuration());
    }

    private static Object coerce(String text, ColumnDef column, int type, boolean temporalAsText, boolean serverText,
            boolean durations) {
        if (text == null || text.equals(NULL_MARKER)) {
            return null;
        }
        if (isText(type)) {
            return text;
        }
        String s = text.strip();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return switch (type) {
                case Types.TINYINT, Types.SMALLINT, Types.INTEGER -> {
                    long v = Long.parseLong(s);
                    yield v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE ? (Object) (int) v : (Object) v;
                }
                case Types.BIGINT -> Long.parseLong(s);
                case Types.DECIMAL, Types.NUMERIC -> new BigDecimal(s);
                case Types.REAL, Types.FLOAT, Types.DOUBLE -> Double.parseDouble(s);
                case Types.BOOLEAN -> bool(s, column);
                case Types.BIT -> column.size() > 1 ? text : bool(s, column);
                case Types.DATE -> {
                    LocalDate d = LocalDate.parse(s);
                    yield temporalAsText ? s : d;
                }
                case Types.TIME -> {
                    if (offset(s, column, temporalAsText)) {
                        OffsetTime t = OffsetTime.parse(s);
                        yield temporalAsText ? s : t;
                    }
                    LocalTime t = LocalTime.parse(s);
                    yield temporalAsText ? s : t;
                }
                case Types.TIMESTAMP -> {
                    if (offset(s, column, temporalAsText)) {
                        OffsetDateTime instant = OffsetDateTime.parse(s.replace(' ', 'T'));
                        yield temporalAsText ? s : instant;
                    }
                    LocalDateTime ts = s.length() == 10 ? LocalDate.parse(s).atStartOfDay()
                            : LocalDateTime.parse(s.replace(' ', 'T'));
                    yield temporalAsText ? s : ts;
                }
                case Types.TIMESTAMP_WITH_TIMEZONE -> {
                    OffsetDateTime ts = OffsetDateTime.parse(s.replace(' ', 'T'));
                    yield temporalAsText ? s : ts;
                }
                case Types.TIME_WITH_TIMEZONE -> {
                    OffsetTime t = OffsetTime.parse(s);
                    yield temporalAsText ? s : t;
                }
                case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB ->
                        s.startsWith("0x") || s.startsWith("0X") || s.startsWith("\\x")
                                ? hex(s.substring(2), text, column) : text;
                default -> text;
            };
        } catch (NumberFormatException | DateTimeParseException e) {
            if ((serverText || temporalAsText) && ServerTemporal.onlyText(s, type)
                    || (durations || temporalAsText) && ServerTemporal.isDuration(s, type)) {
                return s;
            }
            throw invalid(text, column);
        }
    }

    /**
     * Vero se il testo ha uno scostamento che la colonna tiene anche se il tipo JDBC non lo dice: lo dice il
     * nome del tipo, oppure il motore tiene il testo com'è.
     */
    private static boolean offset(String s, ColumnDef column, boolean temporalAsText) {
        return OFFSET.matcher(s).find() && (temporalAsText || ServerTemporal.zoned(column.typeName()));
    }

    private static byte[] hex(String digits, String text, ColumnDef column) {
        try {
            return HexFormat.of().parseHex(digits);
        } catch (IllegalArgumentException e) {
            throw invalid(text, column);
        }
    }

    /** Vero se il testo è uno di quelli accettati per un booleano. */
    public static boolean isBoolean(String text) {
        String v = text.strip().toLowerCase(Locale.ROOT);
        return TRUE.contains(v) || FALSE.contains(v);
    }

    private static Boolean bool(String s, ColumnDef column) {
        String v = s.toLowerCase(Locale.ROOT);
        if (TRUE.contains(v)) {
            return Boolean.TRUE;
        }
        if (FALSE.contains(v)) {
            return Boolean.FALSE;
        }
        throw invalid(s, column);
    }

    private static IllegalArgumentException invalid(String text, ColumnDef column) {
        return new ExplainedArgumentException(
                Explanation.of(EngineProblem.INVALID_VALUE, text, column.name(), column.typeName()));
    }

    /** Vero se in una colonna di questo tipo JDBC il testo resta com'è, qualunque cosa dica. */
    public static boolean isText(int type) {
        return switch (type) {
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR, Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR,
                    Types.CLOB, Types.NCLOB -> true;
            default -> false;
        };
    }

    /** Come {@link #bindable(Object, ColumnDef, boolean)}, con i tipi che il plugin fa leggere al server. */
    static Object bindable(Object read, ColumnDef column, DatabasePlugin plugin) throws DatabaseException {
        // Un binario che la griglia ha letto intero si scrive e si cerca con i suoi byte: anche una chiave.
        Object value = read instanceof ValueFormatter.Binary b && !ValueFormatter.isPreview(b) ? b.head() : read;
        String server = value instanceof String s ? special(s, column, plugin) : null;
        if (server == null && value != null && !value.equals(NULL_MARKER)) {
            try {
                server = plugin.serverText(value, column);
            } catch (ExplainedArgumentException e) {
                throw new ExplainedDatabaseException(e.explanation(), e);
            }
        }
        if (server != null) {
            // Come stringa il driver manderebbe un testo: con il tipo scrive il letterale della colonna.
            return plugin.temporalsBeyondNanos() && ServerTemporal.beyondNanos(server)
                    ? new BoundStatement.Typed(server, column.jdbcType(), column.typeName()) : server;
        }
        Object given = adapted(value, column, plugin);
        ServerParameter prepared = given instanceof String text ? plugin.textParameter(text, column) : null;
        if (prepared != null) {
            return prepared;
        }
        if (given instanceof String text && column.jdbcType() == Types.ARRAY) {
            switch (plugin.arrayBinding(column)) {
                case TEXT -> { }
                case ELEMENTS -> {
                    Object[] items = ArrayElements.parse(text).orElseThrow(() -> new ExplainedDatabaseException(
                            Explanation.of(EngineProblem.INVALID_VALUE, text, column.name(), column.typeName())));
                    return new BoundStatement.Typed(items, Types.ARRAY, column.typeName());
                }
                case REFUSED -> throw new ExplainedDatabaseException(
                        Explanation.of(DbProblem.ARRAY_NOT_WRITTEN, column.name(), column.typeName()));
            }
        }
        Object v = bindable(given, column, plugin.standardType(column.jdbcType()), plugin.storesTemporalAsText(),
                plugin.exactTemporalText(), plugin.timeIsDuration());
        if (v instanceof Temporal t) {
            String special = plugin.serverTemporal(t);
            return special != null ? special : v;
        }
        Object plain = v instanceof BoundStatement.Typed t ? t.value() : v;
        // Anche NULL porta un tipo, e il server lo rifiuterebbe come una stringa.
        return (plain == null || plain instanceof String) && plugin.untypedText(column)
                ? new BoundStatement.Typed(plain, Types.OTHER, column.typeName()) : v;
    }

    /** Il testo del server per una data che {@code java.time} o il driver cambierebbero, altrimenti {@code null}. */
    private static String special(String text, ColumnDef column, DatabasePlugin plugin) {
        int type = plugin.standardType(column.jdbcType());
        if (text == null || !ServerTemporal.isTemporal(type)) {
            return null;
        }
        String s = text.strip();
        // Oltre i nove decimali java.time non arriva: resta il testo dove la colonna li tiene.
        return ServerTemporal.beyondNanos(s) && (plugin.temporalsBeyondNanos() || plugin.storesTemporalAsText())
                ? s : plugin.serverTemporal(s, type);
    }

    /**
     * Un valore letto da un altro database ({@link CopyReader}) nella forma che la colonna sa tenere:
     * date e ore in ISO e tutto il resto leggibile dove diventa testo; un array, un UUID o un tipo proprio del
     * driver d'origine con il suo testo dove è il server a rileggerlo. Il resto passa com'è.
     */
    private static Object adapted(Object value, ColumnDef column, DatabasePlugin plugin) throws DatabaseException {
        if (value instanceof BigInteger i && (column.jdbcType() == Types.DECIMAL || column.jdbcType() == Types.NUMERIC)) {
            // Un driver passa un BigInteger come un intero a 64 bit, che oltre il massimo diventa negativo.
            return new BigDecimal(i);
        }
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean
                || value instanceof byte[]) {
            return value;
        }
        boolean asText = plugin.storesTemporalAsText() || isText(column.jdbcType());
        if (value instanceof Temporal t) {
            return asText ? ServerTemporal.iso(t) : ServerTemporal.fit(t, column);
        }
        if (value instanceof Array a) {
            if (column.jdbcType() == Types.ARRAY && !plugin.exactTemporalText()) {
                return a;
            }
            try {
                return ValueFormatter.array(a, true);
            } catch (SQLException e) {
                throw new DatabaseException(e.getMessage(), e);
            }
        }
        String type = value.getClass().getName();
        boolean own = type.startsWith("deer.client.") || type.startsWith("java.") && !(value instanceof UUID);
        return !own && (asText || plugin.exactTemporalText() && column.jdbcType() == Types.OTHER)
                ? value.toString() : value;
    }

    /**
     * Il parametro da passare al driver per un valore destinato a una colonna.
     * Le stringhe per colonne non testuali si convertono con
     * {@link #coerce(String, ColumnDef)}; {@code null} e le stringhe per
     * colonne {@code OTHER} portano con sé il tipo. Un valore binario troncato
     * della griglia non si può usare.
     */
    static Object bindable(Object value, ColumnDef column, boolean temporalAsText) throws DatabaseException {
        return bindable(value, column, column.jdbcType(), temporalAsText, false, false);
    }

    private static Object bindable(Object value, ColumnDef column, int type, boolean temporalAsText, boolean serverText,
            boolean durations) throws DatabaseException {
        Object v = value;
        if (v instanceof String s && !isText(type) && type != Types.OTHER) {
            try {
                v = coerce(s, column, type, temporalAsText, serverText, durations);
            } catch (IllegalArgumentException e) {
                throw new DatabaseException(e.getMessage(), e);
            }
        }
        if (v instanceof ValueFormatter.Binary) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.BINARY_PREVIEW, column.name()));
        }
        if (v instanceof ValueFormatter.Lob) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.VALUE_NOT_READ, column.name()));
        }
        if (v == null || v instanceof String && column.jdbcType() == Types.OTHER) {
            return new BoundStatement.Typed(v, column.jdbcType(), column.typeName());
        }
        if (v instanceof String && column.jdbcType() == Types.ARRAY) {
            // Il testo di un array ('{1,2}') non è una stringa: passato come tale il server lo
            // rifiuta («column is of type integer[] but expression is of type character varying»).
            // Senza tipo dichiarato è il server a leggerlo, come per JSON e UUID.
            return new BoundStatement.Typed(v, Types.OTHER, column.typeName());
        }
        if (serverText && v instanceof String && (ServerTemporal.isTemporal(type)
                || column.jdbcType() == Types.SQLXML)) {
            // «infinity» o un anno avanti Cristo, e un documento XML: anche questi li legge il server.
            return new BoundStatement.Typed(v, Types.OTHER, column.typeName());
        }
        return v;
    }

    /** Passa un parametro al driver, con il tipo quando serve. */
    static void bind(PreparedStatement ps, int index, Object value, DatabasePlugin plugin) throws SQLException {
        String temporal = value instanceof Temporal t ? plugin.temporalParameter(t) : null;
        if (temporal != null) {
            ps.setObject(index, temporal, switch (value) {
                case LocalTime t -> Types.TIME;
                case OffsetTime t -> Types.TIME_WITH_TIMEZONE;
                case LocalDate t -> Types.DATE;
                case OffsetDateTime t -> Types.TIMESTAMP_WITH_TIMEZONE;
                default -> Types.TIMESTAMP;
            });
        } else if (value instanceof ServerParameter p) {
            ps.setObject(index, p.value());
        } else if (value instanceof BoundStatement.Typed t) {
            if (t.value() == null) {
                switch (t.jdbcType()) {
                    case Types.ARRAY, Types.STRUCT, Types.REF, Types.DISTINCT, Types.JAVA_OBJECT ->
                            ps.setNull(index, t.jdbcType(), t.typeName());
                    default -> ps.setNull(index, plugin.nullParameterType(t.jdbcType()));
                }
            } else {
                ps.setObject(index, t.value(), t.jdbcType());
            }
        } else if (value == null) {
            ps.setNull(index, Types.NULL);
        } else {
            ps.setObject(index, value);
        }
    }

    /**
     * Le istruzioni come SQL leggibile, con i valori scritti come letterali al
     * posto dei segnaposto, una per riga e terminate da punto e virgola. Serve
     * solo da mostrare ("Mostra SQL"): si esegue sempre la forma parametrizzata.
     */
    public static String preview(List<BoundStatement> statements) {
        return preview(statements, DataEditor::standardLiteral);
    }

    /**
     * Come {@link #preview(List)}, con i valori scritti da {@code literals}, che
     * riceve il valore e il tipo {@link Types} della colonna: di solito
     * {@code DatabasePlugin::valueLiteral}, che conosce la sintassi del motore.
     * Lo script si può copiare ed eseguire: i letterali devono dare gli stessi
     * valori dei parametri.
     */
    public static String preview(List<BoundStatement> statements, BiFunction<Object, Integer, String> literals) {
        StringBuilder out = new StringBuilder();
        for (BoundStatement st : statements) {
            out.append(inline(st, literals)).append(";\n");
        }
        return out.toString();
    }

    /** Una sola istruzione con i letterali al posto dei segnaposto. */
    static String inline(BoundStatement st, BiFunction<Object, Integer, String> literals) {
        StringBuilder sb = new StringBuilder();
        String sql = st.sql();
        int param = 0;
        char quote = 0;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                sb.append(c);
            } else if (c == '"' || c == '\'' || c == '`') {
                quote = c;
                sb.append(c);
            } else if (c == '[') {
                quote = ']';
                sb.append(c);
            } else if (c == '?' && param < st.params().size()) {
                sb.append(literal(st.params().get(param++), literals));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String literal(Object value, BiFunction<Object, Integer, String> literals) {
        if (value instanceof ServerParameter p) {
            return p.literal();
        }
        Object v = value instanceof BoundStatement.Typed t ? t.value() : value;
        int type = value instanceof BoundStatement.Typed t ? t.jdbcType() : Types.OTHER;
        return switch (v) {
            case null -> "NULL";
            case Double d when !Double.isFinite(d) -> notFinite(d, literals);
            case BigDecimal b -> b.toPlainString();
            case Number n -> n.toString();
            default -> literals.apply(v, type);
        };
    }

    /**
     * NaN e gli infiniti non sono numeri dello standard: se il motore non ha un letterale per loro, dove una
     * colonna li tiene li legge da una stringa.
     */
    private static String notFinite(Double value, BiFunction<Object, Integer, String> literals) {
        try {
            return literals.apply(value, Types.DOUBLE);
        } catch (IllegalArgumentException e) {
            return literals.apply(value.toString(), Types.VARCHAR);
        }
    }

    /** I letterali dello standard, dove non c'è un plugin a dire quelli del motore. */
    private static String standardLiteral(Object value, int jdbcType) {
        return switch (value) {
            case Boolean b -> b ? "TRUE" : "FALSE";
            case byte[] bytes -> "X'" + HexFormat.of().formatHex(bytes) + "'";
            case LocalDate d -> "DATE '" + d + "'";
            case LocalTime t -> "TIME '" + t + "'";
            case OffsetTime t -> "TIME '" + t + "'";
            case LocalDateTime ts -> "TIMESTAMP '" + ts.toString().replace('T', ' ') + "'";
            case Temporal t -> "TIMESTAMP '" + t.toString().replace('T', ' ') + "'";
            default -> "'" + value.toString().replace("'", "''") + "'";
        };
    }
}
