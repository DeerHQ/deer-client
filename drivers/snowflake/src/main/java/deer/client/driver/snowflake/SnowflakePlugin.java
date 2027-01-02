package deer.client.driver.snowflake;

import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.core.SslSettings;
import deer.client.db.ControlCharacters;
import deer.client.db.DatabasePlugin;
import deer.client.db.DbProblem;
import deer.client.db.DdlWriter;
import deer.client.db.DriverSource;
import deer.client.db.MavenArtifact;
import deer.client.db.MetaNode;
import deer.client.sql.SqlFlavor;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * Snowflake con il suo driver JDBC (Apache-2.0), scaricato su richiesta: il
 * jar contiene le sue dipendenze e pesa circa 95 MB. Il server è
 * {@code <account>.snowflakecomputing.com} sulla porta 443, sempre in TLS; se
 * il profilo dà solo l'identificatore dell'account, il dominio si aggiunge.
 * Il campo «database» del profilo è il database, o {@code database/schema}.
 *
 * <p>I risultati si chiedono in JSON ({@code JDBC_QUERY_RESULT_FORMAT}): il
 * formato Arrow del driver vuole aperture del modulo {@code java.base} che il
 * class loader isolato dei driver non dà.
 */
public final class SnowflakePlugin implements DatabasePlugin {
    static final MavenArtifact SNOWFLAKE_JDBC = new MavenArtifact("net.snowflake", "snowflake-jdbc", "4.4.2",
            "8dcc192a7d5452f29c49a21d2f4e347ec3591fb138345ce9a00f15cafb67d2f8", 99_370_512L, "Apache License 2.0",
            "https://www.apache.org/licenses/LICENSE-2.0");

    /** Le stringhe {@code $$...$$} dei corpi delle procedure. */
    static final SqlFlavor FLAVOR = new SqlFlavor("snowflake", true, false, false, false, true, false);

    static final String DOMAIN = ".snowflakecomputing.com";
    /** Un identificatore di query di Snowflake: un UUID. */
    private static final Pattern QUERY_ID = Pattern.compile("[0-9a-fA-F-]{1,64}");

    @Override
    public String id() {
        return "snowflake";
    }

    @Override
    public String displayName() {
        return "Snowflake";
    }

    /** In ordine crescente i {@code NULL} vengono in fondo. */
    @Override
    public boolean ascendingNullsLast() {
        return true;
    }

    @Override
    public int defaultPort() {
        return 443;
    }

    @Override
    public boolean fileBased() {
        return false;
    }

    @Override
    public deer.client.sql.IdentifierCase identifierCase() {
        return deer.client.sql.IdentifierCase.UPPER;
    }

    @Override
    public SqlFlavor flavor() {
        return FLAVOR;
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Download(SNOWFLAKE_JDBC, "net.snowflake.client.api.driver.SnowflakeDriver");
    }

    /**
     * {@code jdbc:snowflake://<account>.snowflakecomputing.com:443/?db=...&schema=...}.
     * Un server senza punti è l'identificatore dell'account.
     */
    @Override
    public String jdbcUrl(ConnectionProfile profile) {
        if (!profile.customUrl().isEmpty()) {
            return profile.customUrl();
        }
        int port = profile.port() == 0 ? defaultPort() : profile.port();
        StringBuilder url = new StringBuilder("jdbc:snowflake://").append(host(profile.host())).append(':')
                .append(port).append('/');
        String[] parts = profile.database().split("/", 2);
        String sep = "?";
        if (!parts[0].isBlank()) {
            url.append(sep).append("db=").append(encode(parts[0].strip()));
            sep = "&";
        }
        if (parts.length > 1 && !parts[1].isBlank()) {
            url.append(sep).append("schema=").append(encode(parts[1].strip()));
        }
        return url.toString();
    }

    /** Il server del profilo, con il dominio di Snowflake se è solo l'account. */
    static String host(String host) {
        String h = host == null ? "" : host.strip();
        if (h.isEmpty()) {
            return "localhost";
        }
        return h.contains(".") ? h : h + DOMAIN;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** I risultati in JSON, se il profilo non dice altro. */
    @Override
    public java.util.Set<deer.client.core.SignIn.Kind> signInKinds() {
        return java.util.EnumSet.allOf(deer.client.core.SignIn.Kind.class);
    }

    @Override
    public void applyToken(Properties props, String token) {
        props.remove("password");
        props.setProperty("authenticator", "oauth");
        props.setProperty("token", token);
    }

    @Override
    public Properties connectionProperties(ConnectionProfile profile, char[] password) {
        Properties props = DatabasePlugin.super.connectionProperties(profile, password);
        props.putIfAbsent("JDBC_QUERY_RESULT_FORMAT", "JSON");
        return props;
    }

    /** I database sono i cataloghi JDBC, con gli schemi dentro. */
    @Override
    public boolean usesCatalogs() {
        return true;
    }

    @Override
    public boolean isSystemSchema(String schema) {
        return schema.toUpperCase(Locale.ROOT).equals("INFORMATION_SCHEMA");
    }

    /** {@code "database"."schema"."nome"}, con le parti che il nodo ha. */
    @Override
    public String qualified(MetaNode node) {
        String name = DatabasePlugin.super.qualified(node);
        return node.catalog() == null || node.catalog().isEmpty() ? name
                : quoteIdentifier(node.catalog()) + "." + name;
    }

    /** Nei letterali di Snowflake la barra rovesciata è un escape: si raddoppia. */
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

    /** {@code EXPLAIN USING TEXT}; Snowflake non ha un piano misurato e {@code analyze} si ignora. */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        return List.of("EXPLAIN USING TEXT " + DatabasePlugin.stripTerminator(sql));
    }

    /** Il DDL da {@code GET_DDL} per tabelle, viste e sequenze. */
    @Override
    public String ddl(Connection connection, MetaNode node) throws SQLException {
        Optional<String> sql = ddlQuery(node);
        if (sql.isEmpty()) {
            return DatabasePlugin.super.ddl(connection, node);
        }
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql.get())) {
            if (!rs.next()) {
                return DdlWriter.unavailable(node);
            }
            String text = rs.getString(1);
            return text == null || text.isBlank() ? DdlWriter.unavailable(node) : text.strip() + "\n";
        }
    }

    /** {@code SELECT GET_DDL('<tipo>', '<nome qualificato>')}. */
    Optional<String> ddlQuery(MetaNode node) {
        String what = switch (node.kind()) {
            case TABLE, SYSTEM_TABLE -> "TABLE";
            case VIEW, MATERIALIZED_VIEW -> "VIEW";
            case SEQUENCE -> "SEQUENCE";
            default -> null;
        };
        return what == null ? Optional.empty()
                : Optional.of("SELECT GET_DDL('" + what + "', " + stringLiteral(qualified(node)) + ")");
    }

    /**
     * Le query in corso o in coda da {@code INFORMATION_SCHEMA.QUERY_HISTORY}
     * del database corrente: l'identificatore è quello della query.
     */
    @Override
    public Optional<String> sessionsQuery() {
        return Optional.of("SELECT query_id AS id, user_name, database_name, execution_status AS state, "
                + "query_text AS query, start_time AS started_at, "
                + "CASE WHEN execution_status IN ('QUEUED', 'BLOCKED', 'RESUMING_WAREHOUSE') "
                + "THEN execution_status ELSE '' END AS waiting "
                + "FROM TABLE(INFORMATION_SCHEMA.QUERY_HISTORY(RESULT_LIMIT => 1000)) "
                + "WHERE execution_status IN ('RUNNING', 'QUEUED', 'BLOCKED', 'RESUMING_WAREHOUSE') "
                + "ORDER BY start_time");
    }

    /** {@code SYSTEM$CANCEL_QUERY}: ferma la query. */
    @Override
    public Optional<String> cancelSessionSql(String id) {
        return Optional.of("SELECT SYSTEM$CANCEL_QUERY('" + queryId(id) + "')");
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

    /** {@code SHOW LOCKS}: i lock delle transazioni dell'utente. */
    @Override
    public Optional<String> locksQuery() {
        return Optional.of("SHOW LOCKS");
    }

    /** {@code USE SCHEMA}. */
    @Override
    public Optional<String> setSchemaSql(String schema) {
        return Optional.of("USE SCHEMA " + quoteIdentifier(schema));
    }

    @Override
    public List<String> commonTypes() {
        return List.of("NUMBER(38,0)", "NUMBER(10,2)", "INTEGER", "FLOAT", "BOOLEAN", "VARCHAR", "VARCHAR(255)",
                "CHAR(10)", "DATE", "TIME", "TIMESTAMP_NTZ", "TIMESTAMP_LTZ", "TIMESTAMP_TZ", "VARIANT", "OBJECT",
                "ARRAY", "BINARY", "GEOGRAPHY");
    }

    /** Snowflake è sempre in TLS e verifica il certificato: non ci sono proprietà da impostare. */
    @Override
    public Map<String, String> sslProperties(SslSettings ssl) {
        return Map.of();
    }

    /** {@code loginTimeout}, in secondi. */
    @Override
    public Map<String, String> connectTimeoutProperties(int seconds) {
        return Map.of("loginTimeout", String.valueOf(seconds));
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione scritta da altri

    @Override
    public List<String> urlPrefixes() {
        return List.of("jdbc:snowflake:");
    }

    /** Lo schema degli URL ({@code snowflake://} di SQLAlchemy) e l'id di DBeaver e DataGrip. */
    @Override
    public List<String> knownNames() {
        return List.of("snowflake", "snowflake_jdbc", "snowflake-jdbc");
    }

    /** Un servizio in cloud: niente da cercare sulle porte locali. */
    @Override
    public List<Integer> discoveryPorts() {
        return List.of();
    }

    /**
     * snowflake-jdbc 4.4.2 riceve il risultato a pezzi («chunk»): il primo
     * con la risposta, gli altri scaricati da thread a parte entro un limite
     * di memoria ({@code CLIENT_MEMORY_LIMIT}, 1.536 MB di norma,
     * {@code SnowflakeChunkDownloader}). Il fetch size non cambia niente. Letto
     * nel sorgente, non provato: non c'è un Snowflake per le prove.
     */
    static final deer.client.db.FetchStrategy FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.ALWAYS;
        }

        @Override
        public String toString() {
            return "FetchStrategy Snowflake";
        }
    };

    /**
     * Le righe per viaggio della strategia predefinita: il driver le ignora.
     */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return FETCH;
    }

    /** Le colonne non testuali si cercano come testo con {@code TO_VARCHAR}. */
    @Override
    public Optional<String> searchableText(deer.client.db.ColumnDef column) {
        if (DatabasePlugin.binaryType(column.jdbcType()) || isSpatialType(column.typeName())) {
            return Optional.empty();
        }
        String name = quoteIdentifier(column.name());
        return Optional.of(DatabasePlugin.textType(column.jdbcType()) ? name : "TO_VARCHAR(" + name + ")");
    }
}
