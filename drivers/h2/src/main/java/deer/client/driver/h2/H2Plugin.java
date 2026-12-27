package deer.client.driver.h2;

import deer.client.db.ArrayBinding;
import deer.client.db.ArrayElements;
import deer.client.db.ColumnInfo;
import deer.client.db.ControlCharacters;
import deer.client.db.DbText;
import deer.client.db.SqlFunctionText;
import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.DbProblem;
import deer.client.db.DdlWriter;
import deer.client.db.DriverSource;
import deer.client.db.IndexDef;
import deer.client.db.IndexRows;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * H2 Database Engine su file, con il driver incluso. Il file del profilo è il
 * database ({@code nome.mv.db}, con o senza estensione); {@code :memory:}
 * apre un database in memoria condiviso dalle connessioni della sessione.
 * Per un server H2 ({@code jdbc:h2:tcp://...}) si scrive l'URL a mano.
 *
 * <p>Gli identificatori senza virgolette H2 li scrive in maiuscolo, come lo
 * standard SQL: il catalogo li restituisce così.
 */
public final class H2Plugin implements DatabasePlugin {
    private static final String MV_EXTENSION = ".mv.db";

    /**
     * Tra virgolette le maiuscole contano: {@code "id"} e {@code "ID"} sono due colonne. Con
     * {@code CASE_INSENSITIVE_IDENTIFIERS} non è così, ma allora H2 rifiuta il nome ripetuto e non perde valori.
     */
    @Override
    public boolean namesDifferByCase() {
        return true;
    }

    /** Il catalogo dice sempre la scala: zero è nessun decimale. */
    @Override
    public int fractionDigits(deer.client.db.ColumnDef column) {
        return deer.client.db.ExactValues.fractionDigits(column, 0);
    }

    /** Un {@code TIME} senza precisione arrotonda al secondo. */
    @Override
    public String portableColumnType(int jdbcType, int size, int scale) {
        return switch (jdbcType) {
            case java.sql.Types.TIME -> "TIME(9)";
            case java.sql.Types.TIME_WITH_TIMEZONE -> "TIME(9) WITH TIME ZONE";
            case java.sql.Types.TIMESTAMP -> scale > 6 ? "TIMESTAMP(" + Math.min(scale, 9) + ")" : "TIMESTAMP";
            case java.sql.Types.TIMESTAMP_WITH_TIMEZONE -> scale > 6
                    ? "TIMESTAMP(" + Math.min(scale, 9) + ") WITH TIME ZONE" : "TIMESTAMP WITH TIME ZONE";
            case java.sql.Types.DECIMAL, java.sql.Types.NUMERIC -> deer.client.db.DdlWriter.decimalType(size, scale,
                    99_999, 99_999, "DECFLOAT(100000)");
            default -> DatabasePlugin.super.portableColumnType(jdbcType, size, scale);
        };
    }

    /** {@code DECFLOAT} tiene le cifre dove servono: il catalogo lo dice con la precisione più grande e scala zero. */
    @Override
    public boolean keepsValue(deer.client.db.ColumnDef column, Object value) {
        return column.typeName().toUpperCase(Locale.ROOT).startsWith("DECFLOAT")
                || DatabasePlugin.super.keepsValue(column, value);
    }

    /** I tipi propri del modello logico: {@code UUID} e {@code JSON}. */
    @Override
    public String columnTypeOf(deer.client.db.LogicalType type) {
        return switch (type.kind()) {
            case UUID -> "UUID";
            case JSON -> "JSON";
            default -> DatabasePlugin.super.columnTypeOf(type);
        };
    }

    @Override
    public boolean startupDmlInTransaction() {
        return true;
    }

    @Override
    public String id() {
        return "h2";
    }

    @Override
    public String displayName() {
        return "H2";
    }

    @Override
    public int defaultPort() {
        return 0;
    }

    @Override
    public boolean fileBased() {
        return true;
    }

    /** Il server di H2 ({@code jdbc:h2:tcp:} o {@code jdbc:h2:ssl:}) chiede utente e password. */
    @Override
    public boolean usesCredentials(String customUrl) {
        String url = customUrl == null ? "" : customUrl.strip().toLowerCase(Locale.ROOT);
        return url.startsWith("jdbc:h2:tcp:") || url.startsWith("jdbc:h2:ssl:");
    }

    @Override
    public SqlFlavor flavor() {
        return SqlFlavor.STANDARD;
    }

    @Override
    public List<IndexDef> indexes(Connection connection, MetaNode table) throws SQLException {
        return IndexRows.read(connection, table, () -> H2Indexes.read(this, connection, table));
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Bundled("org.h2.Driver");
    }

    /**
     * {@code jdbc:h2:file:<percorso assoluto senza .mv.db>}, con
     * {@code ACCESS_MODE_DATA=r} se il profilo è in sola lettura.
     */
    @Override
    public String jdbcUrl(ConnectionProfile profile) {
        if (!profile.customUrl().isEmpty()) {
            return profile.customUrl();
        }
        String database = profile.database();
        if (database.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NO_DATABASE_FILE, "H2"));
        }
        String url;
        if (database.equals(":memory:")) {
            url = "jdbc:h2:mem:deer-" + profile.id().replaceAll("[^A-Za-z0-9-]", "");
        } else {
            if (database.toLowerCase(Locale.ROOT).endsWith(MV_EXTENSION)) {
                database = database.substring(0, database.length() - MV_EXTENSION.length());
            }
            if (database.contains(";")) {
                throw new ExplainedArgumentException(Explanation.of(H2Problem.SEMICOLON_IN_PATH));
            }
            url = "jdbc:h2:file:" + Path.of(database).toAbsolutePath();
        }
        return profile.readOnly() ? url + ";ACCESS_MODE_DATA=r" : url;
    }

    @Override
    public boolean isSystemSchema(String schema) {
        return schema.equalsIgnoreCase("INFORMATION_SCHEMA");
    }

    @Override
    public List<ObjectFolder> extraFolders() {
        return List.of(
                new ObjectFolder(MetaKind.SEQUENCE, DbText.SEQUENCES.text(),
                        "SELECT SEQUENCE_NAME, DATA_TYPE FROM INFORMATION_SCHEMA.SEQUENCES "
                                + "WHERE SEQUENCE_SCHEMA = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.TRIGGER, DbText.TRIGGERS.text(),
                        "SELECT TRIGGER_NAME, EVENT_OBJECT_TABLE FROM INFORMATION_SCHEMA.TRIGGERS "
                                + "WHERE TRIGGER_SCHEMA = ? ORDER BY 1"));
    }

    /** Il limite si scrive {@code FETCH FIRST n ROWS ONLY}. */
    @Override
    public String limitRows(String select, int limit) {
        String query = DatabasePlugin.stripTerminator(select);
        if (limit <= 0) {
            return query;
        }
        return query + (query.contains("\n") ? "\n" : " ") + "FETCH FIRST " + limit + " ROWS ONLY";
    }

    /** Il limite si scrive {@code FETCH FIRST n ROWS ONLY}, dello standard SQL. */
    @Override
    public String dataQuery(MetaNode table, String where, String orderBy, int limit) {
        String query = selectFrom(table, where, orderBy);
        if (limit <= 0) {
            return query;
        }
        return query + (query.contains("\n") ? "\n" : " ") + "FETCH FIRST " + limit + " ROWS ONLY";
    }

    /** {@code EXPLAIN}; con {@code analyze}, {@code EXPLAIN ANALYZE}, che esegue l'istruzione. */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        return List.of((analyze ? "EXPLAIN ANALYZE " : "EXPLAIN ") + DatabasePlugin.stripTerminator(sql));
    }

    /** {@code INFORMATION_SCHEMA.TABLES.ROW_COUNT_ESTIMATE}. */
    @Override
    public java.util.OptionalLong estimateTableRows(Connection connection, MetaNode table) throws SQLException {
        String schema = table.schema() == null || table.schema().isEmpty() ? null : table.schema();
        try (java.sql.PreparedStatement ps = connection.prepareStatement("SELECT ROW_COUNT_ESTIMATE "
                + "FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA IN (COALESCE(?, SCHEMA()), UPPER(?)) "
                + "AND TABLE_NAME IN (?, UPPER(?))")) {
            ps.setString(1, schema);
            ps.setString(2, schema);
            ps.setString(3, table.name());
            ps.setString(4, table.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    long n = rs.getLong(1);
                    return rs.wasNull() ? java.util.OptionalLong.empty() : java.util.OptionalLong.of(n);
                }
            }
        }
        return java.util.OptionalLong.empty();
    }

    /** {@code FETCH FIRST n ROWS ONLY}, come {@link #dataQuery}. */
    @Override
    public String limitQuery(String select, int limit) {
        return DatabasePlugin.stripTerminator(select) + "\nFETCH FIRST " + Math.max(1, limit) + " ROWS ONLY";
    }

    /**
     * Il DDL dal comando {@code SCRIPT NODATA} di H2, filtrato sull'oggetto:
     * per una tabella o vista anche vincoli, indici e trigger. {@code SCRIPT}
     * chiede i diritti di amministratore: senza, tabelle e indici hanno il DDL
     * generico e gli altri oggetti un commento.
     */
    @Override
    public String ddl(Connection connection, MetaNode node) throws SQLException {
        String schema = node.schema() == null ? "PUBLIC" : node.schema();
        String qualified = quoteIdentifier(schema) + "." + quoteIdentifier(node.name());
        List<String> script;
        try {
            script = switch (node.kind()) {
                case TABLE, SYSTEM_TABLE, VIEW -> script(connection, "SCRIPT NODATA NOPASSWORDS NOSETTINGS TABLE "
                        + qualified);
                case SEQUENCE, TRIGGER -> script(connection, "SCRIPT NODATA NOPASSWORDS NOSETTINGS");
                default -> List.of();
            };
        } catch (SQLException e) {
            return DatabasePlugin.super.ddl(connection, node);
        }
        List<String> parts = new ArrayList<>();
        for (String statement : script) {
            if (belongsTo(statement, node.kind(), qualified)) {
                parts.add(statement.strip());
            }
        }
        if (parts.isEmpty()) {
            return node.kind() == MetaKind.INDEX ? DatabasePlugin.super.ddl(connection, node)
                    : DdlWriter.unavailable(node);
        }
        return String.join("\n\n", parts) + "\n";
    }

    /** Vero se un'istruzione di {@code SCRIPT} riguarda l'oggetto. */
    static boolean belongsTo(String statement, MetaKind kind, String qualified) {
        String s = statement.strip();
        String upper = s.toUpperCase(Locale.ROOT);
        return switch (kind) {
            case TABLE, SYSTEM_TABLE, VIEW -> !upper.startsWith("--") && !upper.startsWith("CREATE USER")
                    && !upper.startsWith("CREATE SEQUENCE") && !upper.startsWith("CREATE ROLE")
                    && (s.contains("TABLE " + qualified) || s.contains("VIEW " + qualified)
                            || s.contains(" ON " + qualified));
            case SEQUENCE -> upper.startsWith("CREATE SEQUENCE") && s.contains("SEQUENCE " + qualified + " ")
                    || upper.startsWith("CREATE SEQUENCE") && s.endsWith(qualified + ";");
            case TRIGGER -> upper.contains("TRIGGER " + qualified.toUpperCase(Locale.ROOT) + " ");
            default -> false;
        };
    }

    private static List<String> script(Connection connection, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    /** Ogni istruzione di schema conferma, anche una tabella temporanea o un {@code GRANT}. */
    @Override
    public boolean ddlCommits(String sql) {
        return true;
    }

    /** {@code TRANSACTION_ID()} è nullo se non c'è niente da confermare, anche in memoria. */
    @Override
    public Optional<Boolean> uncommittedChanges(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery("SELECT TRANSACTION_ID()")) {
            return Optional.of(rs.next() && rs.getString(1) != null);
        }
    }

    /** Le sessioni da {@code INFORMATION_SCHEMA.SESSIONS}, con la sessione che le blocca. */
    @Override
    public Optional<String> sessionsQuery() {
        return Optional.of("SELECT CAST(SESSION_ID AS VARCHAR) AS ID, USER_NAME, DATABASE() AS DATABASE_NAME, "
                + "SESSION_STATE, EXECUTING_STATEMENT, SESSION_START, "
                + "CASE WHEN BLOCKER_ID IS NULL THEN '' ELSE 'bloccata da ' || BLOCKER_ID END AS WAITING "
                + "FROM INFORMATION_SCHEMA.SESSIONS ORDER BY SESSION_ID");
    }

    /** {@code CANCEL_SESSION}: interrompe l'istruzione in corso (diritti di amministratore). */
    @Override
    public Optional<String> cancelSessionSql(String id) {
        return Optional.of("CALL CANCEL_SESSION(" + DatabasePlugin.numericSessionId(id) + ")");
    }

    /** {@code ABORT_SESSION}: chiude la sessione (diritti di amministratore). */
    @Override
    public Optional<String> terminateSessionSql(String id) {
        return Optional.of("CALL ABORT_SESSION(" + DatabasePlugin.numericSessionId(id) + ")");
    }

    @Override
    public List<String> commonTypes() {
        return List.of("INTEGER", "BIGINT", "SMALLINT", "TINYINT", "NUMERIC(10,2)", "REAL", "DOUBLE PRECISION",
                "BOOLEAN", "CHARACTER VARYING(255)", "CHARACTER(10)", "CHARACTER LARGE OBJECT",
                "BINARY VARYING(255)", "BINARY LARGE OBJECT", "DATE", "TIME", "TIMESTAMP",
                "TIMESTAMP WITH TIME ZONE", "UUID", "JSON");
    }

    // ---------------------------------------------------------------------
    // Editor degli oggetti e azioni del navigator

    /** I trigger da {@code INFORMATION_SCHEMA.TRIGGERS}: H2 non dà il testo, ma la classe Java. */
    @Override
    public Optional<String> triggersQuery() {
        return Optional.of("SELECT TRIGGER_NAME, ACTION_TIMING, EVENT_MANIPULATION, JAVA_CLASS "
                + "FROM INFORMATION_SCHEMA.TRIGGERS WHERE EVENT_OBJECT_SCHEMA = ? AND EVENT_OBJECT_TABLE = ? "
                + "ORDER BY TRIGGER_NAME");
    }

    /** H2 ha {@code SET SCHEMA}. */
    @Override
    public Optional<String> setSchemaSql(String schema) {
        return Optional.of("SET SCHEMA " + quoteIdentifier(schema));
    }

    /** Le funzioni tipiche del dialetto, proposte dall'autocompletamento. */
    @Override
    public java.util.Map<String, deer.client.core.Explanation> sqlFunctions() {
        return java.util.Map.ofEntries(
                java.util.Map.entry("NOW", SqlFunctionText.CURRENT_DATE_TIME.text()),
                java.util.Map.entry("IFNULL", SqlFunctionText.VALUE_IF_NULL.text()),
                java.util.Map.entry("NVL", SqlFunctionText.VALUE_IF_NULL.text()),
                java.util.Map.entry("DATEADD", SqlFunctionText.ADD_TO_DATE.text()),
                java.util.Map.entry("DATEDIFF", SqlFunctionText.DATE_DIFFERENCE.text()),
                java.util.Map.entry("FORMATDATETIME", SqlFunctionText.FORMAT_DATE.text()),
                java.util.Map.entry("LISTAGG", SqlFunctionText.CONCAT_GROUP.text()),
                java.util.Map.entry("REGEXP_REPLACE", SqlFunctionText.REGEX_REPLACE.text()));
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione scritta da altri

    @Override
    public java.util.List<String> urlPrefixes() {
        return java.util.List.of("jdbc:h2:");
    }

    /** Lo schema {@code h2}, gli id di DBeaver ({@code h2_embedded}, {@code h2_embedded_v2}) e di DataGrip ({@code h2.unified}). */
    @Override
    public java.util.List<String> knownNames() {
        return java.util.List.of("h2", "h2_embedded", "h2_embedded_v2", "h2.unified");
    }

    /** I file di H2 2.x finiscono in {@code .mv.db}: l'estensione è doppia. */
    @Override
    public java.util.List<String> fileExtensions() {
        return java.util.List.of("mv.db");
    }

    /** H2 aggiunge sempre {@code .mv.db}: {@code copia.db} diventa {@code copia.db.mv.db}. */
    @Override
    public Path databaseFile(Path chosen) {
        String name = chosen.getFileName().toString();
        return name.toLowerCase(Locale.ROOT).endsWith(MV_EXTENSION) ? chosen
                : chosen.resolveSibling(name + MV_EXTENSION);
    }

    /** La manutenzione: CHECKPOINT e ANALYZE. */
    @Override
    public deer.client.db.admin.AdminDialect admin() {
        return new H2Admin(this);
    }

    /**
     * H2 2.5.252: con un server ({@code jdbc:h2:tcp:}) il risultato resta sul
     * server e il client ne chiede {@code fetchSize} righe per viaggio
     * ({@code ResultRemote}); nel processo (file o memoria) il motore calcola
     * il risultato e tiene in memoria al più {@code h2.maxMemoryRows} righe
     * (40.000 per GB di memoria), il resto su un file temporaneo. In nessun
     * caso la memoria del client cresce con il risultato.
     */
    static final deer.client.db.FetchStrategy FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.ALWAYS;
        }

        @Override
        public String toString() {
            return "FetchStrategy H2";
        }
    };

    /**
     * Le righe per viaggio della strategia predefinita: le usa solo un server
     * H2 ({@code jdbc:h2:tcp:}).
     */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return FETCH;
    }

    /** Il letterale Unicode dello standard: {@code U&'…\000D…'}. */
    @Override
    public String controlLiteral(String text) {
        return "U&" + ControlCharacters.escaped(stringLiteral(text.replace("\\", "\\\\")), "\\%04X"::formatted);
    }

    /** {@code TIMESTAMP '…'} e {@code TIME '…'} non tengono lo scostamento: con il fuso si scrivono per intero. */
    @Override
    public String valueLiteral(Object value, int jdbcType) {
        if (value instanceof Object[] items) {
            return java.util.Arrays.stream(items).map(i -> valueLiteral(i, java.sql.Types.VARCHAR))
                    .collect(java.util.stream.Collectors.joining(", ", "ARRAY[", "]"));
        }
        String zoned = DatabasePlugin.zonedLiteral(value);
        return zoned != null ? zoned : DatabasePlugin.super.valueLiteral(value, jdbcType);
    }

    /**
     * Per H2 una stringa diretta a un array ne è il solo elemento: servono gli elementi, che poi converte nel
     * tipo della colonna. Dal testo di binari, LOB, JSON e {@code ROW} avrebbe altri valori, senza un errore.
     */
    @Override
    public ArrayBinding arrayBinding(deer.client.db.ColumnDef column) {
        return arrayBinding(column.typeName());
    }

    private static ArrayBinding arrayBinding(String typeName) {
        String type = typeName.toUpperCase(Locale.ROOT);
        return type.startsWith("BINARY") || type.startsWith("JSON") || type.startsWith("ROW(")
                || type.startsWith("JAVA_OBJECT") || type.contains("LARGE OBJECT") ? ArrayBinding.REFUSED
                : ArrayBinding.ELEMENTS;
    }

    /** Un array si scrive elemento per elemento, {@code ARRAY['a', 'b']}: tra apici per H2 è un elemento solo. */
    @Override
    public String textLiteral(String text, int jdbcType) {
        Optional<Object[]> items = jdbcType == java.sql.Types.ARRAY ? ArrayElements.parse(text) : Optional.empty();
        return items.map(i -> valueLiteral(i, jdbcType))
                .orElseGet(() -> DatabasePlugin.super.textLiteral(text, jdbcType));
    }

    /** Rifiuta gli array che dal testo non si ricostruiscono, gli stessi di {@link #arrayBinding}. */
    @Override
    public String columnLiteral(String text, ColumnInfo column) {
        if (column.jdbcType() == java.sql.Types.ARRAY && column.typeName() != null
                && arrayBinding(column.typeName()) == ArrayBinding.REFUSED && ArrayElements.parse(text).isPresent()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.ARRAY_NOT_WRITTEN, column.label(),
                    column.typeName()));
        }
        return textLiteral(text, column.jdbcType());
    }

    /** Le colonne non testuali si cercano come testo con {@code CAST}. */
    @Override
    public Optional<String> searchableText(deer.client.db.ColumnDef column) {
        if (DatabasePlugin.binaryType(column.jdbcType())) {
            return Optional.empty();
        }
        String name = quoteIdentifier(column.name());
        return Optional.of(DatabasePlugin.textType(column.jdbcType()) ? name : "CAST(" + name + " AS VARCHAR)");
    }

    @Override
    public deer.client.db.AssignedColumns assignedColumns(Connection connection, deer.client.db.TableInfo table)
            throws SQLException {
        return deer.client.db.AssignedColumns.read(connection, table, "SELECT COLUMN_NAME"
                + " FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = COALESCE(?, CURRENT_SCHEMA)"
                + " AND TABLE_NAME = ? AND IDENTITY_GENERATION = 'ALWAYS'", deer.client.db.IdentityInsert.OVERRIDING);
    }
}
