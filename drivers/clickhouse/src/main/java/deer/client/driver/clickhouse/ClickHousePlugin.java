package deer.client.driver.clickhouse;

import deer.client.db.ControlCharacters;
import deer.client.db.DbText;
import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.DbProblem;
import deer.client.db.DdlWriter;
import deer.client.db.DriverSource;
import deer.client.db.MavenArtifact;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.TableInfo;
import deer.client.sql.SqlFlavor;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * ClickHouse con il driver JDBC ufficiale (Apache-2.0), che parla HTTP:
 * porta 8123, 8443 con TLS. Si scarica da Maven Central il jar con
 * classificatore {@code all}, che contiene le sue dipendenze (client HTTP,
 * compressione): la libreria dei driver carica un jar solo.
 *
 * <p>Il driver mostra i database come schemi ({@code jdbc_schema_term=schema},
 * il predefinito). Identificatori tra apici inversi; nei letterali la barra
 * rovesciata è un escape. Niente transazioni, sequenze né {@code MERGE}: le
 * operazioni che li chiedono restano un commento.
 */
public final class ClickHousePlugin implements DatabasePlugin {
    static final MavenArtifact CLICKHOUSE_JDBC = new MavenArtifact("com.clickhouse", "clickhouse-jdbc", "0.11.3",
            "23ec70e651d69b6e761a1a3fed2fcff749c99a97c39696087d7ca8177ef2a2a2", 13_767_454L, "Apache License 2.0",
            "https://www.apache.org/licenses/LICENSE-2.0", "all");

    /** Identificatori tra apici inversi, letterali con escape a barra rovesciata. Commenta con {@code "# "} e {@code #!}: altrove # è un errore. */
    static final SqlFlavor FLAVOR = new SqlFlavor("clickhouse", false, false, true, false, true, true);

    private static final Set<String> SYSTEM_SCHEMAS = Set.of("system", "information_schema");
    /** Un query_id: di solito un UUID, comunque senza apici né spazi. */
    private static final Pattern QUERY_ID = Pattern.compile("[A-Za-z0-9._:-]{1,128}");

    /**
     * Colonne e chiavi con una chiamata JDBC per schema: il driver
     * accetta una tabella {@code null} e dà le colonne della chiave primaria
     * di tutte le tabelle del database (provato con clickhouse-jdbc 0.11.3 su
     * ClickHouse 25.8). Chiavi esterne non ce ne sono: prima erano due
     * chiamate per tabella, una delle quali vuota.
     */
    @Override
    public List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            java.util.function.Consumer<List<MetaNode>> onNames) throws SQLException {
        return deer.client.db.JdbcMetadata.schemaModelWithViews(connection, catalog, schema, true, onNames);
    }

    @Override
    public String id() {
        return "clickhouse";
    }

    @Override
    public String displayName() {
        return "ClickHouse";
    }

    /** In ordine crescente i {@code NULL} vengono in fondo. */
    @Override
    public boolean ascendingNullsLast() {
        return true;
    }

    @Override
    public int defaultPort() {
        return 8123;
    }

    @Override
    public boolean fileBased() {
        return false;
    }

    @Override
    public deer.client.sql.IdentifierCase identifierCase() {
        return deer.client.sql.IdentifierCase.EXACT;
    }

    @Override
    public Optional<String> currentSchema(java.sql.Connection connection) throws java.sql.SQLException {
        try (java.sql.Statement st = connection.createStatement();
                java.sql.ResultSet rs = st.executeQuery("SELECT currentDatabase()")) {
            return Optional.ofNullable(rs.next() ? rs.getString(1) : null).filter(s -> !s.isEmpty());
        }
    }

    @Override
    public SqlFlavor flavor() {
        return FLAVOR;
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Download(CLICKHOUSE_JDBC, "com.clickhouse.jdbc.Driver");
    }

    /** {@code jdbc:clickhouse://host:8123/database}; senza database, {@code default}. */
    @Override
    public String jdbcUrl(ConnectionProfile profile) {
        if (!profile.customUrl().isEmpty()) {
            return profile.customUrl();
        }
        String host = profile.host().isEmpty() ? "localhost" : profile.host();
        if (host.contains(":") && !host.startsWith("[")) {
            host = "[" + host + "]";
        }
        int port = profile.port() == 0 ? defaultPort() : profile.port();
        String db = profile.database().isEmpty() ? "default" : profile.database();
        return "jdbc:clickhouse://" + host + ":" + port + "/"
                + URLEncoder.encode(db, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** Il nome del client nei log di ClickHouse ({@code system.query_log}). */
    @Override
    public Properties connectionProperties(ConnectionProfile profile, char[] password) {
        Properties props = DatabasePlugin.super.connectionProperties(profile, password);
        props.putIfAbsent("client_name", "Deer Client");
        return props;
    }

    @Override
    public boolean isSystemSchema(String schema) {
        return SYSTEM_SCHEMAS.contains(schema.toLowerCase(Locale.ROOT));
    }

    /** Apici inversi; la barra rovesciata e l'apice inverso dentro il nome con l'escape. */
    @Override
    public String quoteIdentifier(String identifier) {
        return "`" + identifier.replace("\\", "\\\\").replace("`", "\\`") + "`";
    }

    /**
     * In ClickHouse la barra rovesciata è un escape anche nei letterali: si
     * raddoppia. L'apice si raddoppia anche lui, come nello standard, e non si
     * scrive {@code \'}: così uno script esportato si divide in istruzioni
     * anche con un lettore che non conosce l'escape con la barra.
     */
    @Override
    public String stringLiteral(String text) {
        if (text.indexOf('\0') >= 0) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NUL_CHARACTER));
        }
        return "'" + text.replace("\\", "\\\\").replace("'", "''") + "'";
    }

    /** La barra rovesciata è un escape anche per un carattere qualsiasi: {@code '\x0D'}. */
    @Override
    public String controlLiteral(String text) {
        return ControlCharacters.escaped(stringLiteral(text), "\\x%02X"::formatted);
    }

    @Override
    public String columnLiteral(String text, ColumnInfo column) {
        if (arrayDepth(column.typeName()) > 0 && !text.stripLeading().startsWith("[")) {
            throw new ExplainedArgumentException(
                    Explanation.of(DbProblem.ARRAY_NOT_WRITTEN, column.label(), column.typeName()));
        }
        return DatabasePlugin.super.columnLiteral(text, column);
    }

    @Override
    public String composedText(Object value) {
        return ClickHouseValues.text(value);
    }

    @Override
    public String arrayText(ResultSet row, int column, Array value) throws SQLException {
        return ClickHouseValues.array(value.getArray(), arrayDepth(row.getMetaData().getColumnTypeName(column)));
    }

    /** Il driver usa array Java anche per le tuple; il tipo dice quante parentesi quadre servono. */
    private static int arrayDepth(String type) {
        if (type == null) {
            return 0;
        }
        String array = "Array(";
        int depth = 0;
        while (type.regionMatches(true, depth * array.length(), array, 0, array.length())) {
            depth++;
        }
        return depth;
    }

    /** I dizionari e le viste materializzate di ogni database. */
    @Override
    public List<ObjectFolder> extraFolders() {
        return List.of(
                new ObjectFolder(MetaKind.MATERIALIZED_VIEW, DbText.MATERIALIZED_VIEWS.text(),
                        "SELECT name, '' FROM system.tables WHERE database = ? AND engine = 'MaterializedView' "
                                + "ORDER BY 1"),
                new ObjectFolder(MetaKind.OTHER, DbText.DICTIONARIES.text(),
                        "SELECT name, status FROM system.dictionaries WHERE database = ? ORDER BY 1"));
    }

    /**
     * {@code EXPLAIN <sql>}: il piano logico. ClickHouse non ha un piano
     * misurato che esegua l'istruzione, e {@code analyze} si ignora.
     */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        return List.of("EXPLAIN " + DatabasePlugin.stripTerminator(sql));
    }

    /**
     * Il DDL da {@code SHOW CREATE TABLE} (anche per viste e viste
     * materializzate) e {@code SHOW CREATE DICTIONARY} per gli oggetti
     * {@link MetaKind#OTHER} di questo plugin, i dizionari.
     */
    @Override
    public String ddl(Connection connection, MetaNode node) throws SQLException {
        Optional<String> sql = showCreate(node);
        if (sql.isEmpty()) {
            return DatabasePlugin.super.ddl(connection, node);
        }
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql.get())) {
            if (!rs.next()) {
                return DdlWriter.unavailable(node);
            }
            String text = rs.getString(1);
            return text == null || text.isBlank() ? DdlWriter.unavailable(node) : text.strip() + ";\n";
        }
    }

    Optional<String> showCreate(MetaNode node) {
        return switch (node.kind()) {
            case TABLE, SYSTEM_TABLE, VIEW, MATERIALIZED_VIEW -> Optional.of("SHOW CREATE TABLE " + qualified(node));
            case OTHER -> Optional.of("SHOW CREATE DICTIONARY " + qualified(node));
            default -> Optional.empty();
        };
    }

    // ClickHouse non ha trigger e non espone INFORMATION_SCHEMA.TRIGGERS.
    @Override
    public Optional<String> triggersQuery() {
        return Optional.empty();
    }

    /** Le query in corso da {@code system.processes}: l'identificatore è il {@code query_id}. */
    @Override
    public Optional<String> sessionsQuery() {
        return Optional.of("SELECT query_id AS id, user AS user_name, current_database AS database_name, "
                + "if(is_cancelled, 'annullata', 'in corso') AS state, query, "
                + "now() - toIntervalSecond(toUInt64(elapsed)) AS started_at, '' AS waiting "
                + "FROM system.processes ORDER BY elapsed DESC");
    }

    /** {@code KILL QUERY ... ASYNC}: chiede di fermare la query senza aspettare. */
    @Override
    public Optional<String> cancelSessionSql(String id) {
        return Optional.of("KILL QUERY WHERE query_id = '" + queryId(id) + "' ASYNC");
    }

    /**
     * Controlla che l'identificatore della query non possa chiudere il
     * letterale in cui finisce.
     *
     * @throws IllegalArgumentException se ha una forma inattesa
     */
    static String queryId(String id) {
        String s = id == null ? "" : id.strip();
        if (!QUERY_ID.matcher(s).matches()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.BAD_QUERY_ID, id));
        }
        return s;
    }

    /** Query in corso, query eseguite e righe lette dall'avvio, da {@code system.events}. */
    @Override
    public Optional<String> statsQuery() {
        return Optional.of("SELECT (SELECT count() FROM system.processes) AS sessioni, "
                + "(SELECT sum(value) FROM system.events WHERE event = 'Query') AS transazioni, "
                + "(SELECT sum(value) FROM system.events WHERE event = 'SelectedRows') AS letture");
    }

    /** Dati compressi su disco delle parti attive, da {@code system.parts}. */
    @Override
    public Optional<String> tableSizeQuery() {
        return Optional.of("SELECT sum(bytes_on_disk) FROM system.parts WHERE database = ? AND table = ? AND active");
    }

    @Override
    public List<String> commonTypes() {
        return List.of("UInt8", "UInt32", "UInt64", "Int32", "Int64", "Float64", "Decimal(18, 2)", "Bool", "String",
                "FixedString(16)", "UUID", "Date", "Date32", "DateTime", "DateTime64(3)", "IPv4", "IPv6", "JSON",
                "Array(String)", "Map(String, String)", "LowCardinality(String)", "Nullable(String)");
    }

    /**
     * La colonna come la vuole ClickHouse: il tipo, dentro
     * {@code Nullable(...)} se la colonna ammette valori nulli e il tipo non
     * lo dice già (senza, un NULL diventerebbe il valore predefinito del
     * tipo), poi {@code DEFAULT} e {@code COMMENT}. Il modificatore
     * {@code NULL} dopo il tipo non si usa: {@code ALTER TABLE ... ADD COLUMN}
     * lo rifiuta dopo un tipo con parametri (visto su ClickHouse 25.8).
     */
    @Override
    public String columnDefinition(ColumnDef column) {
        String type = DdlWriter.typeOf(column);
        StringBuilder sb = new StringBuilder(quoteIdentifier(column.name())).append(' ')
                .append(column.nullable() ? nullable(type) : type);
        if (column.defaultValue() != null && !column.defaultValue().isBlank()) {
            sb.append(" DEFAULT ").append(column.defaultValue().strip());
        }
        if (!column.comment().isEmpty()) {
            sb.append(" COMMENT ").append(stringLiteral(column.comment()));
        }
        return sb.toString();
    }

    @Override
    public String alterColumnTypeSql(MetaNode table, ColumnDef column) {
        String type = DdlWriter.typeOf(column);
        return "ALTER TABLE " + qualified(table) + " MODIFY COLUMN " + quoteIdentifier(column.name())
                + " " + (column.nullable() ? nullable(type) : type) + ";";
    }

    /** Il tipo che accetta NULL. Array, mappe e tuple non possono: restano come sono. */
    private static String nullable(String type) {
        String t = type.strip();
        String lower = t.toLowerCase(Locale.ROOT);
        if (nullableType(t) || lower.startsWith("array(") || lower.startsWith("map(")
                || lower.startsWith("tuple(") || lower.startsWith("nested(")) {
            return t;
        }
        if (lower.startsWith("lowcardinality(") && t.endsWith(")")) {
            return "LowCardinality(Nullable(" + t.substring("lowcardinality(".length(), t.length() - 1) + "))";
        }
        return "Nullable(" + t + ")";
    }

    private static boolean nullableType(String type) {
        String t = type.strip().toLowerCase(Locale.ROOT);
        return t.startsWith("nullable(") || t.startsWith("lowcardinality(nullable(");
    }

    /**
     * I tipi nativi di ClickHouse per una tabella copiata da un altro
     * database: i nomi dello standard come {@code CLOB} o
     * {@code TIMESTAMP WITH TIME ZONE} qui non esistono. Testi e dati binari
     * diventano {@code String}, l'ora del giorno anche (ClickHouse non ha un
     * tipo per l'ora sola).
     */
    @Override
    public String portableColumnType(int jdbcType, int size, int scale) {
        return switch (jdbcType) {
            case java.sql.Types.BIT, java.sql.Types.BOOLEAN -> "Bool";
            case java.sql.Types.TINYINT, java.sql.Types.SMALLINT -> "Int16";
            case java.sql.Types.INTEGER -> "Int32";
            case java.sql.Types.BIGINT -> "Int64";
            case java.sql.Types.DECIMAL, java.sql.Types.NUMERIC -> DdlWriter.decimalType(size, scale, 76, 76,
                    "DECIMAL(76,38)").replace("DECIMAL", "Decimal").replace(",", ", ");
            case java.sql.Types.REAL -> "Float32";
            case java.sql.Types.FLOAT, java.sql.Types.DOUBLE -> "Float64";
            case java.sql.Types.DATE -> "Date32";
            case java.sql.Types.TIMESTAMP, java.sql.Types.TIMESTAMP_WITH_TIMEZONE ->
                    "DateTime64(" + Math.clamp(scale, 3, 9) + ")";
            default -> "String";
        };
    }

    /**
     * {@code CREATE TABLE} con il motore MergeTree: senza {@code ENGINE}
     * ClickHouse rifiuta la tabella o ne sceglie uno che dipende dal server.
     * La chiave primaria diventa {@code ORDER BY}; senza, {@code ORDER BY tuple()}.
     * Chiavi esterne e indici non ci sono: ClickHouse non ha né le une né gli
     * indici unici. Il commento della tabella va nella clausola {@code COMMENT}.
     */
    @Override
    public String createTableSql(TableInfo table) {
        List<String> lines = table.columns().stream().map(c -> "    " + columnDefinition(c)).toList();
        StringBuilder out = new StringBuilder("CREATE TABLE ").append(qualified(table.table())).append(" (\n")
                .append(String.join(",\n", lines)).append("\n)\nENGINE = MergeTree\nORDER BY ");
        List<String> key = table.primaryKey();
        out.append(key.isEmpty() ? "tuple()" : "(" + DdlWriter.columnList(key, this) + ")");
        boolean nullableKey = key.stream().map(table::column).flatMap(Optional::stream)
                .anyMatch(c -> c.nullable() || nullableType(DdlWriter.typeOf(c)));
        if (nullableKey) {
            out.append("\nSETTINGS allow_nullable_key = 1");
        }
        if (!table.comment().isEmpty()) {
            out.append("\nCOMMENT ").append(stringLiteral(table.comment()));
        }
        return out.append(";\n").toString();
    }

    // La chiave primaria di MergeTree ordina le righe ma ammette duplicati.
    @Override
    public boolean enforcesRowKeys() {
        return false;
    }

    @Override
    public boolean supportsSequences() {
        return false;
    }

    @Override
    public String createSequenceSql(String schema, String name, long start, long increment) {
        return DdlWriter.unsupported(ClickHouseNote.NO_SEQUENCES);
    }

    /** ClickHouse non ha {@code MERGE} né upsert: un'altra riga con la stessa chiave si aggiunge. */
    @Override
    public String mergeSql(MetaNode table, List<String> columns, List<String> key, List<String> values) {
        return DdlWriter.unsupported(ClickHouseNote.NO_MERGE);
    }

    /** {@code USE database}. */
    @Override
    public Optional<String> setSchemaSql(String schema) {
        return Optional.of("USE " + quoteIdentifier(schema));
    }

    /** Il driver parla HTTP, senza sessione: una {@code USE} vale solo per lo {@code Statement} che l'ha eseguita. */
    @Override
    public void databaseUsed(Connection connection, String database) throws SQLException {
        connection.setSchema(database);
    }

    /**
     * {@code ssl} e {@code ssl_mode} del driver (TRUST, VERIFY_CA, STRICT),
     * con la CA ({@code sslrootcert}), il certificato ({@code sslcert}) e la
     * chiave del client ({@code ssl_key}) in PEM. Con TLS la porta di solito
     * è 8443.
     */
    @Override
    public Map<String, String> sslProperties(SslSettings ssl) {
        Map<String, String> out = new LinkedHashMap<>();
        switch (ssl.mode()) {
            case DEFAULT -> {
                return Map.of();
            }
            case DISABLE -> out.put("ssl", "false");
            case REQUIRE -> {
                out.put("ssl", "true");
                out.put("ssl_mode", "TRUST");
            }
            case VERIFY_CA -> {
                out.put("ssl", "true");
                out.put("ssl_mode", "VERIFY_CA");
            }
            case VERIFY_FULL -> {
                out.put("ssl", "true");
                out.put("ssl_mode", "STRICT");
            }
        }
        if (ssl.mode() != SslMode.DISABLE) {
            putIfSet(out, "sslrootcert", ssl.caCertificate());
            putIfSet(out, "sslcert", ssl.clientCertificate());
            putIfSet(out, "ssl_key", ssl.clientKey());
        }
        return Map.copyOf(out);
    }

    private static void putIfSet(Map<String, String> map, String key, String value) {
        if (!value.isEmpty()) {
            map.put(key, value);
        }
    }

    /** {@code connection_timeout} del client HTTP, in millisecondi. */
    @Override
    public Map<String, String> connectTimeoutProperties(int seconds) {
        return Map.of("connection_timeout", String.valueOf(seconds * 1000L));
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione scritta da altri

    /** {@code jdbc:clickhouse:} e la forma breve {@code jdbc:ch:}. */
    @Override
    public List<String> urlPrefixes() {
        return List.of("jdbc:clickhouse:", "jdbc:ch:");
    }

    /**
     * Lo schema degli URL ({@code clickhouse://}, {@code ch://}), gli id di
     * DBeaver ({@code clickhouse-com}, e {@code yandex-clickhouse} del driver
     * vecchio) e di DataGrip ({@code clickhouse}).
     */
    @Override
    public List<String> knownNames() {
        return List.of("clickhouse", "ch", "clickhouse-com", "com_clickhouse", "yandex-clickhouse",
                "clickhouse-jdbc");
    }

    @Override
    public List<String> dockerImages() {
        return List.of("clickhouse/clickhouse-server", "clickhouse", "yandex/clickhouse-server",
                "bitnami/clickhouse");
    }

    /** HTTP (8123) e HTTPS (8443): il driver JDBC non usa il protocollo nativo (9000). */
    @Override
    public List<Integer> discoveryPorts() {
        return List.of(8123, 8443);
    }

    /**
     * Il driver JDBC v2 di ClickHouse (0.11.3) fa una richiesta HTTP per
     * istruzione e legge la risposta dal flusso una riga alla volta
     * ({@code ResultSetImpl.next} su {@code ClickHouseBinaryFormatReader}); il
     * fetch size si ricorda e basta. Il risultato non sta tutto in memoria.
     */
    static final deer.client.db.FetchStrategy FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.ALWAYS;
        }

        @Override
        public String toString() {
            return "FetchStrategy ClickHouse";
        }
    };

    /**
     * Le righe per viaggio della strategia predefinita: il driver le ignora.
     */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return FETCH;
    }

    /** ClickHouse non ha {@code ESCAPE}: l'escape di {@code LIKE} è sempre la barra rovesciata. */
    @Override
    public ContainsPattern containsPattern(String text) {
        return new ContainsPattern("%" + text.replaceAll("[\\\\%_]", "\\\\$0") + "%", "");
    }

    /** {@code UPPER} vuole {@code String}: tutto il resto, anche un {@code Enum}, passa da {@code toString}. */
    @Override
    public Optional<String> searchableText(ColumnDef column) {
        String name = quoteIdentifier(column.name());
        String type = column.typeName() == null ? "" : column.typeName();
        boolean string = java.util.Set.of("String", "Nullable(String)", "LowCardinality(String)",
                "LowCardinality(Nullable(String))").contains(type);
        return Optional.of(string ? name : "toString(" + name + ")");
    }

    @Override
    public java.util.Set<deer.client.core.SignIn.Kind> signInKinds() {
        return java.util.EnumSet.allOf(deer.client.core.SignIn.Kind.class);
    }

    /** Il gettone va nell'intestazione {@code Bearer}, sempre con TLS. */
    @Override
    public void applyToken(java.util.Properties props, String token) {
        props.remove("password");
        props.setProperty("ssl", "true");
        props.setProperty("access_token", token);
    }
}
