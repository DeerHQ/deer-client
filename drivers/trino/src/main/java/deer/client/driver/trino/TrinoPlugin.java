package deer.client.driver.trino;

import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.ControlCharacters;
import deer.client.db.DatabasePlugin;
import deer.client.db.DbProblem;
import deer.client.db.DdlWriter;
import deer.client.db.DriverSource;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MavenArtifact;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.TableLimit;
import deer.client.sql.SqlFlavor;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Trino con il suo driver JDBC (Apache-2.0), scaricato su richiesta. Un
 * server Trino interroga molti cataloghi (uno per sorgente): il navigator
 * parte dai cataloghi, e i nomi si scrivono {@code catalogo.schema.oggetto}.
 * Il campo «database» del profilo è il catalogo, o {@code catalogo/schema}.
 *
 * <p>Il monitor mostra le query da {@code system.runtime.queries} e le ferma
 * con {@code system.runtime.kill_query}. Trino non ha sequenze.
 */
public final class TrinoPlugin implements DatabasePlugin {
    private static final Pattern CASTS_FROM_TEXT = Pattern.compile("(varchar|char|decimal|timestamp)(\\([0-9, ]+\\))?|time\\(0\\)"
            + "|tinyint|smallint|integer|bigint|real|double|boolean|date|uuid|ipaddress");
    static final MavenArtifact TRINO_JDBC = new MavenArtifact("io.trino", "trino-jdbc", "484",
            "46476af2968e6f3234e8b22d7e29c26e6d7213ce88ab546a29c4c318c921cd34", 10_586_075L, "Apache License 2.0",
            "https://www.apache.org/licenses/LICENSE-2.0");

    private static final int AUTOCOMMIT_WRITE_CONFLICT = 25;

    /** Un nome che senza virgolette resta lo stesso. */
    private static final Pattern PLAIN_NAME = Pattern.compile("[a-z_][a-z0-9_]*");

    /** Parole chiave che la grammatica di Trino 476 non ammette come identificatori senza virgolette. */
    private static final Set<String> RESERVED_WORDS = Set.of(
            "alter", "and", "as", "auto", "between", "by", "case", "cast", "constraint", "create", "cross", "cube",
            "current_catalog", "current_date", "current_path", "current_role", "current_schema", "current_time",
            "current_timestamp", "current_user", "deallocate", "delete", "describe", "distinct", "drop", "else",
            "end", "escape", "except", "exists", "extract", "false", "for", "from", "full", "group", "grouping",
            "having", "in", "inner", "insert", "intersect", "into", "is", "join", "json_array", "json_exists",
            "json_object", "json_query", "json_table", "json_value", "left", "like", "listagg", "localtime",
            "localtimestamp", "natural", "normalize", "not", "null", "on", "or", "order", "outer", "prepare",
            "recursive", "right", "rollup", "select", "table", "then", "trim", "true", "uescape", "union", "unnest",
            "using", "values", "when", "where", "with");

    /** Un identificatore di query di Trino, come {@code 20261212_101500_00001_abcde}. */
    private static final Pattern QUERY_ID = Pattern.compile("[A-Za-z0-9_]{1,128}");

    /**
     * Colonne con una chiamata JDBC per schema, chiavi con una chiamata per
     * schema invece di due per tabella. Il driver di Trino non ha
     * chiavi: {@code getPrimaryKeys} e {@code getImportedKeys} mandano al
     * server una query {@code WHERE false} qualunque tabella si chieda
     * (trino-jdbc 484), quindi con 10.000 tabelle erano 20.000 query vuote.
     */
    @Override
    public List<deer.client.db.TableInfo> schemaModelWithViews(java.sql.Connection connection, String catalog,
            String schema, java.util.function.Consumer<List<deer.client.db.MetaNode>> onNames) throws java.sql.SQLException {
        return deer.client.db.JdbcMetadata.schemaModelWithViews(connection, catalog, schema, true, onNames);
    }

    @Override
    public String id() {
        return "trino";
    }

    @Override
    public String displayName() {
        return "Trino";
    }

    /** In ordine crescente i {@code NULL} vengono in fondo. */
    @Override
    public boolean ascendingNullsLast() {
        return true;
    }

    /** Fino a dodici, mentre il driver 484 arrotonda ai nanosecondi. */
    @Override
    public boolean temporalsBeyondNanos() {
        return true;
    }

    /** Un testo per una colonna di data e ora va scritto con la sua parola: Trino non converte un varchar. */
    @Override
    public String valueLiteral(Object value, int jdbcType) {
        if (value instanceof String s) {
            switch (jdbcType) {
                case java.sql.Types.TIME, java.sql.Types.TIME_WITH_TIMEZONE -> {
                    return "TIME " + stringLiteral(s);
                }
                case java.sql.Types.TIMESTAMP, java.sql.Types.TIMESTAMP_WITH_TIMEZONE -> {
                    return "TIMESTAMP " + stringLiteral(s);
                }
                default -> { }
            }
        }
        return DatabasePlugin.super.valueLiteral(value, jdbcType);
    }

    @Override
    public int defaultPort() {
        return 8080;
    }

    @Override
    public boolean fileBased() {
        return false;
    }

    @Override
    public deer.client.sql.IdentifierCase identifierCase() {
        return deer.client.sql.IdentifierCase.PRESERVED;
    }

    @Override
    public SqlFlavor flavor() {
        return SqlFlavor.STANDARD;
    }

    /** Il letterale Unicode dello standard: {@code U&'…\000D…'}. */
    @Override
    public String controlLiteral(String text) {
        return "U&" + ControlCharacters.escaped(stringLiteral(text.replace("\\", "\\\\")), "\\%04X"::formatted);
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Download(TRINO_JDBC, "io.trino.jdbc.TrinoDriver");
    }

    /**
     * {@code jdbc:trino://host:8080[/catalogo[/schema]]}: il database del
     * profilo è il catalogo, o {@code catalogo/schema}.
     */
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
        StringBuilder url = new StringBuilder("jdbc:trino://").append(host).append(':').append(port);
        for (String part : profile.database().split("/", 2)) {
            if (!part.isBlank()) {
                url.append('/').append(URLEncoder.encode(part.strip(), StandardCharsets.UTF_8).replace("+", "%20"));
            }
        }
        return url.toString();
    }

    /** {@code source}: il nome con cui le query compaiono nell'interfaccia di Trino. */
    @Override
    public java.util.Set<deer.client.core.SignIn.Kind> signInKinds() {
        return java.util.EnumSet.allOf(deer.client.core.SignIn.Kind.class);
    }

    @Override
    public void applyToken(Properties props, String token) {
        props.remove("password");
        props.setProperty("accessToken", token);
    }

    @Override
    public Properties connectionProperties(ConnectionProfile profile, char[] password) {
        Properties props = DatabasePlugin.super.connectionProperties(profile, password);
        props.putIfAbsent("source", "Deer Client");
        return props;
    }

    @Override
    public boolean usesCatalogs() {
        return true;
    }

    /**
     * {@code information_schema}, che ogni catalogo ha, e il catalogo
     * {@code system}, che ogni server ha: senza, la ricerca troverebbe le
     * tabelle di {@code system.runtime} e {@code system.metadata}.
     */
    @Override
    public boolean isSystemSchema(String schema) {
        String s = schema.toLowerCase(Locale.ROOT);
        return s.equals("information_schema") || s.equals("system");
    }

    /** Il DDL di una vista da {@code SHOW CREATE VIEW}; il resto come il predefinito. */
    @Override
    public String ddl(java.sql.Connection connection, MetaNode node) throws java.sql.SQLException {
        if (node.kind() != deer.client.db.MetaKind.VIEW) {
            return DatabasePlugin.super.ddl(connection, node);
        }
        try (var st = connection.createStatement();
                var rs = st.executeQuery("SHOW CREATE VIEW " + qualified(node))) {
            return rs.next() ? rs.getString(1) : DatabasePlugin.super.ddl(connection, node);
        }
    }

    /** {@code "catalogo"."schema"."nome"}, con le parti che il nodo ha. */
    @Override
    public String qualified(MetaNode node) {
        String name = DatabasePlugin.super.qualified(node);
        return node.catalog() == null || node.catalog().isEmpty() ? name
                : quoteIdentifier(node.catalog()) + "." + name;
    }

    /** {@code EXPLAIN}; con {@code analyze}, {@code EXPLAIN ANALYZE}, che esegue la query e misura ogni fase. */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        return List.of((analyze ? "EXPLAIN ANALYZE " : "EXPLAIN ") + DatabasePlugin.stripTerminator(sql));
    }

    /**
     * Le query non finite da {@code system.runtime.queries}. Trino non ha
     * sessioni: l'identificatore è quello della query; il catalogo non c'è.
     */
    @Override
    public Optional<String> sessionsQuery() {
        return Optional.of("SELECT query_id AS id, \"user\" AS user_name, '' AS database_name, state, query, "
                + "created AS started_at, CASE WHEN state = 'QUEUED' THEN 'in coda' ELSE '' END AS waiting "
                + "FROM system.runtime.queries WHERE state NOT IN ('FINISHED', 'FAILED') ORDER BY created");
    }

    /** {@code system.runtime.kill_query}: ferma la query. */
    @Override
    public Optional<String> cancelSessionSql(String id) {
        return Optional.of("CALL system.runtime.kill_query(query_id => '" + queryId(id)
                + "', message => 'Fermata da Deer Client')");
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

    // Trino non ha trigger né INFORMATION_SCHEMA.TRIGGERS.
    @Override
    public Optional<String> triggersQuery() {
        return Optional.empty();
    }

    // Trino non ha chiavi esterne: il driver risponde «exported keys not supported».
    @Override
    public boolean readsReferences() {
        return false;
    }

    /** {@code USE schema}, nel catalogo corrente della sessione. */
    @Override
    public Optional<String> setSchemaSql(String schema) {
        return Optional.of("USE " + quoteIdentifier(schema));
    }

    @Override
    public List<String> commonTypes() {
        return List.of("integer", "bigint", "smallint", "tinyint", "decimal(10,2)", "double", "real", "boolean",
                "varchar", "varchar(255)", "char(10)", "date", "time", "timestamp(3)", "timestamp(3) with time zone",
                "json", "uuid", "varbinary", "array(varchar)", "map(varchar, varchar)");
    }

    /**
     * {@code VARCHAR} e {@code VARBINARY} senza lunghezza per testi e dati binari lunghi: Trino non ha né
     * {@code CLOB} né {@code BLOB}. Senza precisione {@code TIME} e {@code TIMESTAMP} tengono i millisecondi:
     * con più decimali si scrive.
     */
    @Override
    public String portableColumnType(int jdbcType, int size, int scale) {
        String precision = scale > 3 ? "(" + Math.min(scale, 12) + ")" : "";
        return switch (jdbcType) {
            case java.sql.Types.TIME -> "TIME" + precision;
            case java.sql.Types.TIME_WITH_TIMEZONE -> "TIME" + precision + " WITH TIME ZONE";
            case java.sql.Types.TIMESTAMP -> "TIMESTAMP" + precision;
            case java.sql.Types.TIMESTAMP_WITH_TIMEZONE -> "TIMESTAMP" + precision + " WITH TIME ZONE";
            default -> DdlWriter.portableType(jdbcType, size, scale, "VARCHAR", "VARBINARY");
        };
    }

    /** {@code AUTOCOMMIT_WRITE_CONFLICT}: molti connettori, come {@code memory}, non hanno transazioni. */
    @Override
    public boolean writesOnlyInAutoCommit(java.sql.SQLException error) {
        return error.getErrorCode() == AUTOCOMMIT_WRITE_CONFLICT;
    }

    /**
     * Il driver 484 non accetta {@link LocalTime} né {@link OffsetDateTime}, e di un {@link OffsetTime} scrive lo
     * scostamento senza i minuti, che il server rifiuta.
     */
    @Override
    public String temporalParameter(Temporal value) {
        return switch (value) {
            case LocalTime t -> t.toString();
            case OffsetTime t -> t.toLocalTime() + offset(t.getOffset());
            case OffsetDateTime t -> {
                // Trino non tiene i secondi di uno scostamento, come quello di Roma prima del 1893: resta l'istante.
                OffsetDateTime d = t.getOffset().getTotalSeconds() % 60 == 0 ? t
                        : t.withOffsetSameInstant(ZoneOffset.UTC);
                yield d.toLocalDate() + " " + d.toLocalTime() + offset(d.getOffset());
            }
            default -> null;
        };
    }

    private static String offset(ZoneOffset offset) {
        return offset.equals(ZoneOffset.UTC) ? " +00:00" : " " + offset.getId();
    }

    /** Il driver 484 non ha i tipi con il fuso in {@code setNull}. */
    @Override
    public int nullParameterType(int jdbcType) {
        return jdbcType == java.sql.Types.TIME_WITH_TIMEZONE || jdbcType == java.sql.Types.TIMESTAMP_WITH_TIMEZONE
                ? java.sql.Types.NULL : jdbcType;
    }

    /** Trino non ha chiavi primarie, chiavi esterne, indici e valori predefiniti, qualunque sia il connettore. */
    @Override
    public List<Explanation> unsupportedIn(TableInfo table) {
        List<Explanation> out = new ArrayList<>();
        if (!table.primaryKey().isEmpty()) {
            out.add(TableLimit.primaryKey(table.table(), table.primaryKey()));
        }
        table.foreignKeys().forEach(fk -> out.add(TableLimit.foreignKey(table.table(), fk)));
        table.indexes().stream().filter(i -> !i.unique() || !i.columns().equals(table.primaryKey()))
                .forEach(i -> out.add(TableLimit.index(table.table(), i)));
        table.columns().stream().filter(TrinoPlugin::hasDefault)
                .forEach(c -> out.add(TableLimit.defaultValue(table.table(), c)));
        return List.copyOf(out);
    }

    @Override
    public Optional<Explanation> createTableCaveat() {
        return Optional.of(Explanation.of(TrinoNote.CONNECTOR));
    }

    /**
     * Un'istruzione sola, con i commenti dentro: se il connettore non li accetta la tabella non nasce a metà.
     * Ciò che manca ({@link #unsupportedIn}) è scritto sopra.
     */
    @Override
    public String createTableSql(TableInfo table) {
        StringBuilder out = new StringBuilder();
        unsupportedIn(table).forEach(x -> out.append(DdlWriter.unsupported(x)).append('\n'));
        List<String> lines = table.columns().stream().map(c -> "    " + columnDefinition(c)
                + comment(c.comment())).toList();
        return out.append("CREATE TABLE ").append(qualified(table.table())).append(" (\n")
                .append(String.join(",\n", lines)).append("\n)").append(comment(table.comment())).append(";\n")
                .toString();
    }

    private static String comment(String text) {
        return text.isEmpty() ? "" : " COMMENT " + DdlWriter.literal(text);
    }

    private static boolean hasDefault(ColumnDef c) {
        return c.defaultValue() != null && !c.defaultValue().isBlank();
    }

    /** Senza {@code DEFAULT}: chi la usa dice che manca. */
    @Override
    public String columnDefinition(ColumnDef c) {
        return quoteIdentifier(c.name()) + " " + DdlWriter.typeOf(c) + (c.nullable() ? "" : " NOT NULL");
    }

    @Override
    public String addColumnSql(MetaNode table, ColumnDef column) {
        String add = DatabasePlugin.super.addColumnSql(table, column);
        return hasDefault(column) ? DdlWriter.unsupported(TableLimit.defaultValue(table, column)) + "\n" + add : add;
    }

    @Override
    public String setDefaultSql(MetaNode table, ColumnDef column) {
        return hasDefault(column) ? DdlWriter.unsupported(TableLimit.defaultValue(table, column))
                : DdlWriter.unsupported(TrinoNote.NO_DEFAULT_TO_DROP, column.name(), table.name());
    }

    /**
     * Trino ha {@code DROP NOT NULL}, ma non il contrario. In Trino 476 il comando cerca il nome della colonna
     * comprese le virgolette, quindi si può scrivere solo per i nomi che non le richiedono.
     */
    @Override
    public String setNullableSql(MetaNode table, ColumnDef column) {
        if (!column.nullable()) {
            return DdlWriter.unsupported(TrinoNote.NO_SET_NOT_NULL, column.name(), table.name());
        }
        String name = column.name();
        if (!PLAIN_NAME.matcher(name).matches() || RESERVED_WORDS.contains(name)) {
            return DdlWriter.unsupported(TrinoNote.NO_DROP_NOT_NULL_QUOTED, name, table.name());
        }
        return "ALTER TABLE " + qualified(table) + " ALTER COLUMN " + name + " DROP NOT NULL;";
    }

    @Override
    public String addPrimaryKeySql(MetaNode table, List<String> columns) {
        return DdlWriter.unsupported(TableLimit.primaryKey(table, columns));
    }

    @Override
    public String addForeignKeySql(MetaNode table, ForeignKeyDef foreignKey) {
        return DdlWriter.unsupported(TableLimit.foreignKey(table, foreignKey));
    }

    @Override
    public String createIndexSql(MetaNode table, IndexDef index) {
        return DdlWriter.unsupported(TableLimit.index(table, index));
    }

    @Override
    public boolean supportsSequences() {
        return false;
    }

    @Override
    public String createSequenceSql(String schema, String name, long start, long increment) {
        return DdlWriter.unsupported(TrinoNote.NO_SEQUENCES);
    }

    /**
     * {@code SSL=true} e {@code SSLVerification} (NONE, CA, FULL) del driver;
     * la CA in {@code SSLTrustStorePath} e il certificato del client in
     * {@code SSLKeyStorePath}, che il driver accetta anche in PEM.
     */
    @Override
    public Map<String, String> sslProperties(SslSettings ssl) {
        Map<String, String> out = new LinkedHashMap<>();
        switch (ssl.mode()) {
            case DEFAULT -> {
                return Map.of();
            }
            case DISABLE -> out.put("SSL", "false");
            case REQUIRE -> {
                out.put("SSL", "true");
                out.put("SSLVerification", "NONE");
            }
            case VERIFY_CA -> {
                out.put("SSL", "true");
                out.put("SSLVerification", "CA");
            }
            case VERIFY_FULL -> {
                out.put("SSL", "true");
                out.put("SSLVerification", "FULL");
            }
        }
        if (ssl.mode() != SslMode.DISABLE) {
            if (!ssl.caCertificate().isEmpty()) {
                out.put("SSLTrustStorePath", ssl.caCertificate());
            }
            if (!ssl.clientCertificate().isEmpty()) {
                out.put("SSLKeyStorePath", ssl.clientCertificate());
            }
        }
        return Map.copyOf(out);
    }

    /** Il driver passa da un proxy SOCKS da sé: {@code socksProxy=host:porta}. */
    @Override
    public Map<String, String> socksProperties(String host, int port) {
        return Map.of("socksProxy", host + ":" + port);
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione scritta da altri

    @Override
    public List<String> urlPrefixes() {
        return List.of("jdbc:trino:");
    }

    /**
     * Lo schema degli URL ({@code trino://} di SQLAlchemy), gli id di DBeaver
     * ({@code trino_jdbc}) e di DataGrip ({@code trino}), e Starburst, che è
     * Trino.
     */
    @Override
    public List<String> knownNames() {
        return List.of("trino", "trino_jdbc", "trino-jdbc", "starburst");
    }

    @Override
    public List<String> dockerImages() {
        return List.of("trinodb/trino", "starburstdata/starburst-enterprise");
    }

    /**
     * trino-jdbc 484 scarica le pagine del risultato da un thread a parte, in
     * una coda di al più 50.000 righe ({@code AsyncResultIterator}); il fetch
     * size non cambia niente. Il protocollo di Trino chiede le righe con più
     * richieste HTTP ({@code nextUri}): la prima pagina non arriva mai con un
     * viaggio solo.
     */
    static final deer.client.db.FetchStrategy FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.ALWAYS;
        }

        @Override
        public String toString() {
            return "FetchStrategy Trino";
        }
    };

    /** Trino non ha la parola chiave {@code DEFAULT} tra i valori. */
    @Override
    public boolean acceptsDefaultInValues() {
        return false;
    }

    /**
     * Le righe per viaggio della strategia predefinita: il driver le ignora.
     */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return FETCH;
    }

    /** I tipi semplici si cercano con {@code CAST}, {@code json} con {@code json_format}; quelli composti no. */
    @Override
    public Optional<String> searchableText(deer.client.db.ColumnDef column) {
        String name = quoteIdentifier(column.name());
        String type = column.typeName() == null ? "" : column.typeName().toLowerCase(java.util.Locale.ROOT);
        if (DatabasePlugin.textType(column.jdbcType())) {
            return Optional.of(name);
        }
        if (type.equals("json")) {
            return Optional.of("json_format(" + name + ")");
        }
        boolean composite = type.startsWith("array") || type.startsWith("map") || type.startsWith("row");
        return composite || DatabasePlugin.binaryType(column.jdbcType()) ? Optional.empty()
                : Optional.of("CAST(" + name + " AS VARCHAR)");
    }

    /**
     * Trino non converte un testo nel tipo della colonna: serve un {@code CAST}. Un array di valori semplici si
     * riscrive elemento per elemento. Per {@code map}, {@code row}, intervalli, date con il fuso e ore con i
     * decimali il testo della griglia non dice tutto il valore, e si rifiuta.
     */
    @Override
    public String columnLiteral(String text, ColumnInfo column) {
        return columnLiteral(text, column, this::stringLiteral);
    }

    /** I caratteri di controllo stanno dentro la conversione, che resta quella della colonna. */
    @Override
    public String shownColumnLiteral(String text, ColumnInfo column) {
        return columnLiteral(text, column, s -> ControlCharacters.in(s) ? controlLiteral(s) : stringLiteral(s));
    }

    private String columnLiteral(String text, ColumnInfo column, UnaryOperator<String> strings) {
        String type = column.typeName() == null ? "" : column.typeName().toLowerCase(Locale.ROOT);
        if (type.isEmpty() || type.startsWith("varchar") || type.startsWith("char")) {
            return strings.apply(text);
        }
        if (type.equals("json")) {
            // La parola JSON vuole un letterale semplice, non uno U&'…'.
            String literal = strings.apply(text);
            return literal.startsWith("'") ? "JSON " + literal : "json_parse(" + literal + ")";
        }
        if (type.startsWith("array(") && text.startsWith("{")
                && castsFromText(type.substring("array(".length(), type.length() - 1))) {
            List<String> items = TrinoArrayText.items(text).stream()
                    .map(e -> e.map(strings).orElse("NULL")).toList();
            return "CAST(ARRAY[" + String.join(", ", items) + "] AS " + type + ")";
        }
        if (!castsFromText(type)) {
            throw new ExplainedArgumentException(Explanation.of(TrinoNote.NO_LITERAL, column.label(),
                    column.typeName()));
        }
        return "CAST(" + strings.apply(text) + " AS " + type + ")";
    }

    /** I tipi per cui {@code CAST} del testo mostrato ridà lo stesso valore. */
    private static boolean castsFromText(String type) {
        return CASTS_FROM_TEXT.matcher(type).matches();
    }
}
