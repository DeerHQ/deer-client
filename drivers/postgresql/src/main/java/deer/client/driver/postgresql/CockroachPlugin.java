package deer.client.driver.postgresql;

import deer.client.db.DbText;
import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.DatabasePlugin;
import deer.client.db.DbProblem;
import deer.client.db.DdlWriter;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.TableInfo;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * CockroachDB, con il driver PostgreSQL incluso (CockroachDB ne parla il
 * protocollo). Rispetto a PostgreSQL: porta 26257 e database
 * {@code defaultdb}; schemi di sistema {@code crdb_internal} e
 * {@code pg_extension}; DDL da {@code SHOW CREATE}; piano con
 * {@code EXPLAIN} ed {@code EXPLAIN ANALYZE}; sessioni da
 * {@code crdb_internal.cluster_sessions}, con identificatori esadecimali e
 * {@code CANCEL QUERIES} / {@code CANCEL SESSION}. Niente {@code pg_dump}:
 * CockroachDB ha i suoi {@code BACKUP} e {@code RESTORE} in SQL.
 */
public final class CockroachPlugin extends PostgresPlugin {
    @Override
    public java.util.Optional<deer.client.db.Routines> routines() {
        return java.util.Optional.empty();
    }

    private static final Set<String> SYSTEM_SCHEMAS = Set.of("information_schema", "pg_catalog", "crdb_internal",
            "pg_extension");
    /** Un identificatore di sessione di CockroachDB: 128 bit in esadecimale. */
    private static final Pattern SESSION_ID = Pattern.compile("[0-9a-fA-F]{1,64}");

    @Override
    public String id() {
        return "cockroachdb";
    }

    @Override
    public String displayName() {
        return "CockroachDB";
    }

    @Override
    public boolean modelsColumnGeneration() {
        return false;
    }

    /** A differenza di PostgreSQL, in ordine crescente i {@code NULL} vengono per primi. */
    @Override
    public boolean ascendingNullsLast() {
        return false;
    }

    @Override
    public int defaultPort() {
        return 26257;
    }

    @Override
    public String sqlDialectName() {
        return "CockroachDB (compatibile con PostgreSQL)";
    }

    /** Le chiavi identity sono scritte nel catalogo come in PostgreSQL. */
    @Override
    public deer.client.db.AssignedColumns assignedColumns(Connection connection, deer.client.db.TableInfo table)
            throws SQLException {
        return PostgresGeneration.assigned(connection, table);
    }

    /** {@code CockroachDB CCL v26.4.2 (x86_64-pc-linux-gnu, built …)}: la versione è la prima parola con la v. */
    private static final Pattern VERSION = Pattern.compile("^CockroachDB\\b.*?\\bv(\\d\\S*)");

    /**
     * Il driver chiede {@code server_version}, che qui è la versione di PostgreSQL con cui il server è
     * compatibile; quella vera la dice {@code version()}.
     */
    @Override
    public String serverVersion(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery("SELECT version()")) {
            Optional<String> name = rs.next() ? serverVersion(rs.getString(1)) : Optional.empty();
            return name.isPresent() ? name.get() : super.serverVersion(connection);
        }
    }

    /** Nome e versione dal testo di {@code version()}; vuoto se non è CockroachDB. */
    static Optional<String> serverVersion(String version) {
        var m = VERSION.matcher(version == null ? "" : version);
        return m.find() ? Optional.of("CockroachDB " + m.group(1)) : Optional.empty();
    }

    /** {@code COPY} qui non è provato: le righe si inseriscono con {@code INSERT}. */
    @Override
    public java.util.Optional<deer.client.db.BulkInsert> bulkInsert(Connection connection, MetaNode table,
            List<deer.client.db.ColumnDef> columns) {
        return java.util.Optional.empty();
    }

    /** Le regole delle viste in {@code pg_depend} qui non sono verificate: resta la vista dello standard. */
    @Override
    public Optional<String> dependenciesQuery() {
        return Optional.of(STANDARD_DEPENDENCIES_QUERY);
    }

    /** {@code jdbc:postgresql://host:26257/defaultdb?ApplicationName=Deer%20Client}. */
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
        String db = URLEncoder.encode(profile.database().isEmpty() ? "defaultdb" : profile.database(),
                StandardCharsets.UTF_8);
        return "jdbc:postgresql://" + host + ":" + port + "/" + db + applicationName(profile);
    }

    @Override
    public boolean isSystemSchema(String schema) {
        String s = schema.toLowerCase(Locale.ROOT);
        return SYSTEM_SCHEMAS.contains(s) || s.startsWith("pg_temp");
    }

    /**
     * L'amministrazione di PostgreSQL non vale per CockroachDB: cataloghi di
     * ruoli, manutenzione e statistiche sono diversi. Non ne ha.
     */
    @Override
    public java.util.List<deer.client.db.catalog.ServerCatalogs> catalogs() {
        return java.util.List.of();
    }

    @Override
    public deer.client.db.admin.AdminDialect admin() {
        return deer.client.db.admin.AdminDialect.NONE;
    }

    /** Solo le sequenze: CockroachDB non ha {@code pg_matviews} completo né trigger nelle versioni diffuse. */
    @Override
    public List<ObjectFolder> extraFolders() {
        return List.of(new ObjectFolder(MetaKind.SEQUENCE, DbText.SEQUENCES.text(),
                "SELECT sequence_name, data_type FROM information_schema.sequences WHERE sequence_schema = ? "
                        + "ORDER BY 1"));
    }

    /** {@code EXPLAIN <sql>}; con {@code analyze}, {@code EXPLAIN ANALYZE}, che esegue l'istruzione. */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        return List.of((analyze ? "EXPLAIN ANALYZE " : "EXPLAIN ") + DatabasePlugin.stripTerminator(sql));
    }

    /** Le colonne nascoste di tutte le tabelle di uno schema, in una query. */
    static final String SCHEMA_HIDDEN_COLUMNS_SQL = "SELECT table_name, column_name FROM information_schema.columns"
            + " WHERE table_schema = ? AND is_hidden = 'YES'";

    /**
     * Il modello dello schema con una chiamata JDBC per le colonne, una per
     * le chiavi primarie, una per le esterne e una query per le colonne
     * nascoste di tutto lo schema. Se una di queste letture in blocco
     * fallisce, o lo schema non è nominato, si legge una tabella alla volta.
     */
    @Override
    public List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            java.util.function.Consumer<List<MetaNode>> onNames) throws SQLException {
        if (schema != null && !schema.isEmpty()) {
            try {
                List<TableInfo> model = deer.client.db.JdbcMetadata.schemaModelWithViews(connection, catalog,
                        schema, true, onNames);
                java.util.Map<String, java.util.Set<String>> hidden = new java.util.HashMap<>();
                try (var ps = connection.prepareStatement(SCHEMA_HIDDEN_COLUMNS_SQL)) {
                    ps.setString(1, schema);
                    try (var rs = ps.executeQuery()) {
                        while (rs.next()) {
                            hidden.computeIfAbsent(rs.getString(1), t -> new java.util.HashSet<>())
                                    .add(rs.getString(2));
                        }
                    }
                }
                List<TableInfo> out = new java.util.ArrayList<>(model.size());
                for (TableInfo t : model) {
                    out.add(withoutHidden(t, hidden.getOrDefault(t.table().name(), java.util.Set.of())));
                }
                return out;
            } catch (SQLException e) {
                // Il catalogo ha rifiutato una lettura in blocco: si ripiega sulla lettura per tabella.
            }
        }
        return schemaModelByTable(connection, catalog, schema);
    }

    /** Il modello dello schema con le chiamate JDBC per tabella, come il predefinito: il ripiego. */
    static List<TableInfo> schemaModelByTable(Connection connection, String catalog, String schema)
            throws SQLException {
        List<TableInfo> out = new java.util.ArrayList<>();
        for (TableInfo t : deer.client.db.JdbcMetadata.schemaModelWithViews(connection, catalog, schema, false,
                names -> { })) {
            out.add(withoutHiddenColumns(connection, t));
        }
        return out;
    }

    /** La struttura di una tabella, senza le colonne nascoste di CockroachDB. */
    @Override
    public TableInfo tableInfo(Connection connection, MetaNode table) throws SQLException {
        return withoutHiddenColumns(connection, super.tableInfo(connection, table));
    }

    /** Le colonne che CockroachDB aggiunge da sé e non mostra, come {@code rowid}. */
    static final String HIDDEN_COLUMNS_SQL = "SELECT column_name FROM information_schema.columns"
            + " WHERE table_name = ? AND (? = '' OR table_schema = ?) AND is_hidden = 'YES'";

    /**
     * A una tabella senza chiave primaria CockroachDB dà la colonna nascosta
     * {@code rowid} e la chiave {@code <tabella>_pkey} su di essa. Non sono
     * dell'utente: la struttura le tace, altrimenti il confronto degli schemi
     * proporrebbe di togliere una chiave che non si può togliere.
     */
    static TableInfo withoutHidden(TableInfo t, java.util.Set<String> hidden) {
        if (hidden.isEmpty()) {
            return t;
        }
        List<deer.client.db.ColumnDef> columns = t.columns().stream().filter(c -> !hidden.contains(c.name()))
                .toList();
        boolean hiddenKey = !t.primaryKey().isEmpty() && hidden.containsAll(t.primaryKey());
        List<String> primaryKey = hiddenKey ? List.of() : t.primaryKey();
        List<deer.client.db.IndexDef> indexes = t.indexes().stream()
                .filter(i -> i.columns().isEmpty() || !hidden.containsAll(i.columns())).toList();
        return new TableInfo(t.table(), columns, primaryKey, t.foreignKeys(), indexes, t.comment(),
                t.binaryTextOrder(), hiddenKey ? "" : t.primaryKeyName());
    }

    private static TableInfo withoutHiddenColumns(Connection connection, TableInfo t) throws SQLException {
        return withoutHidden(t, hiddenColumns(connection, t.table()));
    }

    private static Set<String> hiddenColumns(Connection connection, MetaNode table) throws SQLException {
        String schema = table.schema() == null ? "" : table.schema();
        Set<String> hidden = new java.util.HashSet<>();
        try (var ps = connection.prepareStatement(HIDDEN_COLUMNS_SQL)) {
            ps.setString(1, table.name());
            ps.setString(2, schema);
            ps.setString(3, schema);
            try (var rs = ps.executeQuery()) {
                while (rs.next()) {
                    hidden.add(rs.getString(1));
                }
            }
        }
        return hidden;
    }

    /**
     * CockroachDB conferma la transazione aperta prima di ogni DDL
     * ({@code autocommit_before_ddl}, acceso da sé): un rollback non lo annulla.
     */
    @Override
    public boolean transactionalDdl() {
        return false;
    }

    /**
     * Il DDL; per una vista materializzata, che per cambiare si toglie e si
     * ricrea, anche i permessi e il proprietario. Non da PostgreSQL: lì vengono
     * da cataloghi che qui sono vuoti o diversi.
     */
    @Override
    public String sourceOf(Connection connection, MetaNode node) throws SQLException {
        String ddl = ddl(connection, node);
        return node.kind() != MetaKind.MATERIALIZED_VIEW ? ddl
                : with(ddl, CockroachMaterializedView.permissions(connection, node, qualified(node)));
    }

    @Override
    public boolean replacesSourceByDrop(MetaKind kind) {
        return kind == MetaKind.MATERIALIZED_VIEW;
    }

    @Override
    public Optional<SourceSwap> sourceSwap(MetaNode node, String source, SourceDefinition original) {
        return replacesSourceByDrop(node.kind())
                ? Optional.of(CockroachMaterializedView.swap(node, qualified(node), source, original))
                : Optional.empty();
    }

    /** Il testo e le istruzioni che lo completano, ognuna chiusa dal punto e virgola. */
    private static String with(String text, List<String> statements) {
        return statements.isEmpty() ? text : text + "\n" + String.join(";\n", statements) + ";\n";
    }

    /**
     * Il DDL da {@code SHOW CREATE <tabella | vista | sequenza>} (colonna
     * {@code create_statement}); funzioni e procedure da
     * {@code SHOW CREATE FUNCTION | PROCEDURE} (CockroachDB 23.1 e successivi).
     * Per una vista materializzata senza la colonna nascosta {@code rowid}, con
     * cui non si potrebbe rieseguire, e con gli indici e i commenti.
     */
    @Override
    public String ddl(Connection connection, MetaNode node) throws SQLException {
        String ddl = shown(connection, node);
        return node.kind() != MetaKind.MATERIALIZED_VIEW ? ddl
                : with(CockroachMaterializedView.withoutColumns(ddl, hiddenColumns(connection, node)),
                        CockroachMaterializedView.details(connection, node, qualified(node)));
    }

    private String shown(Connection connection, MetaNode node) throws SQLException {
        Optional<String> sql = showCreate(node);
        if (sql.isEmpty()) {
            return DdlWriter.unavailable(node);
        }
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql.get())) {
            int column = rs.getMetaData().getColumnCount();
            for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                if ("create_statement".equalsIgnoreCase(rs.getMetaData().getColumnLabel(i))) {
                    column = i;
                }
            }
            StringBuilder out = new StringBuilder();
            while (rs.next()) {
                String text = rs.getString(column);
                if (text != null && !text.isBlank()) {
                    String t = text.strip();
                    out.append(t.endsWith(";") ? t : t + ";").append('\n');
                }
            }
            return out.isEmpty() ? DdlWriter.unavailable(node) : out.toString();
        }
    }

    /** L'istruzione {@code SHOW CREATE} del nodo, se il tipo ne ha una. */
    Optional<String> showCreate(MetaNode node) {
        String what = switch (node.kind()) {
            case TABLE, SYSTEM_TABLE -> "TABLE";
            case VIEW, MATERIALIZED_VIEW -> "VIEW";
            case SEQUENCE -> "SEQUENCE";
            case FUNCTION -> "FUNCTION";
            case PROCEDURE -> "PROCEDURE";
            default -> null;
        };
        return what == null ? Optional.empty() : Optional.of("SHOW CREATE " + what + " " + qualified(node));
    }

    /**
     * Le sessioni del cluster da {@code crdb_internal.cluster_sessions}:
     * l'identificatore è esadecimale, l'istruzione è quella attiva.
     */
    @Override
    public Optional<String> sessionsQuery() {
        return Optional.of("SELECT session_id AS id, user_name, '' AS database_name, status AS state, "
                + "active_queries AS query, session_start AS started_at, '' AS waiting "
                + "FROM crdb_internal.cluster_sessions ORDER BY session_start");
    }

    /** {@code CANCEL QUERIES} delle istruzioni in corso della sessione: la sessione resta aperta. */
    // CockroachDB non ha pg_blocking_pids: le query di PostgreSQL non valgono.
    @Override
    public Optional<String> sessionIdQuery() {
        return Optional.empty();
    }

    @Override
    public Optional<String> waitsQuery() {
        return Optional.empty();
    }

    @Override
    public Optional<String> progressQuery(String id) {
        return Optional.empty();
    }

    @Override
    public Optional<String> cancelSessionSql(String id) {
        return Optional.of("CANCEL QUERIES IF EXISTS SELECT query_id FROM [SHOW CLUSTER QUERIES] WHERE session_id = '"
                + sessionId(id) + "'");
    }

    /** {@code CANCEL SESSION}: chiude la sessione. */
    @Override
    public Optional<String> terminateSessionSql(String id) {
        return Optional.of("CANCEL SESSION IF EXISTS '" + sessionId(id) + "'");
    }

    /**
     * Controlla che l'identificatore sia esadecimale, perché finisce dentro
     * un'istruzione SQL.
     *
     * @throws IllegalArgumentException se non lo è
     */
    static String sessionId(String id) {
        String s = id == null ? "" : id.strip();
        if (!SESSION_ID.matcher(s).matches()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.BAD_SESSION_ID, id));
        }
        return s.toLowerCase(Locale.ROOT);
    }

    /** I lock delle transazioni da {@code crdb_internal.cluster_locks} (CockroachDB 22.2 e successivi). */
    @Override
    public Optional<String> locksQuery() {
        return Optional.of("SELECT database_name AS database, schema_name || '.' || table_name AS oggetto, "
                + "index_name AS indice, txn_id::STRING AS transazione, lock_strength AS modalita, "
                + "granted AS concesso, contended AS conteso, duration AS durata FROM crdb_internal.cluster_locks "
                + "ORDER BY granted, duration DESC");
    }

    @Override
    public deer.client.db.monitor.ServerMonitor monitor() {
        return deer.client.db.monitor.ServerMonitor.NONE;
    }

    /** {@code pg_stat_database} in CockroachDB è vuota: niente statistiche. */
    @Override
    public Optional<String> statsQuery() {
        return Optional.empty();
    }

    /** CockroachDB non tiene in {@code pg_class} stime affidabili: niente statistiche dal catalogo. */
    @Override
    public Optional<String> tableStatsQuery() {
        return Optional.empty();
    }

    /** CockroachDB non ha la cache dei blocchi di PostgreSQL. */
    @Override
    public Optional<String> cacheHitQuery() {
        return Optional.empty();
    }

    /** CockroachDB non ha {@code pg_database_size}. */
    @Override
    public Optional<String> databaseSizeQuery() {
        return Optional.empty();
    }

    /** {@code pg_total_relation_size} non esiste in CockroachDB. */
    @Override
    public Optional<String> tableSizeQuery() {
        return Optional.empty();
    }

    /** {@code pg_dump} non funziona con CockroachDB. */
    @Override
    public Optional<deer.client.db.NativeTool> backupTool() {
        return Optional.empty();
    }

    /** Si ripristina con {@code RESTORE} di CockroachDB, non con {@code psql}. */
    @Override
    public Optional<deer.client.db.NativeTool> restoreTool() {
        return Optional.empty();
    }

    @Override
    public List<String> commonTypes() {
        return List.of("INT8", "INT4", "INT2", "DECIMAL(10,2)", "FLOAT8", "FLOAT4", "BOOL", "STRING", "VARCHAR(255)",
                "CHAR(10)", "DATE", "TIME", "TIMESTAMP", "TIMESTAMPTZ", "INTERVAL", "JSONB", "UUID", "BYTES", "INET",
                "STRING[]");
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione

    /**
     * Lo stesso inizio di PostgreSQL: un URL {@code jdbc:postgresql:} può
     * essere dell'uno o dell'altro, e chi importa chiede all'utente.
     */
    @Override
    public List<String> urlPrefixes() {
        return List.of("jdbc:postgresql:");
    }

    /**
     * Lo schema {@code cockroachdb://} (golang-migrate), l'abbreviazione
     * {@code crdb}, l'id di DBeaver ({@code cockroachdb}) e di DataGrip
     * ({@code cockroach}).
     */
    @Override
    public List<String> knownNames() {
        return List.of("cockroachdb", "cockroach", "crdb");
    }

    @Override
    public List<String> dockerImages() {
        return List.of("cockroachdb/cockroach", "cockroachdb/cockroach-unstable");
    }

    /** {@code servers.json} di pgAdmin e {@code .pgpass} li offre già il plugin PostgreSQL. */
    @Override
    public List<ConnectionFileFormat> connectionFileFormats() {
        return List.of();
    }

    /**
     * CockroachDB (26.4.2 provato) non tiene aperto un portale letto a metà
     * mentre la stessa connessione fa altro: con {@code fetchSize} maggiore di
     * 0 e l'auto-commit spento pgJDBC apre un portale, e la prima istruzione
     * successiva (anche la query al catalogo di
     * {@link java.sql.ResultSetMetaData#getTableName}, che la sessione fa dopo
     * la prima pagina e l'esportazione fa prima della prima riga) fallisce con
     * «multiple active portals is in preview» e annulla la transazione.
     * L'opzione di sessione {@code multiple_active_portals_enabled} è in
     * anteprima e non si accende per l'utente. Quindi righe per viaggio 0,
     * «decida il driver»: pgJDBC legge tutto il risultato con un viaggio, in
     * ogni stato della connessione, anche per esportare.
     */
    static final deer.client.db.FetchStrategy COCKROACH_FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public int initialFetchSize(int pageSize) {
            return 0;
        }

        @Override
        public int nextFetchSize(int pageSize, int previous, int max) {
            return 0;
        }

        @Override
        public int streamFetchSize(int preferred) {
            return 0;
        }

        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.NEVER;
        }

        @Override
        public String toString() {
            return "FetchStrategy CockroachDB";
        }
    };

    /** Senza portali non c'è niente da leggere a blocchi: l'auto-commit non si tocca. */
    @Override
    public boolean readsInOwnTransaction(java.sql.Connection connection) {
        return false;
    }

    /** Senza portali: vedi {@link #COCKROACH_FETCH}. */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return COCKROACH_FETCH;
    }

    /** Il DDL qui è online e ha altre regole: nessuna è provata. */
    @Override
    public java.util.List<deer.client.db.lock.LockRule> lockRules() {
        return java.util.List.of();
    }

    @Override
    public java.util.Optional<String> lockTimeoutStatement(int seconds) {
        return java.util.Optional.empty();
    }

    @Override
    public deer.client.db.lock.TableState tableState(java.sql.Connection connection, String object, boolean index) {
        return deer.client.db.lock.TableState.UNKNOWN;
    }

    @Override
    public String catalogStamp(java.sql.Connection connection, String catalog, String schema) {
        return "";
    }

    /** CockroachDB non ha pldebugger. */
    @Override
    public java.util.Optional<deer.client.db.debug.RoutineDebugger> debugger() {
        return java.util.Optional.empty();
    }

    @Override
    public java.util.Optional<deer.client.db.DatabaseCopy> databaseCopy() {
        // Ruoli e impronte non si leggono come in PostgreSQL.
        return java.util.Optional.empty();
    }
}
