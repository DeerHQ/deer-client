package deer.client.driver.postgresql;

import deer.client.db.ControlCharacters;
import deer.client.db.DbText;
import deer.client.db.SqlFunctionText;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.DdlWriter;
import deer.client.db.DependencyDef;
import deer.client.db.DriverSource;
import deer.client.db.GrantDef;
import deer.client.db.IndexDef;
import deer.client.db.IndexRows;
import deer.client.db.JdbcMetadata;
import deer.client.db.JdbcObjects;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import deer.client.db.ViewColumnUsage;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.TokenType;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PostgreSQL, e i motori che ne parlano il protocollo. Non è {@code final}: {@link CockroachPlugin} ne eredita il
 * driver e il dialetto e cambia ciò che in CockroachDB è diverso.
 */
public class PostgresPlugin implements DatabasePlugin {
    @Override
    public java.util.Optional<deer.client.db.Routines> routines() {
        return java.util.Optional.of(new PostgresRoutines(this));
    }

    private static final Pattern NUMERIC_TYPE = Pattern.compile(
            "(?i)(?:numeric|decimal|dec)(?:\\s*\\(\\s*(\\d{1,4})\\s*(?:,\\s*([+-]?\\d{1,4})\\s*)?\\))?");
    private static final Pattern BIT_TYPE = Pattern.compile("(?i)(?:bit(?:\\s+varying)?|varbit)(?:\\s*\\(\\d+\\))?");
    private static final Pattern DUMP_VERSION_DETAIL = Pattern.compile(
            "^pg_dump(?:\\.exe)?: (?:detail: )?server version: "
                    + "(?<server>(?<serverMajor>\\d{1,3})(?:\\.\\d+)*)(?:\\s[^;]*)?; "
                    + "pg_dump version: (?<tool>(?<toolMajor>\\d{1,3})(?:\\.\\d+)*)(?:\\s.*)?$");

    @Override
    public boolean startupDmlInTransaction() {
        return true;
    }

    @Override
    public java.util.Optional<deer.client.db.admin.SizeSource> sizeEstimates() {
        return java.util.Optional.of(new PostgresSizes());
    }

    @Override
    public String id() {
        return "postgresql";
    }

    @Override
    public String displayName() {
        return "PostgreSQL";
    }

    /** In ordine crescente i {@code NULL} vengono in fondo. */
    @Override
    public boolean ascendingNullsLast() {
        return true;
    }

    @Override
    public int defaultPort() {
        return 5432;
    }

    @Override
    public boolean fileBased() {
        return false;
    }

    @Override
    public deer.client.sql.IdentifierCase identifierCase() {
        return deer.client.sql.IdentifierCase.LOWER;
    }

    /**
     * Lo schema della tabella nominata senza schema è il primo del percorso effettivo che ne ha una con
     * quel nome: {@code current_schema} dice solo il primo schema, e il catalogo caricato non sa che cosa
     * c'è nel {@code search_path}.
     */
    @Override
    public java.util.Optional<deer.client.db.TableOrigin> locateTable(java.sql.Connection connection,
            deer.client.sql.SingleTableSelect source, java.util.function.Consumer<java.sql.Statement> running)
            throws java.sql.SQLException {
        if (source.schema() != null) {
            return DatabasePlugin.super.locateTable(connection, source, running);
        }
        String table = identifierCase().stored(source.table(), source.tableQuoted()).orElseThrow();
        try (java.sql.PreparedStatement ps = connection.prepareStatement(
                "SELECT pg_catalog.current_schemas(true), n.nspname FROM pg_catalog.pg_class c "
                        + "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace WHERE c.relname = ?")) {
            ps.setString(1, table);
            running.accept(ps);
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                Object[] path = null;
                java.util.Set<String> found = new java.util.HashSet<>();
                while (rs.next()) {
                    path = (Object[]) rs.getArray(1).getArray();
                    found.add(rs.getString(2));
                }
                if (path == null) {
                    return java.util.Optional.empty();
                }
                return java.util.Arrays.stream(path).map(String::valueOf).filter(found::contains).findFirst()
                        // Una tabella temporanea la vede solo questa sessione: non si salva da un'altra.
                        .filter(schema -> !schema.startsWith("pg_temp"))
                        .map(schema -> new deer.client.db.TableOrigin(null, schema, true, table, true));
            }
        }
    }

    @Override
    public java.util.Optional<String> restoreSchemaSql(java.sql.Connection connection)
            throws java.sql.SQLException {
        // Il percorso intero, non solo il primo schema: chi ha scritto «SET search_path TO a, b» li riha.
        try (java.sql.Statement st = connection.createStatement();
                java.sql.ResultSet rs = st.executeQuery("SELECT pg_catalog.current_setting('search_path')")) {
            return rs.next() ? java.util.Optional.of("SELECT pg_catalog.set_config('search_path', "
                    + stringLiteral(rs.getString(1)) + ", false)") : java.util.Optional.empty();
        }
    }

    @Override
    public boolean describesWithoutRunning() {
        return true;
    }

    @Override
    public SqlFlavor flavor() {
        return SqlFlavor.POSTGRESQL;
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Bundled("org.postgresql.Driver");
    }

    /** pgJDBC usa {@code ??} per un punto interrogativo SQL fuori da stringhe, identificatori e commenti. */
    @Override
    public String escapeJdbcOperators(String sql) {
        if (sql.indexOf('?') < 0) {
            return sql;
        }
        var tokens = new SqlLexer(flavor()).cursor(sql, 0);
        StringBuilder escaped = new StringBuilder(sql.length());
        int copied = 0;
        while (tokens.next()) {
            int start = tokens.start();
            if (start >= copied && tokens.type() == TokenType.PARAMETER && sql.charAt(start) == '?') {
                int end = tokens.end();
                escaped.append(sql, copied, end).append('?');
                // Un filtro già scritto per pgJDBC può contenere la coppia di escape.
                copied = end < sql.length() && sql.charAt(end) == '?' ? end + 1 : end;
            }
        }
        return escaped.append(sql, copied, sql.length()).toString();
    }

    @Override
    public java.util.Set<deer.client.core.SignIn.Kind> signInKinds() {
        return java.util.EnumSet.allOf(deer.client.core.SignIn.Kind.class);
    }

    @Override
    public java.util.Properties connectionProperties(deer.client.core.ConnectionProfile profile, char[] password) {
        java.util.Properties props = DatabasePlugin.super.connectionProperties(profile, password);
        if (profile.readOnly()) {
            // Con il valore predefinito («transaction») pgjdbc ignora setReadOnly in auto-commit:
            // «always» porta la sola lettura al server anche lì.
            props.setProperty("readOnlyMode", "always");
        }
        return props;
    }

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
        String db = URLEncoder.encode(profile.database().isEmpty() ? "postgres" : profile.database(),
                StandardCharsets.UTF_8);
        return "jdbc:postgresql://" + host + ":" + port + "/" + db + applicationName(profile);
    }

    /**
     * Il nome predefinito della sessione, solo se il profilo non ne dà uno: in pgJDBC il parametro dell'URL
     * prevale sulle proprietà, e il nome scelto dall'utente andrebbe perso.
     */
    static String applicationName(ConnectionProfile profile) {
        return profile.properties().containsKey("ApplicationName") ? "" : "?ApplicationName=Deer%20Client";
    }

    /**
     * Il tipo di ogni colonna dall'OID che il server ha già mandato: pgJDBC,
     * per il nome completo ({@code serial}) e per la tabella d'origine, fa
     * una query al catalogo alla prima esecuzione su una tabella.
     */
    @Override
    public Optional<List<String>> quickTypeNames(ResultSet rs) throws SQLException {
        return Optional.of(PostgresResultTypes.names(rs));
    }

    @Override
    public boolean isImplicitName(String name) {
        String s = name.toLowerCase(Locale.ROOT);
        return s.startsWith("pg_") || s.equals("information_schema") || s.equals("excluded")
                || java.util.Set.of("ctid", "xmin", "xmax", "cmin", "cmax", "tableoid", "oid").contains(s);
    }

    @Override
    public boolean isSystemSchema(String schema) {
        // I metadati restituiscono il nome effettivo, anche per gli schemi creati tra virgolette.
        return schema.equals("information_schema") || schema.equals("pg_catalog") || schema.startsWith("pg_toast")
                || schema.startsWith("pg_temp");
    }

    @Override
    public List<ObjectFolder> extraFolders() {
        return List.of(
                new ObjectFolder(MetaKind.MATERIALIZED_VIEW, DbText.MATERIALIZED_VIEWS.text(),
                        "SELECT matviewname, '' FROM pg_matviews WHERE schemaname = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.SEQUENCE, DbText.SEQUENCES.text(), """
                        SELECT c.relname, pg_catalog.format_type(s.seqtypid, NULL)
                        FROM pg_catalog.pg_sequence s
                        JOIN pg_catalog.pg_class c ON c.oid = s.seqrelid
                        JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
                        WHERE n.nspname = ?
                          AND NOT pg_catalog.pg_is_other_temp_schema(n.oid)
                          AND CASE WHEN c.relkind = 'S' THEN
                                pg_catalog.pg_has_role(c.relowner, 'USAGE')
                                OR pg_catalog.has_sequence_privilege(c.oid, 'SELECT, UPDATE, USAGE')
                              ELSE FALSE END
                        ORDER BY 1
                        """),
                new ObjectFolder(MetaKind.TRIGGER, DbText.TRIGGERS.text(),
                        "SELECT DISTINCT trigger_name, event_object_table FROM information_schema.triggers "
                                + "WHERE trigger_schema = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.TYPE, DbText.TYPES.text(), PostgresTypes.FOLDER_SQL));
    }

    /** pgJDBC usa nome e OID per {@code SPECIFIC_NAME}, distinto per ogni sovraccarico. */
    @Override
    public Map<String, String> functionSignatures(Connection connection, String schema) throws SQLException {
        if (!id().equals("postgresql")) {
            return Map.of();
        }
        Map<String, String> signatures = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT p.proname || '_' || p.oid, pg_catalog.pg_get_function_identity_arguments(p.oid)
                FROM pg_catalog.pg_proc p JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
                WHERE n.nspname = COALESCE(?, n.nspname)
                """)) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    signatures.put(rs.getString(1), "(" + rs.getString(2) + ")");
                }
            }
        } catch (SQLException e) {
            if (UNDEFINED_FUNCTION.equals(e.getSQLState()) || "42P01".equals(e.getSQLState())) {
                return Map.of();
            }
            throw e;
        }
        return signatures;
    }

    @Override
    public List<IndexDef> indexes(Connection connection, MetaNode table) throws SQLException {
        return IndexRows.read(connection, table, () -> PostgresIndexes.read(this, connection, table));
    }

    /** Da PostgreSQL 17 il catalogo riconosce MAINTAIN, che pgjdbc legge come UNKNOWN. */
    @Override
    public List<GrantDef> grants(Connection connection, MetaNode table) throws SQLException {
        if (!id().equals("postgresql") || connection.getMetaData().getDatabaseMajorVersion() < 17) {
            return DatabasePlugin.super.grants(connection, table);
        }
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT CASE WHEN a.grantee = 0 THEN 'PUBLIC' ELSE pg_catalog.pg_get_userbyid(a.grantee) END,
                       a.privilege_type, pg_catalog.pg_get_userbyid(a.grantor),
                       a.is_grantable OR a.grantee = c.relowner
                FROM pg_catalog.pg_class c
                JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
                CROSS JOIN LATERAL pg_catalog.aclexplode(
                    COALESCE(c.relacl, pg_catalog.acldefault('r', c.relowner))) a
                WHERE pg_catalog.current_database() = COALESCE(?, pg_catalog.current_database())
                  AND n.nspname = COALESCE(?, n.nspname) AND c.relname = ?
                  AND c.relkind IN ('r', 'p', 'v', 'm', 'f')
                ORDER BY n.nspname, a.privilege_type, 1, 3
                """)) {
            ps.setString(1, table.catalog());
            ps.setString(2, table.schema());
            ps.setString(3, table.name());
            List<GrantDef> grants = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    grants.add(new GrantDef(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4)));
                }
            }
            return List.copyOf(grants);
        }
    }

    /**
     * Un trigger si toglie dalla sua tabella: {@code DROP TRIGGER nome ON
     * tabella}. La tabella è {@link MetaNode#table()} o, per i nodi della
     * cartella «Trigger», il dettaglio. Un trigger di evento non ha né schema
     * né tabella.
     */
    @Override
    public String dropSql(MetaNode node, boolean cascade) {
        if (node.kind() != MetaKind.TRIGGER) {
            return DatabasePlugin.super.dropSql(node, cascade);
        }
        String end = cascade && supportsDropCascade() ? " CASCADE;" : ";";
        if (node.schema() == null && node.catalog() == null && node.table() == null) {
            return "DROP EVENT TRIGGER " + quoteIdentifier(node.name()) + end;
        }
        String table = node.triggerTable();
        if (table == null) {
            return DdlWriter.unavailable(node);
        }
        MetaNode on = new MetaNode(MetaKind.TABLE, table, node.catalog(), node.schema(), null, null, "", false);
        return "DROP TRIGGER " + quoteIdentifier(node.name()) + " ON " + qualified(on) + end;
    }

    /** Le tabelle collegate da chiavi esterne vanno elencate nella stessa istruzione. */
    @Override
    public String truncateTablesSql(List<MetaNode> tables) {
        if (tables.size() < 2 || !id().equals("postgresql")) {
            return DatabasePlugin.super.truncateTablesSql(tables);
        }
        return "TRUNCATE TABLE " + String.join(", ", tables.stream().map(this::qualified).toList()) + ";";
    }

    @Override
    public Optional<deer.client.db.debug.RoutineDebugger> debugger() {
        return Optional.of(new PostgresDebugger());
    }

    /** Ruoli, privilegi, manutenzione, partizioni, estensioni, replica logica e statistiche. */
    @Override
    public java.util.List<deer.client.db.catalog.ServerCatalogs> catalogs() {
        return java.util.List.of(new PostgresExternalData());
    }

    @Override
    public deer.client.db.admin.AdminDialect admin() {
        return new PostgresAdmin(this);
    }

    /**
     * {@code EXPLAIN (FORMAT TEXT) <sql>}; con {@code analyze} anche
     * {@code ANALYZE, BUFFERS}, che eseguono davvero l'istruzione.
     */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        String s = sql.strip();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).strip();
        }
        return List.of("EXPLAIN (" + (analyze ? "ANALYZE, BUFFERS, " : "") + "FORMAT TEXT) " + s);
    }

    /** NOTICE e avvisi di {@code RAISE} arrivano come catena di avvisi dello statement. */
    @Override
    public List<deer.client.db.ServerMessage> serverOutput(Connection connection, java.sql.Statement statement)
            throws SQLException {
        return deer.client.db.ServerMessage.fromWarnings(statement.getWarnings());
    }

    /** Le righe del nodo sotto {@code ModifyTable} in {@code EXPLAIN (FORMAT JSON)}. */
    @Override
    public java.util.OptionalLong estimateAffectedRows(Connection connection, String sql) throws SQLException {
        return PostgresExecution.affectedRows(connection, sql);
    }

    /** {@code pg_class.reltuples}, aggiornato da {@code ANALYZE} e dall'autovacuum. */
    @Override
    public java.util.OptionalLong estimateTableRows(Connection connection, MetaNode table) throws SQLException {
        return PostgresExecution.tableRows(connection, table, qualified(table));
    }

    @Override
    public java.util.List<deer.client.db.lock.LockRule> lockRules() {
        return PostgresLocks.RULES;
    }

    @Override
    public deer.client.db.lock.TableState tableState(Connection connection, String object, boolean index)
            throws SQLException {
        return PostgresLocks.state(connection, object, index);
    }

    @Override
    public java.util.Optional<String> lockTimeoutStatement(int seconds) {
        return java.util.Optional.of("SET lock_timeout = '" + seconds + "s'");
    }

    /** In PostgreSQL anche {@code CREATE} e {@code DROP} si annullano con il rollback. */
    @Override
    public boolean transactionalDdl() {
        return true;
    }

    /** I nomi escono dopo {@code getTables}, la prima delle letture; le chiavi in un viaggio solo ({@link PostgresKeys}). */
    @Override
    public List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            java.util.function.Consumer<List<MetaNode>> onNames) throws SQLException {
        return JdbcMetadata.schemaModelWithViews(connection, catalog, schema, PostgresKeys::read, onNames);
    }

    @Override
    public String shownType(ColumnDef column) {
        return DatabasePlugin.super.shownType(signedScale(column));
    }

    /** Una scala negativa, {@code numeric(5,-2)}, pgjdbc la legge su 11 bit senza segno: 2046. */
    private static ColumnDef signedScale(ColumnDef column) {
        return column.scale() <= 1000 ? column : new ColumnDef(column.name(),
                column.typeName(), column.jdbcType(), column.size(), column.scale() - 2048, column.nullable(),
                column.defaultValue(), column.autoIncrement(), column.comment(), column.ordinal());
    }

    /** Fissa la scala negativa nel tipo SQL prima che passi per il progettista o per il DDL generico. */
    static ColumnDef numericTypeForDdl(ColumnDef column) {
        if (!column.typeName().equalsIgnoreCase("numeric") || column.size() <= 0 || column.size() > 1000) {
            return column;
        }
        int scale = signedScale(column).scale();
        if (scale >= 0) {
            return column;
        }
        String type = "numeric(" + column.size() + "," + scale + ")";
        return new ColumnDef(column.name(), type, column.jdbcType(), column.size(), scale, column.nullable(),
                column.defaultValue(), column.autoIncrement(), column.comment(), column.ordinal(), column.generated(),
                column.generation());
    }

    @Override
    public boolean exactTemporalText() {
        return true;
    }

    /** Colonne calcolate, sequenze proprie e identity, dette senza il nome della sequenza ({@link PostgresGeneration}). */
    @Override
    public List<TableInfo> comparableTables(Connection connection, List<TableInfo> tables) throws SQLException {
        return PostgresGeneration.read(connection, tables);
    }

    @Override
    public boolean modelsColumnGeneration() {
        return true;
    }

    @Override
    public String columnDefinition(ColumnDef requested) {
        ColumnDef column = PostgresGeneration.withAutoIncrement(requested);
        return column.generation().isEmpty() && !writesComputed(column)
                ? DatabasePlugin.super.columnDefinition(column) : PostgresGeneration.definition(this, column);
    }

    /** Un intero senza predefinito diventa {@code GENERATED BY DEFAULT AS IDENTITY}; togliere la generazione si può sempre. */
    @Override
    public boolean writesAutoIncrement(ColumnDef current, ColumnDef wanted, boolean onlyKey) {
        return !wanted.autoIncrement() || PostgresGeneration.becomesIdentity(wanted)
                || DatabasePlugin.super.writesAutoIncrement(current, wanted, onlyKey);
    }

    @Override
    public boolean writesComputed(ColumnDef column) {
        return PostgresGeneration.computed(column);
    }

    @Override
    public boolean recreatesColumn(ColumnDef current, ColumnDef wanted, java.util.Collection<String> retyped) {
        return PostgresGeneration.recreates(current, wanted, retyped);
    }

    /** Senza {@code OVERRIDING SYSTEM VALUE} una {@code GENERATED ALWAYS AS IDENTITY} rifiuta un numero scelto. */
    @Override
    public String explicitValuesClause(List<ColumnDef> written) {
        return written.stream().anyMatch(PostgresGeneration::alwaysIdentity)
                ? deer.client.db.IdentityInsert.OVERRIDING.clause() : "";
    }

    @Override
    public deer.client.db.AssignedColumns assignedColumns(Connection connection, TableInfo table)
            throws SQLException {
        return table.columns().stream().anyMatch(ColumnDef::autoIncrement) && PostgresGeneration.supported(connection)
                ? PostgresGeneration.assigned(connection, table) : deer.client.db.AssignedColumns.NONE;
    }

    @Override
    public String createTableSql(TableInfo table) {
        return PostgresGeneration.createTable(this, table);
    }

    @Override
    public String addColumnSql(MetaNode table, ColumnDef column) {
        return PostgresGeneration.addColumn(this, table, column);
    }

    @Override
    public String alterColumnSql(MetaNode table, ColumnDef before, ColumnDef after) {
        ColumnDef current = numericTypeForDdl(before);
        ColumnDef wanted = numericTypeForDdl(after);
        if (!after.autoIncrement() || PostgresGeneration.becomesIdentity(after)) {
            wanted = PostgresGeneration.withoutSequence(current, PostgresGeneration.withAutoIncrement(wanted));
            current = PostgresGeneration.withAutoIncrement(current);
        }
        String sql = current.generation().isEmpty() && wanted.generation().isEmpty() && !writesComputed(current)
                && !writesComputed(wanted)
                ? DatabasePlugin.super.alterColumnSql(table, current, wanted)
                : PostgresGeneration.alterColumn(this, table, current, wanted);
        return !sql.isBlank() && reducesNumericScale(current, wanted)
                ? SqlComment.of(PgProblem.NUMERIC_SCALE_REDUCTION, wanted.name()) + "\n" + sql : sql;
    }

    private static boolean reducesNumericScale(ColumnDef current, ColumnDef wanted) {
        Matcher from = NUMERIC_TYPE.matcher(DdlWriter.typeOf(current).strip());
        Matcher to = NUMERIC_TYPE.matcher(DdlWriter.typeOf(wanted).strip());
        return from.matches() && to.matches() && to.group(1) != null
                && (from.group(1) == null || declaredScale(from) > declaredScale(to));
    }

    private static int declaredScale(Matcher numeric) {
        return numeric.group(2) == null ? 0 : Integer.parseInt(numeric.group(2));
    }

    /** L'{@code alterColumnSql} predefinito, senza guardare come si genera il valore. */
    String plainAlterColumn(MetaNode table, ColumnDef current, ColumnDef wanted) {
        return DatabasePlugin.super.alterColumnSql(table, current, wanted);
    }

    /** Le righe con {@code COPY … FROM STDIN}, dove è uguale all'{@code INSERT} ({@link PostgresCopy}). */
    @Override
    public Optional<deer.client.db.BulkInsert> bulkInsert(Connection connection, MetaNode table,
            List<ColumnDef> columns) throws SQLException {
        return PostgresCopy.open(connection, qualified(table),
                columns.stream().map(ColumnDef::name).toList(), this::quoteIdentifier);
    }

    /**
     * Il DDL dal catalogo di PostgreSQL: {@code pg_get_viewdef} per le viste,
     * {@code pg_get_functiondef} per funzioni e procedure (tutti gli overload,
     * ognuno chiuso dal punto e virgola),
     * {@code pg_get_triggerdef}, {@code pg_get_indexdef}, {@code pg_sequences} e,
     * per una tabella, colonne con {@code format_type}, predefiniti, identity e
     * colonne generate, le sequenze possedute dalle colonne ({@code serial}
     * o {@code CREATE SEQUENCE} e {@code OWNED BY}), vincoli con
     * {@code pg_get_constraintdef}, indici, trigger e commenti.
     */
    @Override
    public String ddl(Connection connection, MetaNode node) throws SQLException {
        String schema = node.schema() == null ? "public" : node.schema();
        String ddl = switch (node.kind()) {
            case TABLE, SYSTEM_TABLE -> tableDdl(connection, node, schema);
            case VIEW, MATERIALIZED_VIEW -> viewDdl(connection, node, schema);
            case FUNCTION, PROCEDURE -> joined(connection,
                    "SELECT rtrim(pg_get_functiondef(p.oid), E'\\n') || ';' FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace "
                            + "WHERE n.nspname = ? AND p.proname = ? AND p.prokind <> 'a' ORDER BY p.oid",
                    "\n\n", schema, node.name());
            case TRIGGER -> joined(connection,
                    "SELECT pg_get_triggerdef(t.oid, true) || ';'" + triggerState("'O'") + " FROM pg_trigger t "
                            + "JOIN pg_class c ON c.oid = t.tgrelid JOIN pg_namespace n ON n.oid = c.relnamespace "
                            + "WHERE n.nspname = ? AND t.tgname = ? AND NOT t.tgisinternal "
                            + "AND c.relname = coalesce(?, c.relname) ORDER BY c.relname",
                    "\n", schema, node.name(), node.triggerTable());
            case INDEX -> joined(connection,
                    "SELECT pg_get_indexdef(i.oid) || ';' FROM pg_class i JOIN pg_namespace n ON n.oid = i.relnamespace "
                            + "WHERE n.nspname = ? AND i.relname = ? AND i.relkind IN ('i', 'I')",
                    "\n", schema, node.name());
            case SEQUENCE -> sequenceDdl(connection, node, schema);
            default -> "";
        };
        return ddl.isBlank() ? DdlWriter.unavailable(node) : ddl.strip() + "\n";
    }

    /**
     * L'istruzione che rimette lo stato di un trigger, da accodare a {@code pg_get_triggerdef}, che non lo dice: senza,
     * un trigger disattivato si ricrea attivo. Vuota se lo stato è {@code born}, quello con cui nasce. Le
     * tabelle si chiamano {@code t} (pg_trigger), {@code c} (pg_class) e {@code n} (pg_namespace).
     */
    private static String triggerState(String born) {
        return " || CASE WHEN t.tgenabled = " + born + " THEN '' ELSE E'\\nALTER TABLE ' || quote_ident(n.nspname) || '.' "
                + "|| quote_ident(c.relname) || CASE t.tgenabled WHEN 'D' THEN ' DISABLE' "
                + "WHEN 'R' THEN ' ENABLE REPLICA' WHEN 'A' THEN ' ENABLE ALWAYS' ELSE ' ENABLE' END "
                + "|| ' TRIGGER ' || quote_ident(t.tgname) || ';' END";
    }

    /**
     * Il DDL; per una vista materializzata, che per cambiare si toglie e si
     * ricrea, anche ciò che il {@code DROP} porta via: proprietario, permessi
     * e il resto di {@link PostgresMaterializedView}.
     */
    @Override
    public String sourceOf(Connection connection, MetaNode node) throws SQLException {
        String ddl = ddl(connection, node);
        if (node.kind() != MetaKind.MATERIALIZED_VIEW) {
            return ddl;
        }
        List<String> kept = PostgresMaterializedView.keptOnReplace(connection,
                node.schema() == null ? "public" : node.schema(), node.name());
        return kept.isEmpty() ? ddl : ddl + "\n" + String.join("\n", kept) + "\n";
    }

    private String viewDdl(Connection c, MetaNode node, String schema) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT c.oid, c.relkind, pg_get_viewdef(c.oid, true), "
                + "obj_description(c.oid, 'pg_class'), "
                + "(SELECT string_agg(o.option_name || '=' || quote_literal(o.option_value), ', ') "
                + "FROM pg_options_to_table(c.reloptions) o), "
                + "(SELECT quote_ident(s.spcname) FROM pg_tablespace s WHERE s.oid = c.reltablespace), "
                + "c.relispopulated FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "WHERE n.nspname = ? AND c.relname = ? AND c.relkind IN ('v', 'm')")) {
            ps.setString(1, schema);
            ps.setString(2, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return "";
                }
                long oid = rs.getLong(1);
                boolean materialized = "m".equals(rs.getString(2));
                String def = stripTerminator(rs.getString(3));
                String comment = rs.getString(4);
                StringBuilder sb = new StringBuilder(materialized ? "CREATE MATERIALIZED VIEW " : "CREATE OR REPLACE VIEW ")
                        .append(qualified(node));
                // Senza, un CREATE OR REPLACE VIEW toglierebbe security_invoker, check_option e le altre.
                String options = rs.getString(5);
                sb.append(options == null ? "" : " WITH (" + options + ")");
                String tablespace = rs.getString(6);
                sb.append(tablespace == null ? "" : " TABLESPACE " + tablespace);
                sb.append(" AS\n").append(def).append(rs.getBoolean(7) ? "" : "\nWITH NO DATA").append(";\n");
                if (materialized) {
                    for (String index : list(c, "SELECT pg_get_indexdef(indexrelid) || ';' FROM pg_index "
                            + "WHERE indrelid = ?::oid ORDER BY indexrelid", oid)) {
                        sb.append('\n').append(index);
                    }
                    sb.append('\n');
                }
                if (comment != null) {
                    sb.append("\nCOMMENT ON ").append(materialized ? "MATERIALIZED VIEW " : "VIEW ")
                            .append(qualified(node)).append(" IS ").append(DdlWriter.literal(comment)).append(";\n");
                }
                return sb.toString();
            }
        }
    }

    /**
     * Ereditarietà, partizioni e {@code UNLOGGED}, che {@link TableInfo} non porta: il confronto di schemi le
     * dichiara, perché lo script di migrazione non le scrive.
     */
    @Override
    public Map<String, String> unmigratedTraits(Connection connection, String catalog, String schema)
            throws SQLException {
        Map<String, String> out = new HashMap<>();
        if (!PostgresGeneration.supported(connection)) {
            return out;
        }
        try (PreparedStatement ps = connection.prepareStatement("SELECT c.relname, c.relpersistence = 'u', "
                + "c.relispartition, pg_get_expr(c.relpartbound, c.oid), "
                + "CASE WHEN c.relkind = 'p' THEN pg_get_partkeydef(c.oid) END, "
                // Il padre dello stesso schema senza il nome dello schema: nei due schemi è lo stesso.
                + "(SELECT string_agg(CASE WHEN pn.oid = n.oid THEN '' ELSE quote_ident(pn.nspname) || '.' END "
                + "|| quote_ident(p.relname), ', ' ORDER BY i.inhseqno) FROM pg_inherits i "
                + "JOIN pg_class p ON p.oid = i.inhparent JOIN pg_namespace pn ON pn.oid = p.relnamespace "
                + "WHERE i.inhrelid = c.oid), "
                + "(SELECT string_agg(quote_ident(a.attname), ', ' ORDER BY a.attname) FROM pg_attribute a "
                + "WHERE a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped AND a.attislocal "
                + "AND a.attinhcount > 0) "
                + "FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "WHERE n.nspname = coalesce(?, current_schema()) AND c.relkind IN ('r', 'p')")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    List<String> traits = new ArrayList<>();
                    if (rs.getBoolean(2)) {
                        traits.add("UNLOGGED");
                    }
                    String parents = rs.getString(6);
                    if (parents != null) {
                        traits.add(rs.getBoolean(3) ? "PARTITION OF " + parents + " " + rs.getString(4)
                                : "INHERITS (" + parents + ")");
                    }
                    String redeclared = rs.getString(7);
                    if (redeclared != null && !rs.getBoolean(3)) {
                        traits.add("LOCAL (" + redeclared + ")");
                    }
                    if (rs.getString(5) != null) {
                        traits.add("PARTITION BY " + rs.getString(5));
                    }
                    if (!traits.isEmpty()) {
                        out.put(rs.getString(1), String.join("; ", traits));
                    }
                }
            }
        }
        return out;
    }

    private String tableDdl(Connection c, MetaNode node, String schema) throws SQLException {
        long oid;
        String tableComment;
        try (PreparedStatement ps = c.prepareStatement("SELECT c.oid, obj_description(c.oid, 'pg_class') "
                + "FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "WHERE n.nspname = ? AND c.relname = ? AND c.relkind IN ('r', 'p')")) {
            ps.setString(1, schema);
            ps.setString(2, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return "";
                }
                oid = rs.getLong(1);
                tableComment = rs.getString(2);
            }
        }
        String table = qualified(node);
        // Partizioni, eredità e persistenza si leggono dove il catalogo è quello di PostgreSQL.
        boolean postgres = PostgresGeneration.supported(c);
        boolean unlogged = false;
        String bound = null;
        List<String> parents = new ArrayList<>();
        Map<String, List<InheritedColumn>> inherited = new HashMap<>();
        if (postgres) {
            try (PreparedStatement ps = c.prepareStatement("SELECT relpersistence = 'u', CASE WHEN relispartition "
                    + "THEN pg_get_expr(relpartbound, oid) END FROM pg_class WHERE oid = ?::oid")) {
                ps.setLong(1, oid);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        unlogged = rs.getBoolean(1);
                        bound = rs.getString(2);
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT n.nspname, p.relname FROM pg_inherits i "
                    + "JOIN pg_class p ON p.oid = i.inhparent JOIN pg_namespace n ON n.oid = p.relnamespace "
                    + "WHERE i.inhrelid = ?::oid ORDER BY i.inhseqno")) {
                ps.setLong(1, oid);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        parents.add(qualified(new MetaNode(MetaKind.TABLE, rs.getString(2), node.catalog(),
                                rs.getString(1), null, null, "", false)));
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT a.attname, pg_get_expr(d.adbin, d.adrelid), "
                    + "a.attnotnull FROM pg_inherits i JOIN pg_attribute a ON a.attrelid = i.inhparent "
                    + "LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum "
                    + "WHERE i.inhrelid = ?::oid AND a.attnum > 0 AND NOT a.attisdropped")) {
                ps.setLong(1, oid);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        inherited.computeIfAbsent(rs.getString(1), n -> new ArrayList<>())
                                .add(new InheritedColumn(rs.getString(2), rs.getBoolean(3)));
                    }
                }
            }
        }
        boolean partition = bound != null;
        List<String> altered = new ArrayList<>();
        List<OwnedSequence> sequences = ownedSequences(c, oid);
        List<OwnedSequence> inColumn = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        List<String> comments = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT a.attname, format_type(a.atttypid, a.atttypmod), "
                + "a.attnotnull, pg_get_expr(d.adbin, d.adrelid), a.attidentity, a.attgenerated, "
                + "col_description(a.attrelid, a.attnum), "
                + (postgres ? "a.attislocal, (SELECT quote_ident(n.nspname) || '.' || quote_ident(l.collname) "
                        + "FROM pg_collation l JOIN pg_namespace n ON n.oid = l.collnamespace "
                        + "JOIN pg_type y ON y.oid = a.atttypid "
                        + "WHERE l.oid = a.attcollation AND a.attcollation <> y.typcollation) "
                        : "true, NULL ")
                + "FROM pg_attribute a "
                + "LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum "
                + "WHERE a.attrelid = ?::oid AND a.attnum > 0 AND NOT a.attisdropped ORDER BY a.attnum")) {
            ps.setLong(1, oid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String column = rs.getString(1);
                    String name = quoteIdentifier(column);
                    String type = rs.getString(2);
                    String expr = rs.getString(4);
                    String identity = rs.getString(5);
                    String generated = rs.getString(6);
                    boolean notNull = rs.getBoolean(3);
                    boolean local = rs.getBoolean(8);
                    List<InheritedColumn> above = inherited.get(column);
                    // «serial» si scrive solo dove la colonna si definisce per intero; altrove la sua sequenza
                    // si crea a parte, prima della tabella, e il predefinito la nomina.
                    boolean defined = above == null || local && !partition;
                    OwnedSequence serial = null;
                    String options = "";
                    for (OwnedSequence q : sequences) {
                        if (!q.column().equals(column)) {
                            continue;
                        }
                        if (q.identity()) {
                            inColumn.add(q);
                            options = q.normal() ? "" : q.identityOptions();
                        } else if (defined && notNull && generated.isEmpty() && q.serial()) {
                            inColumn.add(q);
                            serial = q;
                        }
                    }
                    if (serial != null) {
                        type = switch (type) {
                            case "smallint" -> "smallserial";
                            case "bigint" -> "bigserial";
                            default -> "serial";
                        };
                    }
                    StringBuilder value = new StringBuilder();
                    if (("s".equals(generated) || "v".equals(generated)) && expr != null) {
                        value.append(" GENERATED ALWAYS AS (").append(expr)
                                .append("s".equals(generated) ? ") STORED" : ") VIRTUAL");
                    } else if ("a".equals(identity)) {
                        value.append(" GENERATED ALWAYS AS IDENTITY").append(options);
                    } else if ("d".equals(identity)) {
                        value.append(" GENERATED BY DEFAULT AS IDENTITY").append(options);
                    } else if (expr != null && serial == null) {
                        value.append(" DEFAULT ").append(expr);
                    }
                    String collation = rs.getString(9);
                    String typed = collation == null ? type : type + " COLLATE " + collation;
                    String required = notNull ? " NOT NULL" : "";
                    if (above == null) {
                        lines.add("    " + name + " " + typed + value + required);
                    } else {
                        // Ciò che la tabella padre dà già non si ripete.
                        boolean sameValue = above.stream().allMatch(p -> Objects.equals(p.expression(), expr));
                        boolean stricter = notNull && above.stream().noneMatch(InheritedColumn::notNull);
                        String alter = "ALTER TABLE " + table + " ALTER COLUMN " + name;
                        if (expr == null && above.stream().anyMatch(p -> p.expression() != null)) {
                            altered.add(alter + " DROP DEFAULT;");
                        }
                        // Predefiniti diversi fra i padri: senza la colonna ripetuta il CREATE TABLE fallisce.
                        boolean conflict = above.stream().map(InheritedColumn::expression).filter(Objects::nonNull)
                                .distinct().count() > 1;
                        if (partition) {
                            String own = (sameValue ? "" : value.toString()) + (stricter ? " NOT NULL" : "");
                            if (!own.isEmpty()) {
                                lines.add("    " + name + own);
                            }
                        } else if (local || conflict || !generated.isEmpty() && !sameValue) {
                            lines.add("    " + name + " " + typed + value + required);
                        } else {
                            // Ripetuta nel CREATE diventerebbe una colonna della tabella, e resterebbe dopo un
                            // DROP COLUMN sul padre: ciò che cambia si cambia dopo.
                            if (!sameValue && expr != null) {
                                altered.add(alter + " SET DEFAULT " + expr + ";");
                            }
                            if (stricter) {
                                altered.add(alter + " SET NOT NULL;");
                            }
                            if (!identity.isEmpty()) {
                                altered.add(alter + " ADD" + value + ";");
                            }
                        }
                    }
                    String comment = rs.getString(7);
                    if (comment != null) {
                        comments.add("COMMENT ON COLUMN " + table + "." + name + " IS " + DdlWriter.literal(comment)
                                + ";");
                    }
                }
            }
        }
        // Una chiave esterna autoreferenziale aspetta l'indice unico se questo nasce fuori dal CREATE TABLE.
        List<String> afterIndexes = new ArrayList<>();
        String needsIndex = postgres ? "f.contype = 'f' AND f.confrelid = f.conrelid AND f.conindid <> 0 "
                + "AND NOT EXISTS (SELECT 1 FROM pg_constraint k WHERE k.conindid = f.conindid "
                + "AND k.conrelid = f.conrelid AND k.contype IN ('p', 'u', 'x'))" : "false";
        try (PreparedStatement ps = c.prepareStatement("SELECT conname, pg_get_constraintdef(oid, true), "
                + needsIndex + " FROM pg_constraint f WHERE conrelid = ?::oid AND contype IN ('p', 'u', 'c', 'f', 'x') "
                + (postgres ? "AND conislocal AND conparentid = 0 " : "")
                + "ORDER BY CASE contype WHEN 'p' THEN 0 WHEN 'u' THEN 1 WHEN 'c' THEN 2 WHEN 'f' THEN 3 ELSE 4 END, "
                + "conname")) {
            ps.setLong(1, oid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String definition = "CONSTRAINT " + quoteIdentifier(rs.getString(1)) + " " + rs.getString(2);
                    if (rs.getBoolean(3)) {
                        afterIndexes.add("ALTER TABLE " + table + " ADD " + definition + ";");
                    } else {
                        lines.add("    " + definition);
                    }
                }
            }
        }
        // Le sequenze possedute che «serial» e «identity» non ricreano: prima della tabella, poi legate.
        StringBuilder sb = new StringBuilder();
        List<String> owners = new ArrayList<>();
        for (OwnedSequence q : sequences) {
            if (!inColumn.contains(q)) {
                MetaNode sequence = new MetaNode(MetaKind.SEQUENCE, q.name(), node.catalog(), node.schema(), null,
                        null, "", false);
                sb.append(sequenceDdl(c, sequence, schema)).append('\n');
                owners.add("ALTER SEQUENCE " + qualified(sequence) + " OWNED BY " + table + "."
                        + quoteIdentifier(q.column()) + ";");
            }
        }
        sb.append(unlogged ? "CREATE UNLOGGED TABLE " : "CREATE TABLE ").append(table);
        String columns = lines.isEmpty() ? "" : "(\n" + String.join(",\n", lines) + "\n)";
        if (partition) {
            sb.append(" PARTITION OF ").append(parents.getFirst()).append(columns.isEmpty() ? "" : " " + columns)
                    .append("\n    ").append(bound);
        } else {
            sb.append(' ').append(columns.isEmpty() ? "()" : columns);
            if (!parents.isEmpty()) {
                sb.append(" INHERITS (").append(String.join(", ", parents)).append(')');
            }
        }
        List<String> key = list(c, "SELECT pg_get_partkeydef(?::oid)", oid);
        if (!key.isEmpty() && key.getFirst() != null) {
            sb.append(" PARTITION BY ").append(key.getFirst());
        }
        sb.append(";\n");
        appendBlock(sb, altered);
        appendBlock(sb, owners);
        List<String> indexes = list(c, "SELECT pg_get_indexdef(i.indexrelid) || ';' FROM pg_index i "
                + "WHERE i.indrelid = ?::oid AND NOT EXISTS (SELECT 1 FROM pg_constraint k "
                + "WHERE k.conindid = i.indexrelid AND k.conrelid = i.indrelid AND k.contype IN ('p', 'u', 'x')) "
                + (postgres ? "AND NOT EXISTS (SELECT 1 FROM pg_inherits h WHERE h.inhrelid = i.indexrelid) " : "")
                + "ORDER BY i.indexrelid", oid);
        appendBlock(sb, indexes);
        appendBlock(sb, afterIndexes);
        // to_jsonb: tgparentid non c'è in tutte le versioni.
        appendBlock(sb, list(c, "SELECT pg_get_triggerdef(t.oid, true) || ';'" + triggerState("'O'")
                + " FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "WHERE t.tgrelid = ?::oid AND NOT t.tgisinternal "
                + (postgres ? "AND coalesce(to_jsonb(t) ->> 'tgparentid', '0') = '0' " : "")
                + "ORDER BY t.tgname", oid));
        if (partition) {
            // I trigger della tabella partizionata tornano da soli, con lo stato di lassù: qui può essere un altro.
            appendBlock(sb, list(c, "SELECT ltrim(" + triggerState("p.tgenabled").substring(" || ".length())
                    + ", E'\\n') FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid "
                    + "JOIN pg_namespace n ON n.oid = c.relnamespace "
                    + "JOIN pg_trigger p ON p.oid = (to_jsonb(t) ->> 'tgparentid')::oid "
                    + "WHERE t.tgrelid = ?::oid AND NOT t.tgisinternal AND t.tgenabled <> p.tgenabled "
                    + "ORDER BY t.tgname", oid));
        }
        List<String> allComments = new ArrayList<>();
        if (tableComment != null) {
            allComments.add("COMMENT ON TABLE " + table + " IS " + DdlWriter.literal(tableComment) + ";");
        }
        allComments.addAll(comments);
        appendBlock(sb, allComments);
        return sb.toString();
    }

    /** La colonna com'è in una delle tabelle padre: predefinito o formula, e {@code NOT NULL}. */
    private record InheritedColumn(String expression, boolean notNull) {}

    /**
     * Una sequenza che appartiene a una colonna.
     *
     * @param identity creata da {@code GENERATED … AS IDENTITY}
     * @param normal con il tipo della colonna e i parametri di partenza
     * @param isDefault il predefinito della colonna è il suo {@code nextval} e basta
     * @param standardName si chiama come la chiamerebbe {@code serial}
     * @param shared la usa anche qualcos'altro
     */
    private record OwnedSequence(String column, String name, boolean identity, boolean normal, boolean isDefault,
            boolean standardName, boolean shared, long increment, long min, long max, long start, long cache,
            boolean cycle) {
        /** {@code serial} la ricrea uguale; se altri la usano, anche il nome deve restare. */
        boolean serial() {
            return normal && isDefault && (standardName || !shared);
        }

        String identityOptions() {
            return " (INCREMENT BY " + increment + " MINVALUE " + min + " MAXVALUE " + max + " START WITH " + start
                    + " CACHE " + cache + (cycle ? " CYCLE)" : " NO CYCLE)");
        }
    }

    /** Le sequenze di {@code pg_depend}: «a» per {@code OWNED BY} e {@code serial}, «i» per identity. */
    private static List<OwnedSequence> ownedSequences(Connection c, long table) throws SQLException {
        List<OwnedSequence> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT a.attname, s.relname, d.deptype = 'i', "
                + "q.seqtypid = a.atttypid AND q.seqstart = 1 AND q.seqincrement = 1 AND q.seqmin = 1 "
                + "AND q.seqmax = CASE q.seqtypid WHEN 'smallint'::regtype THEN 32767 "
                + "WHEN 'integer'::regtype THEN 2147483647 ELSE 9223372036854775807 END "
                + "AND q.seqcache = 1 AND NOT q.seqcycle, "
                + "pg_get_expr(ad.adbin, ad.adrelid) = 'nextval(' || quote_literal(s.oid::regclass::text) "
                + "|| '::regclass)', "
                + "s.relname = t.relname || '_' || a.attname || '_seq', "
                + "EXISTS (SELECT 1 FROM pg_depend u WHERE u.refclassid = 'pg_class'::regclass "
                + "AND u.refobjid = s.oid AND u.deptype = 'n' AND (u.classid <> 'pg_attrdef'::regclass "
                + "OR u.objid IS DISTINCT FROM ad.oid)), "
                + "q.seqincrement, q.seqmin, q.seqmax, q.seqstart, q.seqcache, q.seqcycle "
                + "FROM pg_depend d JOIN pg_class s ON s.oid = d.objid AND s.relkind = 'S' "
                + "JOIN pg_sequence q ON q.seqrelid = s.oid JOIN pg_class t ON t.oid = d.refobjid "
                + "JOIN pg_attribute a ON a.attrelid = d.refobjid AND a.attnum = d.refobjsubid "
                + "LEFT JOIN pg_attrdef ad ON ad.adrelid = a.attrelid AND ad.adnum = a.attnum "
                + "WHERE d.classid = 'pg_class'::regclass AND d.refclassid = 'pg_class'::regclass "
                + "AND d.refobjid = ?::oid AND d.deptype IN ('a', 'i') ORDER BY a.attnum, s.relname")) {
            ps.setLong(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new OwnedSequence(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getBoolean(4),
                            rs.getBoolean(5), rs.getBoolean(6), rs.getBoolean(7), rs.getLong(8), rs.getLong(9),
                            rs.getLong(10), rs.getLong(11), rs.getLong(12), rs.getBoolean(13)));
                }
            }
        }
        return out;
    }

    private String sequenceDdl(Connection c, MetaNode node, String schema) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT data_type::text, start_value, min_value, max_value, "
                + "increment_by, cycle, cache_size FROM pg_sequences WHERE schemaname = ? AND sequencename = ?")) {
            ps.setString(1, schema);
            ps.setString(2, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return "";
                }
                return "CREATE SEQUENCE " + qualified(node) + "\n    AS " + rs.getString(1)
                        + "\n    INCREMENT BY " + rs.getLong(5)
                        + "\n    MINVALUE " + rs.getLong(3)
                        + "\n    MAXVALUE " + rs.getLong(4)
                        + "\n    START WITH " + rs.getLong(2)
                        + "\n    CACHE " + rs.getLong(7)
                        + "\n    " + (rs.getBoolean(6) ? "CYCLE" : "NO CYCLE") + ";\n";
            }
        }
    }

    private static void appendBlock(StringBuilder sb, List<String> statements) {
        if (!statements.isEmpty()) {
            sb.append('\n').append(String.join("\n", statements)).append('\n');
        }
    }

    private static String joined(Connection c, String sql, String separator, String... params) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setString(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String def = rs.getString(1);
                    if (def != null) {
                        out.add(def.strip());
                    }
                }
            }
        }
        return String.join(separator, out);
    }

    private static List<String> list(Connection c, String sql, long oid) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, oid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    private static String stripTerminator(String sql) {
        String s = sql == null ? "" : sql.strip();
        return s.endsWith(";") ? s.substring(0, s.length() - 1).strip() : s;
    }

    /**
     * Le sessioni client da {@code pg_stat_activity}, con l'evento d'attesa e
     * le sessioni che le bloccano ({@code pg_blocking_pids}, PostgreSQL 9.6+).
     */
    @Override
    public Optional<String> sessionsQuery() {
        return Optional.of("SELECT pid::text AS id, usename AS user_name, datname AS database_name, state, query, "
                + "query_start AS started_at, "
                + "concat_ws(' ', wait_event_type || ': ' || wait_event, "
                + "'bloccata da ' || NULLIF(array_to_string(pg_blocking_pids(pid), ', '), '')) AS waiting "
                + "FROM pg_stat_activity WHERE backend_type = 'client backend' ORDER BY pid");
    }

    /** {@code pg_cancel_backend}: interrompe l'istruzione e lascia aperta la sessione. */
    @Override
    public Optional<String> sessionIdQuery() {
        return Optional.of("SELECT pg_backend_pid()::text");
    }

    @Override
    public Optional<String> waitsQuery() {
        return Optional.of("SELECT w.pid::text, b.pid::text, a.usename, a.application_name, a.query, "
                + "EXTRACT(EPOCH FROM (now() - a.xact_start))::bigint FROM pg_stat_activity w "
                + "CROSS JOIN LATERAL unnest(pg_blocking_pids(w.pid)) AS b(pid) "
                + "LEFT JOIN pg_stat_activity a ON a.pid = b.pid WHERE w.wait_event_type = 'Lock'");
    }

    @Override
    public Optional<String> progressQuery(String id) {
        String pid = DatabasePlugin.numericSessionId(id);
        return Optional.of("SELECT 100 * done / total FROM ("
                + "SELECT pid, heap_blks_scanned AS done, heap_blks_total AS total FROM pg_stat_progress_vacuum "
                + "UNION ALL SELECT pid, blocks_done, blocks_total FROM pg_stat_progress_create_index "
                + "UNION ALL SELECT pid, bytes_processed, bytes_total FROM pg_stat_progress_copy "
                + "UNION ALL SELECT pid, sample_blks_scanned, sample_blks_total FROM pg_stat_progress_analyze "
                + "UNION ALL SELECT pid, heap_blks_scanned, heap_blks_total FROM pg_stat_progress_cluster) p "
                + "WHERE total > 0 AND pid = " + pid);
    }

    @Override
    public Optional<String> cancelSessionSql(String id) {
        return Optional.of("SELECT pg_cancel_backend(" + DatabasePlugin.numericSessionId(id) + ")");
    }

    /** {@code pg_terminate_backend}: chiude la sessione. */
    @Override
    public Optional<String> terminateSessionSql(String id) {
        return Optional.of("SELECT pg_terminate_backend(" + DatabasePlugin.numericSessionId(id) + ")");
    }

    @Override
    public List<String> commonTypes() {
        return List.of("integer", "bigint", "smallint", "serial", "bigserial", "numeric(10,2)", "real",
                "double precision", "boolean", "text", "varchar(255)", "char(10)", "date", "time", "timestamp",
                "timestamptz", "interval", "jsonb", "json", "uuid", "bytea", "inet", "text[]");
    }

    private static final java.util.regex.Pattern VARCHAR_WITH_LENGTH = java.util.regex.Pattern.compile(
            "(?i)(?:pg_catalog\\s*\\.\\s*)?(?:varchar|character\\s+varying)\\s*\\(\\s*(\\d+)\\s*\\)");

    /** Il cast esplicito a VARCHAR con limite tronca il testo: la lunghezza va controllata dall'assegnazione. */
    @Override
    public String alterColumnTypeSql(MetaNode table, ColumnDef column) {
        String c = quoteIdentifier(column.name());
        String type = DdlWriter.typeOf(column);
        // Il cast a bit(n) o varbit(n) può troncare o aggiungere bit. La conversione a varbit conserva
        // il valore e lascia che PostgreSQL verifichi la lunghezza durante l'assegnazione alla colonna.
        String conversion = c + "::" + (BIT_TYPE.matcher(type).matches() ? "varbit" : type);
        var length = VARCHAR_WITH_LENGTH.matcher(type.strip());
        if (length.matches()) {
            String value = c + "::varchar";
            // L'assegnazione accorcia comunque gli spazi finali. Con un carattere non bianco in coda,
            // anche quei valori troppo lunghi producono l'errore di lunghezza prima di riscrivere la riga.
            conversion = "CASE WHEN pg_catalog.char_length(" + value + ") > " + length.group(1)
                    + " THEN " + value + " || '!' ELSE " + value + " END";
        }
        return "ALTER TABLE " + qualified(table) + " ALTER COLUMN " + c + " TYPE " + type + " USING "
                + conversion + ";";
    }

    /**
     * PostgreSQL non ha {@code DROP PRIMARY KEY}: senza il nome del vincolo si
     * usa quello che PostgreSQL dà per primo, {@code <tabella>_pkey}.
     */
    @Override
    public String dropPrimaryKeySql(MetaNode table, String constraintName) {
        String name = constraintName == null || constraintName.isEmpty() ? table.name() + "_pkey" : constraintName;
        return "ALTER TABLE " + qualified(table) + " DROP CONSTRAINT " + quoteIdentifier(name) + ";";
    }

    // ---------------------------------------------------------------------
    // Editor degli oggetti e azioni del navigator

    @Override
    public Optional<String> dependenciesQuery() {
        return Optional.of(DEPENDENCIES_QUERY);
    }

    @Override
    public List<DependencyDef> dependenciesOf(Connection connection, MetaNode node) throws SQLException {
        if (!id().equals("postgresql")) {
            return DatabasePlugin.super.dependenciesOf(connection, node);
        }
        return switch (node.kind()) {
            // Fra routine il catalogo conserva le dipendenze solo dei corpi SQL standard, da PostgreSQL 14.
            case FUNCTION, PROCEDURE -> JdbcObjects.dependencies(connection,
                    connection.getMetaData().getDatabaseMajorVersion() >= 14 ? ROUTINE_DEPENDENCIES_QUERY
                            : FUNCTION_DEPENDENCIES_QUERY, node);
            default -> DatabasePlugin.super.dependenciesOf(connection, node);
        };
    }

    /**
     * Dal catalogo: una vista, anche materializzata, dipende dagli oggetti attraverso la sua regola in
     * {@code pg_rewrite}. {@code INFORMATION_SCHEMA.VIEW_TABLE_USAGE} le viste materializzate non le elenca.
     */
    private static final String DEPENDENCY_VIEWS = "FROM pg_catalog.pg_depend p "
            + "JOIN pg_catalog.pg_rewrite r ON r.oid = p.objid "
            + "AND p.classid = 'pg_catalog.pg_rewrite'::pg_catalog.regclass "
            + "JOIN pg_catalog.pg_class v ON v.oid = r.ev_class AND v.relkind IN ('v', 'm') "
            + "JOIN pg_catalog.pg_namespace vn ON vn.oid = v.relnamespace ";

    private static final String RELATION_LINKS = DEPENDENCY_VIEWS
            + "JOIN pg_catalog.pg_class d ON d.oid = p.refobjid "
            + "JOIN pg_catalog.pg_namespace dn ON dn.oid = d.relnamespace ";

    private static final String RELATION_FILTER = "WHERE p.refclassid = 'pg_catalog.pg_class'::pg_catalog.regclass "
            + "AND v.oid <> d.oid ";

    private static final String FUNCTION_LINKS = DEPENDENCY_VIEWS
            + "JOIN pg_catalog.pg_proc f ON f.oid = p.refobjid "
            + "AND p.refclassid = 'pg_catalog.pg_proc'::pg_catalog.regclass "
            + "JOIN pg_catalog.pg_namespace fn ON fn.oid = f.pronamespace ";

    private static final String DEPENDENT_VIEWS = "SELECT DISTINCT vn.nspname, v.relname, "
            + "CASE v.relkind WHEN 'm' THEN 'MATERIALIZED VIEW' ELSE 'VIEW' END, 'USED_BY' ";

    private static final String FUNCTION_DEPENDENCIES_QUERY = DEPENDENT_VIEWS + FUNCTION_LINKS
            + "WHERE fn.nspname = ? AND f.proname = ? ORDER BY 4, 1, 2";

    private static final String ROUTINE_LINKS = "FROM pg_catalog.pg_depend p "
            + "JOIN pg_catalog.pg_proc s ON s.oid = p.objid "
            + "AND p.classid = 'pg_catalog.pg_proc'::pg_catalog.regclass "
            + "JOIN pg_catalog.pg_namespace sn ON sn.oid = s.pronamespace "
            + "JOIN pg_catalog.pg_proc t ON t.oid = p.refobjid "
            + "AND p.refclassid = 'pg_catalog.pg_proc'::pg_catalog.regclass "
            + "JOIN pg_catalog.pg_namespace tn ON tn.oid = t.pronamespace ";

    private static final String ROUTINE_DEPENDENCIES_QUERY = "(" + DEPENDENT_VIEWS + FUNCTION_LINKS
            + "WHERE fn.nspname = ? AND f.proname = ?) "
            + "UNION SELECT sn.nspname, s.proname, CASE s.prokind WHEN 'p' THEN 'PROCEDURE' ELSE 'FUNCTION' END, "
            + "'USED_BY' " + ROUTINE_LINKS + "WHERE tn.nspname = ? AND t.proname = ? "
            + "UNION SELECT tn.nspname, t.proname, CASE t.prokind WHEN 'p' THEN 'PROCEDURE' ELSE 'FUNCTION' END, "
            + "'USES' " + ROUTINE_LINKS + "WHERE sn.nspname = ? AND s.proname = ? "
            + "UNION SELECT cn.nspname, c.relname, CASE c.relkind WHEN 'v' THEN 'VIEW' "
            + "WHEN 'm' THEN 'MATERIALIZED VIEW' WHEN 'S' THEN 'SEQUENCE' ELSE 'TABLE' END, 'USES' "
            + "FROM pg_catalog.pg_depend p JOIN pg_catalog.pg_proc s ON s.oid = p.objid "
            + "AND p.classid = 'pg_catalog.pg_proc'::pg_catalog.regclass "
            + "JOIN pg_catalog.pg_namespace sn ON sn.oid = s.pronamespace "
            + "JOIN pg_catalog.pg_class c ON c.oid = p.refobjid "
            + "AND p.refclassid = 'pg_catalog.pg_class'::pg_catalog.regclass "
            + "JOIN pg_catalog.pg_namespace cn ON cn.oid = c.relnamespace "
            + "WHERE sn.nspname = ? AND s.proname = ? ORDER BY 4, 1, 2";

    @Override
    public boolean readsRoutineDependencies() {
        return id().equals("postgresql");
    }

    private static final String DEPENDENCIES_QUERY = DEPENDENT_VIEWS + RELATION_LINKS
            + RELATION_FILTER + "AND dn.nspname = ? AND d.relname = ? "
            + "UNION ALL SELECT DISTINCT dn.nspname, d.relname, CASE d.relkind WHEN 'v' THEN 'VIEW' "
            + "WHEN 'm' THEN 'MATERIALIZED VIEW' WHEN 'f' THEN 'FOREIGN TABLE' WHEN 'S' THEN 'SEQUENCE' "
            + "ELSE 'TABLE' END, 'USES' " + RELATION_LINKS
            + RELATION_FILTER + "AND vn.nspname = ? AND v.relname = ? "
            + "UNION ALL SELECT DISTINCT fn.nspname, f.proname, 'FUNCTION', 'USES' " + FUNCTION_LINKS
            + "WHERE vn.nspname = ? AND v.relname = ? ORDER BY 4, 1, 2";

    @Override
    public List<ViewColumnUsage> viewColumnUsage(Connection connection, String schema) throws SQLException {
        if (!PostgresGeneration.supported(connection)) {
            return List.of();
        }
        List<ViewColumnUsage> usages = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT DISTINCT d.relname, a.attname, "
                + "vn.nspname, v.relname " + RELATION_LINKS
                + "JOIN pg_catalog.pg_attribute a ON a.attrelid = d.oid AND a.attnum = p.refobjsubid "
                + RELATION_FILTER + "AND dn.nspname = COALESCE(?, current_schema()) "
                + "AND a.attnum > 0 AND NOT a.attisdropped ORDER BY 1, 2, 3, 4")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    usages.add(new ViewColumnUsage(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)));
                }
            }
        }
        return List.copyOf(usages);
    }

    /** In ordine decrescente questo motore mette i {@code NULL} per primi. */
    @Override
    public String nullsLast() {
        return " NULLS LAST";
    }

    /** Righe stimate ({@code reltuples}) e spazio totale delle tabelle dal catalogo {@code pg_class}. */
    @Override
    public Optional<String> tableStatsQuery() {
        return Optional.of("SELECT n.nspname, c.relname, CASE WHEN c.reltuples < 0 THEN NULL "
                + "ELSE c.reltuples::bigint END, pg_total_relation_size(c.oid) FROM pg_class c "
                + "JOIN pg_namespace n ON n.oid = c.relnamespace WHERE c.relkind IN ('r', 'p') "
                + "AND n.nspname NOT IN ('pg_catalog', 'information_schema') AND n.nspname NOT LIKE 'pg_toast%' "
                + "AND n.nspname NOT LIKE 'pg_temp%'");
    }

    /** Blocchi trovati in cache su blocchi letti, da {@code pg_stat_database}. */
    @Override
    public Optional<String> cacheHitQuery() {
        return Optional.of("SELECT CASE WHEN SUM(blks_hit + blks_read) = 0 THEN NULL "
                + "ELSE 100.0 * SUM(blks_hit) / SUM(blks_hit + blks_read) END FROM pg_stat_database");
    }

    /** {@code pg_database_size} del database corrente. */
    @Override
    public Optional<String> databaseSizeQuery() {
        return Optional.of("SELECT pg_database_size(current_database())");
    }

    /** Lo spazio con indici e TOAST, da {@code pg_total_relation_size}. */
    @Override
    public Optional<String> tableSizeQuery() {
        return Optional.of("SELECT pg_total_relation_size(format('%I.%I', ?::text, ?::text)::regclass)");
    }

    /** {@code INSERT ... ON CONFLICT DO UPDATE}, che vale anche prima di PostgreSQL 15. */
    @Override
    public boolean mergeRequiresUniqueKey() {
        return true;
    }

    @Override
    public String mergeSql(MetaNode table, List<String> columns, List<String> key, List<String> values) {
        return onConflictUpsertSql(table, columns, key, values);
    }

    @Override
    public boolean supportsComputedUpsertKey() {
        return true;
    }

    /** PostgreSQL cerca gli oggetti senza schema nel {@code search_path}. */
    @Override
    public Optional<String> setSchemaSql(String schema) {
        return Optional.of("SET search_path TO " + quoteIdentifier(schema));
    }

    // ---------------------------------------------------------------------
    // Rete, strumenti e copia (blocco E)

    /**
     * {@code sslmode} di PgJDBC con CA ({@code sslrootcert}), certificato
     * ({@code sslcert}) e chiave del client ({@code sslkey}).
     */
    @Override
    public java.util.Map<String, String> sslProperties(deer.client.core.SslSettings ssl) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        switch (ssl.mode()) {
            case DEFAULT -> {
                return java.util.Map.of();
            }
            case DISABLE -> out.put("sslmode", "disable");
            case REQUIRE -> out.put("sslmode", "require");
            case VERIFY_CA -> out.put("sslmode", "verify-ca");
            case VERIFY_FULL -> out.put("sslmode", "verify-full");
        }
        if (ssl.mode() != deer.client.core.SslMode.DISABLE) {
            putIfSet(out, "sslrootcert", ssl.caCertificate());
            putIfSet(out, "sslcert", ssl.clientCertificate());
            putIfSet(out, "sslkey", ssl.clientKey());
        }
        return java.util.Map.copyOf(out);
    }

    private static void putIfSet(java.util.Map<String, String> map, String key, String value) {
        if (!value.isEmpty()) {
            map.put(key, value);
        }
    }

    /** I lock di {@code pg_locks}, con sessione, relazione e istruzione da {@code pg_stat_activity}. */
    @Override
    public Optional<String> locksQuery() {
        return Optional.of("SELECT l.pid, a.usename AS utente, a.datname AS database, l.locktype AS tipo, "
                + "l.mode AS modalita, l.granted AS concesso, COALESCE(n.nspname || '.' || c.relname, '') AS oggetto, "
                + "a.state AS stato, now() - a.query_start AS durata, a.query AS istruzione "
                + "FROM pg_locks l LEFT JOIN pg_stat_activity a ON a.pid = l.pid "
                + "LEFT JOIN pg_class c ON c.oid = l.relation LEFT JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "WHERE l.pid IS DISTINCT FROM pg_backend_pid() ORDER BY l.granted, l.pid");
    }

    @Override
    public deer.client.db.monitor.ServerMonitor monitor() {
        return new PostgresMonitor();
    }

    /** Sessioni attive, transazioni e blocchi letti (cache e disco) da {@code pg_stat_database}. */
    @Override
    public Optional<String> statsQuery() {
        return Optional.of("SELECT (SELECT count(*) FROM pg_stat_activity WHERE state = 'active') AS sessioni, "
                + "SUM(xact_commit + xact_rollback) AS transazioni, SUM(blks_read + blks_hit) AS letture "
                + "FROM pg_stat_database");
    }

    /** {@code pg_dump} in formato SQL semplice, password in {@code PGPASSWORD}. */
    @Override
    public Optional<deer.client.db.NativeTool> backupTool() {
        // La diagnostica del programma ha un formato stabile con i messaggi in inglese.
        return Optional.of(new deer.client.db.NativeTool("pg_dump", List.of("--host={host}", "--port={port}",
                "--username={user}", "--no-password", "--format=plain", "--file={file}", "--dbname={database}"),
                "PGPASSWORD", PgText.PG_DUMP.text(), List.of(),
                Map.of("LC_MESSAGES", "C", "LANGUAGE", "C")));
    }

    @Override
    public Optional<Explanation> backupToolProblem(String line) {
        var versions = DUMP_VERSION_DETAIL.matcher(line);
        if (!versions.matches()
                || Integer.parseInt(versions.group("toolMajor")) >= Integer.parseInt(versions.group("serverMajor"))) {
            return Optional.empty();
        }
        return Optional.of(Explanation.of(PgText.PG_DUMP_TOO_OLD, versions.group("tool"), versions.group("server"),
                versions.group("serverMajor")));
    }

    /** {@code psql} senza file di avvio, con arresto al primo errore e password in {@code PGPASSWORD}. */
    @Override
    public Optional<deer.client.db.NativeTool> restoreTool() {
        return Optional.of(new deer.client.db.NativeTool("psql", List.of("--no-psqlrc", "--host={host}", "--port={port}",
                "--username={user}", "--no-password", "--set=ON_ERROR_STOP=1", "--file={file}",
                "--dbname={database}"), "PGPASSWORD", PgText.PSQL.text()));
    }

    /** {@code pg_restore} per gli archivi {@code custom} e {@code tar} di {@code pg_dump}, {@code psql} per il resto. */
    @Override
    public Optional<deer.client.db.NativeTool> restoreTool(ConnectionProfile profile, Path file) throws IOException {
        Optional<deer.client.db.NativeTool> sql = restoreTool();
        if (sql.isEmpty() || !isArchive(file)) {
            return sql;
        }
        // Senza -d pg_restore non si collega: con il database vuoto vale il nome utente, come per psql.
        String database = profile.database().isEmpty() ? "{user}" : "{database}";
        return Optional.of(new deer.client.db.NativeTool("pg_restore", List.of("--host={host}", "--port={port}",
                "--username={user}", "--no-password", "--exit-on-error", "--dbname=" + database, "{file}"),
                "PGPASSWORD", PgText.PG_RESTORE.text()));
    }

    /** Un file SQL di {@code pg_dump} finisce con «PostgreSQL database dump complete». */
    @Override
    public boolean interruptedBackup(Path file) throws IOException {
        return deer.client.db.DumpText.missingEnd(file, "-- PostgreSQL database dump",
                "-- PostgreSQL database dump complete");
    }

    /**
     * Riconosce dal contenuto un archivio di {@code pg_dump}: il formato custom comincia con
     * {@code PGDMP}, quello tar è un archivio il cui primo file è {@code toc.dat}.
     */
    private static boolean isArchive(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return false;
        }
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(262);
        }
        String text = new String(head, StandardCharsets.ISO_8859_1);
        return text.startsWith("PGDMP")
                || text.length() == 262 && text.startsWith("toc.dat\0") && text.startsWith("ustar", 257);
    }

    /** Il catalogo dice sempre la scala: zero è nessun decimale. */
    @Override
    public int fractionDigits(deer.client.db.ColumnDef column) {
        return deer.client.db.ExactValues.fractionDigits(column, 0);
    }

    /** Come lo standard, con {@code TEXT} per i testi lunghi e {@code BYTEA} per i dati binari. */
    @Override
    public String portableColumnType(int jdbcType, int size, int scale) {
        return switch (jdbcType) {
            case java.sql.Types.TIME_WITH_TIMEZONE -> "TIME WITH TIME ZONE";
            case java.sql.Types.DECIMAL, java.sql.Types.NUMERIC -> DdlWriter.decimalType(size, scale, 1_000, 1_000,
                    "NUMERIC");
            default -> DdlWriter.portableType(jdbcType, size, scale, "TEXT", "BYTEA");
        };
    }

    /** I tipi propri del modello logico: {@code UUID}, {@code JSONB} e {@code TEXT} senza limite. */
    @Override
    public String columnTypeOf(deer.client.db.LogicalType type) {
        return switch (type.kind()) {
            case UUID -> "UUID";
            case JSON -> "JSONB";
            case TEXT -> type.length() > 0 ? "VARCHAR(" + type.length() + ")" : "TEXT";
            // NUMERIC senza precisione tiene ogni cifra, e la scala può superare la precisione o essere negativa.
            case DECIMAL -> type.length() == 0 ? "NUMERIC" : "DECIMAL(" + type.length() + "," + type.scale() + ")";
            default -> DatabasePlugin.super.columnTypeOf(type);
        };
    }

    @Override
    public Optional<deer.client.db.LogicalType> logicalTypeOf(ColumnDef column) {
        return DatabasePlugin.super.logicalTypeOf(signedScale(column));
    }

    /** PostgreSQL aggiunge a un letterale il cast al tipo della colonna ({@link PostgresDefault}). */
    @Override
    public boolean sameDefault(ColumnDef column, String written) {
        return DatabasePlugin.super.sameDefault(column, written) || PostgresDefault.same(column, written);
    }

    /** Le funzioni tipiche del dialetto, proposte dall'autocompletamento. */
    @Override
    public java.util.Map<String, deer.client.core.Explanation> sqlFunctions() {
        return java.util.Map.ofEntries(
                java.util.Map.entry("NOW", SqlFunctionText.CURRENT_DATE_TIME.text()),
                java.util.Map.entry("STRING_AGG", SqlFunctionText.CONCAT_GROUP.text()),
                java.util.Map.entry("ARRAY_AGG", SqlFunctionText.ARRAY_OF_GROUP.text()),
                java.util.Map.entry("DATE_TRUNC", SqlFunctionText.TRUNCATE_DATE.text()),
                java.util.Map.entry("EXTRACT", SqlFunctionText.DATE_PART.text()),
                java.util.Map.entry("TO_CHAR", SqlFunctionText.FORMAT_AS_TEXT.text()),
                java.util.Map.entry("TO_DATE", SqlFunctionText.TEXT_TO_DATE.text()),
                java.util.Map.entry("AGE", SqlFunctionText.DATE_INTERVAL.text()),
                java.util.Map.entry("GENERATE_SERIES", SqlFunctionText.SERIES.text()),
                java.util.Map.entry("REGEXP_REPLACE", SqlFunctionText.REGEX_REPLACE.text()),
                java.util.Map.entry("JSONB_BUILD_OBJECT", SqlFunctionText.BUILD_JSON.text()),
                java.util.Map.entry("SPLIT_PART", SqlFunctionText.SPLIT_PART.text()));
    }

    /** PgJDBC: {@code connectTimeout} per la connessione TCP, {@code loginTimeout} per l'accesso, in secondi. */
    @Override
    public java.util.Map<String, String> connectTimeoutProperties(int seconds) {
        return java.util.Map.of("connectTimeout", String.valueOf(seconds), "loginTimeout", String.valueOf(seconds));
    }

    /** {@code geometry} e {@code geography} di PostGIS. */
    @Override
    public boolean isSpatialType(String typeName) {
        String t = typeName == null ? "" : typeName.toLowerCase(Locale.ROOT).replace("\"", "");
        return t.equals("geometry") || t.equals("geography") || t.endsWith(".geometry") || t.endsWith(".geography");
    }

    /** I tipi che {@code upper} accetta come sono: il driver dice {@code VARCHAR} anche per un enum. */
    private static final java.util.Set<String> TEXT_TYPES = java.util.Set.of("text", "varchar", "bpchar", "name",
            "citext");

    /** Le colonne non testuali, anche gli enum, si cercano come testo: ogni tipo di PostgreSQL si converte. */
    @Override
    public Optional<String> searchableText(ColumnDef column) {
        if (DatabasePlugin.binaryType(column.jdbcType()) || isSpatialType(column.typeName())) {
            return Optional.empty();
        }
        String name = quoteIdentifier(column.name());
        return Optional.of(TEXT_TYPES.contains(column.typeName()) ? name : "CAST(" + name + " AS text)");
    }

    /** {@code ST_AsText} di PostGIS. */
    @Override
    public String spatialAsWkt(String quotedColumn) {
        return "ST_AsText(" + quotedColumn + ")";
    }

    /** {@code E'…\x0D…'}: resta un letterale senza tipo, e va bene anche in una colonna {@code json}. */
    @Override
    public String controlLiteral(String text) {
        return "E" + ControlCharacters.escaped(stringLiteral(text.replace("\\", "\\\\")), "\\x%02X"::formatted);
    }

    /**
     * In PostgreSQL {@code X'…'} è una stringa di bit: i binari ({@code bytea}) si scrivono {@code '&#92;x…'}.
     * {@code TIMESTAMP '…'} e {@code TIME '…'} ignorano lo scostamento.
     */
    @Override
    public String valueLiteral(Object value, int jdbcType) {
        if (value instanceof byte[] bytes) {
            return "'\\x" + DatabasePlugin.hex(bytes) + "'";
        }
        String zoned = DatabasePlugin.zonedLiteral(value);
        return zoned != null ? zoned : DatabasePlugin.super.valueLiteral(value, jdbcType);
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione scritta da altri

    @Override
    public List<String> urlPrefixes() {
        return List.of("jdbc:postgresql:");
    }

    /**
     * Gli schemi degli URL ({@code postgres://}, {@code postgresql://},
     * {@code postgis://} di Django, {@code pgsql://}), l'id del driver di
     * DBeaver ({@code postgres-jdbc}) e quello di DataGrip ({@code postgresql}).
     */
    @Override
    public List<String> knownNames() {
        return List.of("postgresql", "postgres", "postgis", "pgsql", "postgres-jdbc", "psql");
    }

    /** L'immagine ufficiale e le più diffuse che la estendono (PostGIS, TimescaleDB, pgvector, Supabase). */
    @Override
    public List<String> dockerImages() {
        return List.of("postgres", "bitnami/postgresql", "postgis/postgis", "timescale/timescaledb",
                "timescale/timescaledb-ha", "pgvector/pgvector", "ankane/pgvector", "supabase/postgres");
    }

    /** Il {@code servers.json} esportato da pgAdmin e il file delle password {@code ~/.pgpass}. */
    @Override
    public List<deer.client.db.ConnectionFileFormat> connectionFileFormats() {
        return List.of(new PgAdminServersFormat(id()), new PgPassFormat(id()));
    }

    // Password scaduta: PostgreSQL rifiuta una password oltre VALID UNTIL con lo
    // stesso errore di una password sbagliata (28P01) e lo stesso messaggio, per
    // non dire a chi tenta che l'utente esiste. Non si può distinguere: si
    // lasciano i predefiniti, che non riconoscono niente.

    // ------------------------------------------------------------------
    // Griglia: array con il nome di tipo «_elemento», tipi enumerati da pg_enum

    @Override
    public deer.client.db.ValueKind valueKind(int jdbcType, String typeName) {
        if (typeName != null && typeName.startsWith("_")) {
            return deer.client.db.ValueKind.ARRAY;
        }
        return DatabasePlugin.super.valueKind(jdbcType, typeName);
    }

    /** pgJDBC rappresenta entrambi gli intervalli infiniti come zero. Il testo del server conserva il segno. */
    @Override
    public boolean readsAsText(ResultSet row, int column, Object value) throws SQLException {
        if (!"org.postgresql.util.PGInterval".equals(value.getClass().getName())) {
            return false;
        }
        String text = row.getString(column);
        return "infinity".equals(text) || "-infinity".equals(text);
    }

    /** Gli elementi di un {@code box[]} sono divisi da {@code ;}: le virgole sono delle coordinate. */
    @Override
    public char arrayDelimiter(String typeName) {
        return "_box".equals(typeName) ? ';' : DatabasePlugin.super.arrayDelimiter(typeName);
    }

    /** I tipi del sistema che pgJDBC dà come {@code VARCHAR}; gli altri con quel codice sono enumerati. */
    private static final java.util.Set<String> BUILT_IN_TEXT = java.util.Set.of("text", "varchar", "bpchar", "name");

    /**
     * Un enumerato (che pgJDBC dà come {@code VARCHAR}) e un dominio, che può essere su un enumerato:
     * il server rifiuta un parametro {@code character varying} in un {@code INSERT} o in un confronto.
     */
    @Override
    public boolean untypedText(ColumnDef column) {
        return column.jdbcType() == Types.DISTINCT
                || column.jdbcType() == Types.VARCHAR && !BUILT_IN_TEXT.contains(column.typeName());
    }

    /** La query delle etichette dei tipi enumerati usati dalle colonne di una tabella. */
    static final String ENUM_VALUES_SQL = "SELECT a.attname, e.enumlabel FROM pg_catalog.pg_attribute a"
            + " JOIN pg_catalog.pg_class c ON c.oid = a.attrelid"
            + " JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
            + " JOIN pg_catalog.pg_enum e ON e.enumtypid = a.atttypid"
            + " WHERE c.relname = ? AND (? = '' OR n.nspname = ?) AND a.attnum > 0 AND NOT a.attisdropped"
            + " ORDER BY a.attnum, e.enumsortorder";

    @Override
    public java.util.Map<String, List<String>> enumValues(Connection connection, MetaNode table) throws SQLException {
        String schema = table.schema() == null ? "" : table.schema();
        java.util.Map<String, List<String>> out = new java.util.LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(ENUM_VALUES_SQL)) {
            ps.setString(1, table.name());
            ps.setString(2, schema);
            ps.setString(3, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
                }
            }
        }
        return out;
    }

    /** PostgreSQL commenta anche gli schemi, con {@code COMMENT ON SCHEMA}. */
    @Override
    public Optional<String> commentSql(MetaNode node, String comment) {
        if (node.kind() == MetaKind.SCHEMA) {
            return Optional.of("COMMENT ON SCHEMA " + quoteIdentifier(node.name()) + " IS " + stringLiteral(comment));
        }
        return DatabasePlugin.super.commentSql(node, comment);
    }

    /**
     * La lettura di pgJDBC 42.7.15: il driver apre un portale e legge
     * {@code fetchSize} righe per viaggio solo se il fetch size è maggiore di
     * 0, il risultato non è scorrevole né «holdable» e la connessione non è in
     * auto-commit o ha già una transazione aperta ({@code PgStatement.executeInternal}).
     * In auto-commit legge tutto il risultato al primo viaggio: misurato,
     * 100.000 righe da 50 caratteri sono 7 MB prima della prima pagina. Nessuna proprietà: {@code defaultRowFetchSize}
     * non cambierebbe niente in auto-commit, e il fetch size lo dà la sessione.
     */
    static final deer.client.db.FetchStrategy FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.WITHOUT_AUTOCOMMIT;
        }

        @Override
        public String toString() {
            return "FetchStrategy PostgreSQL";
        }
    };

    /**
     * Solo il PostgreSQL vero: chi usa questo plugin contro un server
     * compatibile (CockroachDB, Redshift, Greenplum, YugabyteDB) non è stato
     * provato e resta al percorso di sempre. Con
     * {@code preferQueryMode=simple} il driver non apre portali, e una
     * transazione non servirebbe a niente. Con
     * {@code idle_in_transaction_session_timeout} o {@code transaction_timeout}
     * brevi il server chiuderebbe la connessione mentre il risultato è aperto:
     * anche allora si legge come sempre.
     */
    @Override
    public boolean readsInOwnTransaction(java.sql.Connection connection) throws java.sql.SQLException {
        if (simpleQueryMode(connection)) {
            return false;
        }
        try (java.sql.Statement st = connection.createStatement();
                java.sql.ResultSet rs = st.executeQuery(READ_TRANSACTION_SETTINGS)) {
            // Su una replica mai: un conflitto di recovery fa chiudere al server (FATAL) una sessione
            // ferma in transazione, e con lei si perde lo stato di sessione. Una replica promossa a
            // sessione aperta resta sul percorso di sempre: la domanda si fa una volta sola.
            return rs.next() && isPostgres(rs.getString(1)) && longEnough(rs.getString(2), SHORTEST_IDLE_MILLIS)
                    && longEnough(rs.getString(3), SHORTEST_TRANSACTION_MILLIS) && !rs.getBoolean(4);
        } catch (java.sql.SQLException e) {
            // Un server che imita PostgreSQL senza pg_is_in_recovery: il «no» vale per la connessione,
            // invece di ripetere a ogni lettura una domanda che fallisce.
            if (UNDEFINED_FUNCTION.equals(e.getSQLState())) {
                return false;
            }
            throw e;
        }
    }

    /** Lo stato SQL di «la funzione non esiste». */
    private static final String UNDEFINED_FUNCTION = "42883";

    /** In una richiesta sola; un'impostazione che il server non ha torna nulla. */
    private static final String READ_TRANSACTION_SETTINGS = """
            SELECT version(),
              (SELECT setting FROM pg_catalog.pg_settings WHERE name = 'idle_in_transaction_session_timeout'),
              (SELECT setting FROM pg_catalog.pg_settings WHERE name = 'transaction_timeout'),
              pg_catalog.pg_is_in_recovery()
            """;
    /** Molto più dei due secondi dopo cui la sessione chiude la transazione di un risultato fermo. */
    private static final long SHORTEST_IDLE_MILLIS = 60_000;
    /** Il doppio dei cinque minuti dopo cui la sessione chiude la transazione di chi continua a scorrere. */
    private static final long SHORTEST_TRANSACTION_MILLIS = 600_000;

    /** Vero se il tempo limite, in millisecondi, è spento (0, o assente) o abbastanza lungo. */
    static boolean longEnough(String millis, long shortest) {
        if (millis == null) {
            return true;
        }
        long value = Long.parseLong(millis);
        return value == 0 || value >= shortest;
    }

    /** Lo stato che pgJDBC riceve dal server a ogni risposta: non costa un viaggio. */
    @Override
    public boolean outsideTransaction(java.sql.Connection connection) throws java.sql.SQLException {
        Object state = driverCall(connection, "org.postgresql.core.BaseConnection", "getTransactionState");
        return state instanceof Enum<?> e && e.name().equals("IDLE");
    }

    /** Lo stesso stato: {@code OPEN} o {@code FAILED}. */
    @Override
    public boolean insideTransaction(java.sql.Connection connection) throws java.sql.SQLException {
        Object state = driverCall(connection, "org.postgresql.core.BaseConnection", "getTransactionState");
        return state instanceof Enum<?> e && !e.name().equals("IDLE");
    }

    @Override
    public boolean queryMayHaveWritten(Connection connection) throws SQLException {
        if (!id().equals("postgresql") || connection.isReadOnly()
                || !insideTransaction(connection) || transactionFailed(connection)) {
            return false;
        }
        // Anche SELECT FOR UPDATE prende un XID. Una scrittura lascia inoltre
        // un lock di relazione più forte di RowShare. Il savepoint protegge
        // il lavoro dell'utente se il controllo fallisce.
        var checkpoint = connection.setSavepoint();
        try (var statement = connection.createStatement();
                var result = statement.executeQuery("""
                        SELECT CASE WHEN pg_catalog.txid_current_if_assigned() IS NULL THEN false
                            ELSE EXISTS (
                                SELECT 1 FROM pg_catalog.pg_locks
                                WHERE pid = pg_catalog.pg_backend_pid() AND granted
                                    AND locktype = 'relation'
                                    AND mode NOT IN ('AccessShareLock', 'RowShareLock')
                            ) END
                        """)) {
            return result.next() && result.getBoolean(1);
        } catch (SQLException e) {
            connection.rollback(checkpoint);
            if (UNDEFINED_FUNCTION.equals(e.getSQLState()) || "42P01".equals(e.getSQLState())) {
                return false;
            }
            throw e;
        } finally {
            connection.releaseSavepoint(checkpoint);
        }
    }

    /** pgjdbc apre la transazione alla prima istruzione solo se il server è ancora fuori. */
    @Override
    public void adoptTransaction(java.sql.Connection connection) throws java.sql.SQLException {
        if (insideTransaction(connection)) {
            connection.setAutoCommit(false);
        }
    }

    /** Lo stesso stato: {@code FAILED} da un errore fino al {@code ROLLBACK}, anche a un savepoint. */
    @Override
    public boolean transactionFailed(java.sql.Connection connection) throws java.sql.SQLException {
        Object state = driverCall(connection, "org.postgresql.core.BaseConnection", "getTransactionState");
        return state instanceof Enum<?> e && e.name().equals("FAILED");
    }

    /** Lo stato SQL di «la transazione è fallita, comandi ignorati fino alla sua fine». */
    private static final String IN_FAILED_TRANSACTION = "25P02";

    @Override
    public boolean refusedInFailedTransaction(java.sql.SQLException error) {
        return IN_FAILED_TRANSACTION.equals(error.getSQLState());
    }

    @Override
    public boolean checksQueryChanges() {
        return id().equals("postgresql");
    }

    @Override
    public Optional<Boolean> uncommittedChanges(java.sql.Connection connection) throws java.sql.SQLException {
        if (!checksQueryChanges()) {
            return Optional.empty();
        }
        // Una scrittura assegna un ID alla transazione. Anche un lock di riga può assegnarlo:
        // in quel caso conservare la transazione è più prudente che confermarla.
        try (var statement = connection.createStatement();
                var result = statement.executeQuery("SELECT pg_catalog.pg_current_xact_id_if_assigned() IS NOT NULL")) {
            return result.next() ? Optional.of(result.getBoolean(1)) : Optional.empty();
        }
    }

    /**
     * Le colonne della tabella, e niente se il nome è una vista, una tabella
     * esterna, ha regole di riga o ha figlie che non sono tabelle.
     */
    private static final String PLAIN_TABLE_COLUMNS = """
            SELECT a.attname
            FROM pg_catalog.pg_class c
            JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid AND NOT a.attisdropped
            WHERE c.oid = pg_catalog.to_regclass(?)
              AND c.relkind IN ('r', 'p', 'm') AND NOT c.relrowsecurity
              AND NOT EXISTS (
                WITH RECURSIVE figlie (oid) AS (
                  SELECT i.inhrelid FROM pg_catalog.pg_inherits i WHERE i.inhparent = c.oid
                  UNION
                  SELECT i.inhrelid FROM pg_catalog.pg_inherits i JOIN figlie f ON i.inhparent = f.oid)
                SELECT 1 FROM figlie f JOIN pg_catalog.pg_class k ON k.oid = f.oid
                WHERE k.relkind NOT IN ('r', 'p'))
            """;

    /** Quanto si aspetta il controllo: un piano si fa in millisecondi, un DDL che blocca la tabella no. */
    private static final int CHECK_TIMEOUT_SECONDS = 2;
    private static final java.util.regex.Pattern GATHER =
            java.util.regex.Pattern.compile("\"Node Type\"\\s*:\\s*\"Gather");
    private static final java.util.regex.Pattern PLAN_ROWS =
            java.util.regex.Pattern.compile("\"Plan Rows\"\\s*:\\s*([0-9]+)");
    private static final java.util.regex.Pattern PLAN_WIDTH =
            java.util.regex.Pattern.compile("\"Plan Width\"\\s*:\\s*([0-9]+)");
    /**
     * Sotto questa stima (righe per larghezza del nodo in cima al piano) il
     * risultato si legge come sempre. A blocchi si pagano viaggi in più: con la
     * latenza un risultato di pochi MiB arriva più tardi, sia la prima pagina
     * sia letto tutto. Il guadagno c'è quando portare tutto costa molto più di
     * quei viaggi. La soglia è una scelta, non una taratura: il punto di
     * pareggio dipende da rete e server.
     */
    static final long BLOCKS_FROM_BYTES = 32L * 1024 * 1024;

    /**
     * Il catalogo e {@code EXPLAIN}, senza {@code ANALYZE}, in una richiesta
     * sola: un viaggio al server, e l'istruzione non si esegue. In auto-commit
     * un errore non lascia transazioni aperte.
     */
    @Override
    public boolean readsInBlocks(java.sql.Connection connection, String sql, String table,
            java.util.List<String> columns, int pageSize, java.util.function.Consumer<java.sql.Statement> running)
            throws java.sql.SQLException {
        String explain = explainOf(sql);
        if (explain == null) {
            return false;
        }
        try (java.sql.PreparedStatement ps = connection.prepareStatement(PLAIN_TABLE_COLUMNS + ";\n" + explain)) {
            ps.setQueryTimeout(CHECK_TIMEOUT_SECONDS);
            ps.setString(1, table);
            running.accept(ps);
            ps.execute();
            java.util.Set<String> found = new java.util.HashSet<>();
            try (java.sql.ResultSet rs = ps.getResultSet()) {
                while (rs.next()) {
                    found.add(rs.getString(1));
                }
            }
            if (found.isEmpty() || !found.containsAll(columns) || !ps.getMoreResults()) {
                return false;
            }
            try (java.sql.ResultSet rs = ps.getResultSet()) {
                return rs.next() && worthReadingInBlocks(rs.getString(1), pageSize);
            }
        }
    }

    /**
     * L'{@code EXPLAIN} dell'istruzione, o {@code null} nel dubbio: con un
     * punto e virgola che non è l'ultimo o una barra rovesciata il driver
     * potrebbe vedere due istruzioni, e la seconda si eseguirebbe.
     */
    static String explainOf(String sql) {
        String one = sql.strip();
        if (one.endsWith(";")) {
            one = one.substring(0, one.length() - 1);
        }
        return one.indexOf(';') >= 0 || one.indexOf('\\') >= 0 ? null : "EXPLAIN (FORMAT JSON) " + one;
    }

    /**
     * Falso se il piano è parallelo (a blocchi il server non lo userebbe), se
     * il server stima che il risultato stia in una pagina o se è piccolo
     * ({@link #BLOCKS_FROM_BYTES}).
     */
    static boolean worthReadingInBlocks(String plan, int pageSize) {
        if (plan == null || GATHER.matcher(plan).find()) {
            return false;
        }
        // La prima stima è quella del nodo in cima, cioè del risultato.
        java.util.regex.Matcher rows = PLAN_ROWS.matcher(plan);
        java.util.regex.Matcher width = PLAN_WIDTH.matcher(plan);
        if (!rows.find() || !width.find()) {
            return false;
        }
        double count = Double.parseDouble(rows.group(1));
        return count > pageSize && count * Double.parseDouble(width.group(1)) >= BLOCKS_FROM_BYTES;
    }

    /** {@code Statement.cancel} di pgJDBC non fa niente mentre si leggono le righe di un portale. */
    @Override
    public void interruptRead(java.sql.Connection connection, java.sql.Statement statement)
            throws java.sql.SQLException {
        driverCall(connection, "org.postgresql.PGConnection", "cancelQuery");
    }

    /** PgBouncer in modalità {@code statement} chiude la connessione con questo messaggio. */
    @Override
    public boolean refusedReadTransaction(java.sql.SQLException error) {
        String message = error.getMessage();
        return message != null && message.contains("transaction blocks not allowed");
    }

    /** Chiama un metodo del driver, o rende {@code null} se la connessione non è di pgJDBC. */
    private static Object driverCall(java.sql.Connection connection, String typeName, String method)
            throws java.sql.SQLException {
        try {
            Class<?> type = Class.forName(typeName, false, connection.getClass().getClassLoader());
            if (!connection.isWrapperFor(type)) {
                return null;
            }
            return type.getMethod(method).invoke(connection.unwrap(type));
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause() instanceof java.sql.SQLException sql ? sql : new java.sql.SQLException(e.getCause());
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /** Il driver si scarica a parte: la modalità si chiede senza compilare contro le sue classi. */
    private static boolean simpleQueryMode(java.sql.Connection connection) throws java.sql.SQLException {
        try {
            Class<?> type = Class.forName("org.postgresql.PGConnection", false, connection.getClass().getClassLoader());
            if (!connection.isWrapperFor(type)) {
                return false;
            }
            Object mode = type.getMethod("getPreferQueryMode").invoke(connection.unwrap(type));
            return mode instanceof Enum<?> e && e.name().equals("SIMPLE");
        } catch (ReflectiveOperationException e) {
            // Un altro driver: non si sa come legge, ma la transazione in più non cambia il risultato.
            return false;
        }
    }

    /** Vero se la risposta di {@code version()} è di PostgreSQL e non di un server che lo imita. */
    static boolean isPostgres(String version) {
        return version != null && version.startsWith("PostgreSQL ") && !version.contains("Redshift")
                && !version.contains("Greenplum") && !version.contains("-YB-") && !version.contains("Cockroach");
    }

    /**
     * Una pagina più una riga al primo viaggio, poi viaggi che raddoppiano:
     * pgJDBC li rispetta solo dentro una transazione (sotto).
     */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return FETCH;
    }

    @Override
    public String lockedQuery(String select) {
        return select + "\nFOR UPDATE";
    }

    @Override
    public String catalogStamp(java.sql.Connection connection, String catalog, String schema)
            throws java.sql.SQLException {
        try (var statement = connection.prepareStatement("""
                select count(*) || ':' || coalesce(sum(x), 0) from (
                  select c.xmin::text::bigint as x from pg_catalog.pg_class c
                    join pg_catalog.pg_namespace n on n.oid = c.relnamespace where n.nspname = ?
                  union all select a.xmin::text::bigint from pg_catalog.pg_attribute a
                    join pg_catalog.pg_class c on c.oid = a.attrelid
                    join pg_catalog.pg_namespace n on n.oid = c.relnamespace where n.nspname = ?
                  union all select k.xmin::text::bigint from pg_catalog.pg_constraint k
                    join pg_catalog.pg_namespace n on n.oid = k.connamespace where n.nspname = ?
                  union all select p.xmin::text::bigint from pg_catalog.pg_proc p
                    join pg_catalog.pg_namespace n on n.oid = p.pronamespace where n.nspname = ?
                ) t""")) {
            for (int i = 1; i <= 4; i++) {
                statement.setString(i, schema);
            }
            try (var rows = statement.executeQuery()) {
                return rows.next() ? String.valueOf(rows.getString(1)) : "";
            }
        }
    }

    @Override
    public java.util.Optional<String> sourceTemplate(deer.client.db.MetaKind kind, String schema, String name,
            String table) {
        String n = inSchema(schema, name);
        return java.util.Optional.ofNullable(switch (kind) {
            case PROCEDURE -> "CREATE PROCEDURE " + n + "(p_id integer)\nLANGUAGE plpgsql\nAS $$\nBEGIN\n"
                    + "    NULL;\nEND\n$$;\n";
            case FUNCTION -> "CREATE FUNCTION " + n + "(p_id integer)\nRETURNS integer\nLANGUAGE plpgsql\nAS $$\n"
                    + "BEGIN\n    RETURN p_id;\nEND\n$$;\n";
            default -> null;
        });
    }

    @Override
    public java.util.Set<String> sourcesWithout(Connection connection, String word) throws SQLException {
        java.util.Set<String> out = new java.util.HashSet<>();
        try (var statement = connection.prepareStatement("""
                SELECT n.nspname, p.proname
                FROM pg_catalog.pg_proc p
                JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
                WHERE p.prokind IN ('f', 'p') AND n.nspname NOT IN ('pg_catalog', 'information_schema')
                GROUP BY n.nspname, p.proname
                HAVING bool_and(lower(pg_catalog.pg_get_functiondef(p.oid)) NOT LIKE lower(?))
                """)) {
            statement.setString(1, "%" + word + "%");
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    out.add(DatabasePlugin.sourceKey(MetaKind.PROCEDURE, rows.getString(1), rows.getString(2)));
                    out.add(DatabasePlugin.sourceKey(MetaKind.FUNCTION, rows.getString(1), rows.getString(2)));
                }
            }
        }
        return out;
    }
    @Override
    public java.util.Optional<String> createIfMissing(MetaNode node, String ddl) {
        String name = stringLiteral(qualified(node));
        String by = "n.nspname = " + stringLiteral(node.schema()) + " AND ";
        String missing = switch (node.kind()) {
            case TABLE, VIEW, MATERIALIZED_VIEW, SEQUENCE -> "to_regclass(" + name + ") IS NULL";
            case TYPE -> "to_regtype(" + name + ") IS NULL";
            case FUNCTION, PROCEDURE -> "NOT EXISTS (SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid = "
                    + "p.pronamespace WHERE " + by + "p.proname = " + stringLiteral(node.name()) + ")";
            case TRIGGER -> "NOT EXISTS (SELECT 1 FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid JOIN "
                    + "pg_namespace n ON n.oid = c.relnamespace WHERE " + by + "t.tgname = "
                    + stringLiteral(node.name()) + ")";
            default -> null;
        };
        if (missing == null) {
            return java.util.Optional.empty();
        }
        StringBuilder out = new StringBuilder("DO $se_manca$\nBEGIN\n  IF " + missing + " THEN\n");
        for (String statement : deer.client.db.IfMissing.statements(flavor(), ddl)) {
            out.append("    EXECUTE $istruzione$").append(statement).append("$istruzione$;\n");
        }
        return java.util.Optional.of(out.append("  END IF;\nEND\n$se_manca$;\n").toString());
    }

    @Override
    public java.util.List<deer.client.db.AdminScript> adminScripts() {
        return java.util.List.of(
                new deer.client.db.AdminScript("sessions", 1, "pg_read_all_stats",
                        "SELECT pid, usename, datname, state, client_addr, application_name, query_start FROM pg_stat_activity ORDER BY query_start"),
                new deer.client.db.AdminScript("blocking", 1, "pg_read_all_stats",
                        "SELECT pid, pg_blocking_pids(pid) AS blocked_by, wait_event, state FROM pg_stat_activity WHERE cardinality(pg_blocking_pids(pid)) > 0"),
                new deer.client.db.AdminScript("sizes", 1, "CONNECT",
                        "SELECT datname, pg_size_pretty(pg_database_size(datname)) AS size FROM pg_database WHERE NOT datistemplate ORDER BY pg_database_size(datname) DESC"));
    }


    @Override
    public boolean beginSnapshot(Connection connection) throws SQLException {
        connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        connection.setAutoCommit(false);
        return true;
    }

    @Override
    public java.util.Optional<String> fingerprintSql(MetaNode table, java.util.List<String> columns, String filter) {
        String cols = String.join(", ", columns.stream().map(this::quoteIdentifier).toList());
        return java.util.Optional.of("SELECT COUNT(*), COALESCE(SUM(('x' || substr(md5(ROW(deer_rows.*)::text), 1, 15))::bit(60)"
                + "::bigint), 0) FROM (SELECT " + cols + " FROM " + qualified(table)
                + (filter.isEmpty() ? "" : " WHERE (" + filter + "\n)") + ") deer_rows");
    }
    @Override
    public List<String> routineGrants(Connection connection, MetaNode routine) throws SQLException {
        // Ogni sovraccarico ha i suoi permessi, con la sua firma.
        try (PreparedStatement ps = connection.prepareStatement("SELECT CASE p.prokind WHEN 'p' THEN 'PROCEDURE' "
                + "ELSE 'FUNCTION' END, pg_catalog.pg_get_function_identity_arguments(p.oid), "
                + "CASE WHEN a.grantee = 0 THEN 'PUBLIC' ELSE pg_catalog.quote_ident("
                + "pg_catalog.pg_get_userbyid(a.grantee)) END, a.is_grantable FROM pg_catalog.pg_proc p "
                + "JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace CROSS JOIN LATERAL "
                + "pg_catalog.aclexplode(p.proacl) a WHERE n.nspname = ? AND p.proname = ? "
                + "AND a.grantee <> p.proowner ORDER BY 2, 3")) {
            ps.setString(1, routine.schema());
            ps.setString(2, routine.name());
            List<String> out = new java.util.ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add("GRANT EXECUTE ON " + rs.getString(1) + " " + qualified(routine) + "(" + rs.getString(2)
                            + ") TO " + rs.getString(3) + (rs.getBoolean(4) ? " WITH GRANT OPTION" : "") + ";");
                }
            }
            return out;
        }
    }

    @Override
    public java.util.List<deer.client.db.VersionTarget> targetVersions() {
        return java.util.List.of(
                new deer.client.db.VersionTarget("9.6", 9, 6),
                new deer.client.db.VersionTarget("10", 10, 0),
                new deer.client.db.VersionTarget("11", 11, 0),
                new deer.client.db.VersionTarget("12", 12, 0),
                new deer.client.db.VersionTarget("13", 13, 0),
                new deer.client.db.VersionTarget("14", 14, 0),
                new deer.client.db.VersionTarget("15", 15, 0),
                new deer.client.db.VersionTarget("16", 16, 0),
                new deer.client.db.VersionTarget("17", 17, 0));
    }

    @Override
    public java.util.List<deer.client.db.VersionFeature> versionFeatures() {
        return java.util.List.of(
                new deer.client.db.VersionFeature("IDENTITY",
                        "\\bAS\\s+IDENTITY\\b", new deer.client.db.VersionTarget("10", 10, 0)),
                new deer.client.db.VersionFeature("PARTITION BY",
                        "\\bPARTITION\\s+(?:BY\\s+(?:RANGE|LIST|HASH)|OF)\\b", new deer.client.db.VersionTarget("10", 10, 0)),
                new deer.client.db.VersionFeature("PROCEDURE",
                        "\\bCREATE\\s+(?:OR\\s+REPLACE\\s+)?PROCEDURE\\b", new deer.client.db.VersionTarget("11", 11, 0)),
                new deer.client.db.VersionFeature("INCLUDE",
                        "\\bINCLUDE\\s*\\(", new deer.client.db.VersionTarget("11", 11, 0)),
                new deer.client.db.VersionFeature("GENERATED ... STORED",
                        "\\)\\s*STORED\\b", new deer.client.db.VersionTarget("12", 12, 0)),
                new deer.client.db.VersionFeature("gen_random_uuid()",
                        "\\bgen_random_uuid\\s*\\(", new deer.client.db.VersionTarget("13", 13, 0)),
                new deer.client.db.VersionFeature("multirange",
                        "\\b\\w*multirange\\b", new deer.client.db.VersionTarget("14", 14, 0)),
                new deer.client.db.VersionFeature("NULLS NOT DISTINCT",
                        "\\bNULLS\\s+NOT\\s+DISTINCT\\b", new deer.client.db.VersionTarget("15", 15, 0)),
                new deer.client.db.VersionFeature("security_invoker",
                        "\\bsecurity_invoker\\b", new deer.client.db.VersionTarget("15", 15, 0)));
    }

    @Override
    public java.util.List<String> spaceClauses() {
        return java.util.List.of(
                "\\bWITH\\s*\\(\\s*(?:(?:toast\\.)?(?:fillfactor|parallel_workers|autovacuum\\w*)\\s*=\\s*[\\w._-]+\\s*,?\\s*)+\\)");
    }

    @Override
    public java.util.Optional<deer.client.db.DatabaseCopy> databaseCopy() {
        return java.util.Optional.of(new PostgresDatabaseCopy());
    }
}
