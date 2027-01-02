package deer.client.driver.oracle;

import deer.client.db.SessionSetting;
import deer.client.db.ScriptDialect;
import deer.client.db.ControlCharacters;
import deer.client.db.DbText;
import deer.client.db.SqlFunctionText;
import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.DdlWriter;
import deer.client.db.DriverSource;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.IndexRows;
import deer.client.db.JdbcMetadata;
import deer.client.db.MavenArtifact;
import deer.client.db.JdbcObjects;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.ServerMessage;
import deer.client.db.TableInfo;
import deer.client.sql.SqlFlavor;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Oracle Database con il driver thin. Il driver è sotto la licenza Oracle
 * Free Use Terms and Conditions e non viene distribuito: si scarica da Maven
 * Central quando l'utente lo chiede, dopo aver visto la licenza.
 *
 * <p>Tre modi di indicare il database: service name ({@code host:porta/servizio},
 * il predefinito), SID (proprietà {@code deer.oracle.sid=true}) oppure un URL
 * scritto a mano, per TNS alias e wallet ({@code jdbc:oracle:thin:@alias?TNS_ADMIN=...}).
 */
public final class OraclePlugin implements DatabasePlugin {
    @Override
    public java.util.Optional<deer.client.db.Routines> routines() {
        return java.util.Optional.of(new OracleRoutines(this));
    }

    /** Proprietà del profilo che fa usare il SID al posto del service name. */
    public static final String SID_PROPERTY = "deer.oracle.sid";

    /** ORA-31608: l'oggetto non ha oggetti dipendenti del tipo chiesto. */
    private static final int NO_DEPENDENT_OBJECTS = 31608;
    private static final int NO_SUCH_TABLE = 942;
    private static final int NO_PRIVILEGE = 1031;

    static final MavenArtifact OJDBC = new MavenArtifact("com.oracle.database.jdbc", "ojdbc17", "23.26.4.0.0",
            "2ba32dbf0a3a51f5690416c1225f26a5f9c190589bf9a23c8c1b54b9aaef167e", 8_830_049L,
            "Oracle Free Use Terms and Conditions (FUTC)",
            "https://www.oracle.com/downloads/licenses/oracle-free-license.html");

    /** {@code OracleTypes.TIMESTAMPTZ} e {@code OracleTypes.TIMESTAMPLTZ}. */
    private static final int TIMESTAMPTZ = -101;
    private static final int TIMESTAMPLTZ = -102;

    private static final Set<String> SYSTEM_SCHEMAS = Set.of("ANONYMOUS", "APPQOSSYS", "AUDSYS", "CTXSYS",
            "DBSFWUSER", "DBSNMP", "DIP", "DVF", "DVSYS", "GGSYS", "GSMADMIN_INTERNAL", "GSMCATUSER", "GSMUSER",
            "LBACSYS", "MDDATA", "MDSYS", "OJVMSYS", "OLAPSYS", "ORACLE_OCM", "ORDDATA", "ORDPLUGINS", "ORDSYS",
            "OUTLN", "REMOTE_SCHEDULER_AGENT", "SI_INFORMTN_SCHEMA", "SYS", "SYS$UMF", "SYSBACKUP", "SYSDG", "SYSKM",
            "SYSRAC", "SYSTEM", "WMSYS", "XDB", "XS$NULL", "PDBADMIN", "GSMROOTUSER", "DGPDB_INT", "VECSYS",
            "OPS$ORACLE", "BAASSYS", "GRAPH$METADATA", "GRAPH$PROTOTYPE");

    @Override
    public boolean startupDmlInTransaction() {
        return true;
    }

    /** ORA-12838 e ORA-12839: dopo un INSERT diretto o parallelo la tabella si rilegge solo a conferma avvenuta. */
    @Override
    public boolean startupRefusedInTransaction(SQLException error) {
        return error.getErrorCode() == 12838 || error.getErrorCode() == 12839;
    }

    @Override
    public java.util.Optional<deer.client.db.admin.SizeSource> sizeEstimates() {
        return java.util.Optional.of(new OracleSizes());
    }

    @Override
    public String id() {
        return "oracle";
    }

    @Override
    public String displayName() {
        return "Oracle Database";
    }

    /** In ordine crescente i {@code NULL} vengono in fondo. */
    @Override
    public boolean ascendingNullsLast() {
        return true;
    }

    @Override
    public int defaultPort() {
        return 1521;
    }

    @Override
    public boolean fileBased() {
        return false;
    }

    @Override
    public deer.client.sql.IdentifierCase identifierCase() {
        return deer.client.sql.IdentifierCase.UPPER;
    }

    /** Il nome dell'indice porta lo schema della tabella: senza, l'indice nascerebbe in quello di chi è connesso. */
    @Override
    public String createIndexSql(MetaNode table, deer.client.db.IndexDef index) {
        String sql = DatabasePlugin.super.createIndexSql(table, index);
        String name = "INDEX " + quoteIdentifier(index.name()) + " ON ";
        return table.schema() == null || table.schema().isEmpty() ? sql : sql.replaceFirst(
                java.util.regex.Pattern.quote(name), java.util.regex.Matcher.quoteReplacement(
                        "INDEX " + quoteIdentifier(table.schema()) + "." + quoteIdentifier(index.name()) + " ON "));
    }

    @Override
    public boolean describesWithoutRunning() {
        return true;
    }

    /** Da {@code V$MYSTAT}: serve il permesso di leggerla, e la CPU è in centesimi di secondo. */
    @Override
    public Optional<deer.client.db.SessionWork> sessionWork(java.sql.Connection connection) {
        try (java.sql.Statement st = connection.createStatement();
                java.sql.ResultSet rs = st.executeQuery("SELECT SUM(CASE WHEN n.name = 'CPU used by this session' "
                        + "THEN s.value END) * 10, SUM(CASE WHEN n.name = 'session logical reads' THEN s.value END) "
                        + "FROM v$mystat s JOIN v$statname n ON n.statistic# = s.statistic# "
                        + "WHERE n.name IN ('CPU used by this session', 'session logical reads')")) {
            return rs.next() ? Optional.of(new deer.client.db.SessionWork(rs.getLong(1), rs.getLong(2)))
                    : Optional.empty();
        } catch (java.sql.SQLException e) {
            return Optional.empty();
        }
    }

    @Override
    public java.util.Optional<deer.client.sql.review.CodeLanguage> codeLanguage() {
        return java.util.Optional.of(new PlsqlLanguage());
    }

    @Override
    public SqlFlavor flavor() {
        return SqlFlavor.ORACLE;
    }

    @Override
    public ScriptDialect scriptDialect() {
        return new ScriptDialect(ScriptDialect.Style.SQLPLUS, Set.of("@", "@@", "START", "DEFINE", "UNDEFINE",
                "ACCEPT", "PROMPT", "SET", "SPOOL", "EXECUTE", "DESCRIBE", "SHOW", "WHENEVER", "REMARK", "CONNECT",
                "EXIT", "QUIT", "VARIABLE", "PRINT"));
    }

    @Override
    public Optional<String> describeQuery(String name) {
        String[] parts = ownerAndName(name);
        return Optional.of("SELECT column_name AS \"Name\", nullable AS \"Null\", data_type || CASE "
                + "WHEN data_type LIKE '%CHAR%' THEN '(' || char_length || ')' "
                + "WHEN data_type = 'NUMBER' AND data_precision IS NOT NULL THEN '(' || data_precision || ',' "
                + "|| data_scale || ')' END AS \"Type\" FROM all_tab_columns WHERE owner = " + parts[0]
                + " AND table_name = " + parts[1] + " ORDER BY column_id");
    }

    @Override
    public Optional<String> compileErrorsQuery(String type, String name) {
        String[] parts = ownerAndName(name);
        return Optional.of("SELECT line AS \"Line\", position AS \"Col\", text AS \"Error\" FROM all_errors "
                + "WHERE owner = " + parts[0] + " AND name = " + parts[1] + " AND type = " + stringLiteral(type)
                + " ORDER BY sequence");
    }

    /** Proprietario e nome come espressioni SQL: senza virgolette il nome è maiuscolo. */
    private String[] ownerAndName(String written) {
        int dot = written.indexOf('.');
        String owner = dot < 0 ? null : written.substring(0, dot);
        String name = dot < 0 ? written : written.substring(dot + 1);
        return new String[] {
            owner == null ? "SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')" : stringLiteral(folded(owner)),
            stringLiteral(folded(name))};
    }

    private static String folded(String identifier) {
        return identifier.length() > 1 && identifier.startsWith("\"") && identifier.endsWith("\"")
                ? identifier.substring(1, identifier.length() - 1)
                : identifier.toUpperCase(Locale.ROOT);
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Download(OJDBC, "oracle.jdbc.OracleDriver");
    }

    @Override
    public String jdbcUrl(ConnectionProfile profile) {
        if (!profile.customUrl().isEmpty()) {
            return profile.customUrl();
        }
        String host = profile.host().isEmpty() ? "localhost" : profile.host();
        int port = profile.port() == 0 ? defaultPort() : profile.port();
        if (Boolean.parseBoolean(profile.properties().getOrDefault(SID_PROPERTY, "false"))) {
            return "jdbc:oracle:thin:@" + host + ":" + port + ":" + profile.database();
        }
        return "jdbc:oracle:thin:@//" + host + ":" + port + "/" + profile.database();
    }

    @Override
    public boolean usesWalletPassword(ConnectionProfile profile) {
        return profile.properties().getOrDefault("javax.net.ssl.keyStore", "").endsWith("ewallet.p12");
    }

    @Override
    public Map<String, String> walletProperties(char[] password) {
        String secret = new String(password);
        return Map.of("javax.net.ssl.keyStorePassword", secret, "javax.net.ssl.trustStorePassword", secret);
    }

    @Override
    public java.util.Properties connectionProperties(ConnectionProfile profile, char[] password) {
        java.util.Properties props = DatabasePlugin.super.connectionProperties(profile, password);
        props.remove(SID_PROPERTY);
        props.putIfAbsent("v$session.program", "Deer Client");
        // Una colonna JSON si legge come testo: senza, il driver rifiuta getObject (ORA-18722).
        props.putIfAbsent("oracle.jdbc.jsonDefaultGetObjectType", "java.lang.String");
        return props;
    }

    /**
     * Sulla connessione del catalogo il driver legge le colonne LONG con il
     * fetch size, come le altre. {@code getColumns} ha una colonna LONG
     * ({@code DATA_DEFAULT}, il valore predefinito), e senza questa proprietà
     * il driver la legge una riga per viaggio: il modello di uno schema con
     * 10.000 tabelle e 40.000 colonne costava 40.089 viaggi, 866 s con 20 ms di
     * andata e ritorno (misurato con ojdbc17 23.26.4 e Oracle Free 23).
     * Solo qui: una tabella dell'utente con valori LONG grandi, letta a
     * blocchi, terrebbe in memoria un blocco intero.
     *
     * <p>Le letture del catalogo prendono poi 1.000 righe per viaggio invece
     * di 10 ({@code defaultRowPrefetch}): con 10.000 tabelle la lista del
     * navigator passa da 44 a 12 viaggi, le colonne dello schema da 113 a 11,
     * le chiavi primarie da 43 a 11 (contatore di Oracle «SQL*Net roundtrips»).
     */
    @Override
    public Map<String, String> catalogConnectionProperties() {
        return Map.of("oracle.jdbc.useFetchSizeWithLongColumn", "true", "defaultRowPrefetch", "1000");
    }

    @Override
    public boolean isImplicitName(String name) {
        String s = name.toUpperCase(Locale.ROOT);
        return java.util.Set.of("DUAL", "ROWNUM", "ROWID", "LEVEL", "SYSDATE", "SYSTIMESTAMP", "UID", "ORA_ROWSCN",
                "CONNECT_BY_ISLEAF", "CONNECT_BY_ISCYCLE", "NEXTVAL", "CURRVAL", "SQLCODE", "SQLERRM").contains(s)
                || s.startsWith("USER_") || s.startsWith("ALL_") || s.startsWith("DBA_") || s.startsWith("V$")
                || s.startsWith("GV$") || s.startsWith("NLS_");
    }

    @Override
    public boolean isSystemSchema(String schema) {
        String s = schema.toUpperCase(Locale.ROOT);
        return SYSTEM_SCHEMAS.contains(s) || s.startsWith("APEX_") || s.startsWith("FLOWS_");
    }

    /** Le procedure di un package arrivano dal driver con il package come catalogo: stanno nel suo sorgente. */
    @Override
    public boolean hasOwnSource(MetaNode node) {
        return node.kind() != MetaKind.PROCEDURE && node.kind() != MetaKind.FUNCTION
                || node.catalog() == null || node.catalog().isEmpty();
    }

    @Override
    public java.util.Map<String, deer.client.db.ObjectState> objectStates(Connection connection, String container)
            throws SQLException {
        return deer.client.db.ObjectState.read(connection, "SELECT object_name, CASE WHEN status = 'VALID' THEN 0 "
                + "ELSE 1 END, last_ddl_time FROM all_objects WHERE owner = ?", container);
    }

    @Override
    public List<ObjectFolder> extraFolders() {
        return List.of(
                new ObjectFolder(MetaKind.PACKAGE, DbText.PACKAGES.text(),
                        "SELECT object_name, status FROM all_objects WHERE owner = ? AND object_type = 'PACKAGE' ORDER BY 1"),
                new ObjectFolder(MetaKind.SEQUENCE, DbText.SEQUENCES.text(),
                        "SELECT sequence_name, 'incremento ' || increment_by FROM all_sequences WHERE sequence_owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.TRIGGER, DbText.TRIGGERS.text(),
                        "SELECT trigger_name, table_name FROM all_triggers WHERE owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.SYNONYM, DbText.SYNONYMS.text(),
                        "SELECT synonym_name, table_owner || '.' || table_name FROM all_synonyms WHERE owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.MATERIALIZED_VIEW, DbText.MATERIALIZED_VIEWS.text(),
                        "SELECT mview_name, refresh_mode || ' · ' || NVL(TO_CHAR(last_refresh_date, "
                                + "'YYYY-MM-DD HH24:MI:SS'), '—') || ' · ' || LOWER(staleness) FROM all_mviews "
                                + "WHERE owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.JOB, DbText.JOBS.text(),
                        "SELECT job_name, LOWER(state) FROM all_scheduler_jobs WHERE owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.DB_LINK, DbText.DB_LINKS.text(),
                        "SELECT db_link, username FROM all_db_links WHERE owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.LIBRARY, DbText.LIBRARIES.text(),
                        "SELECT library_name, NULL FROM all_libraries WHERE owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.OPERATOR, DbText.OPERATORS.text(),
                        "SELECT operator_name, NULL FROM all_operators WHERE owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.INDEXTYPE, DbText.INDEXTYPES.text(),
                        "SELECT indextype_name, NULL FROM all_indextypes WHERE owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.CLUSTER, DbText.CLUSTERS.text(),
                        "SELECT cluster_name, NULL FROM all_clusters WHERE owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.DIMENSION, DbText.DIMENSIONS.text(),
                        "SELECT dimension_name, NULL FROM all_dimensions WHERE owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.APP_CONTEXT, DbText.CONTEXTS.text(),
                        "SELECT namespace, package FROM dba_context WHERE schema = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.JAVA_SOURCE, DbText.JAVA_SOURCES.text(),
                        "SELECT object_name, LOWER(status) FROM all_objects WHERE owner = ? AND object_type = 'JAVA SOURCE' ORDER BY 1"),
                new ObjectFolder(MetaKind.JAVA_CLASS, DbText.JAVA_CLASSES.text(),
                        "SELECT object_name, LOWER(status) FROM all_objects WHERE owner = ? AND object_type = 'JAVA CLASS' ORDER BY 1"),
                new ObjectFolder(MetaKind.JAVA_RESOURCE, DbText.JAVA_RESOURCES.text(),
                        "SELECT object_name, LOWER(status) FROM all_objects WHERE owner = ? AND object_type = 'JAVA RESOURCE' ORDER BY 1"),
                new ObjectFolder(MetaKind.QUEUE, DbText.QUEUES.text(),
                        "SELECT name, LOWER(queue_type) FROM all_queues WHERE owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.TYPE, DbText.TYPES.text(),
                        "SELECT object_name, LOWER(status) FROM all_objects WHERE owner = ? AND object_type = 'TYPE' "
                                + "AND object_name NOT LIKE 'SYS\\_%' ESCAPE '\\' ORDER BY 1"),
                new ObjectFolder(MetaKind.MVIEW_LOG, DbText.MVIEW_LOGS.text(),
                        "SELECT master, log_table FROM all_mview_logs WHERE log_owner = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.REFRESH_GROUP, DbText.REFRESH_GROUPS.text(),
                        "SELECT rname, interval FROM all_refresh WHERE rowner = ? ORDER BY 1"));
    }

    /** Utenti e ruoli, privilegi, statistiche, partizioni, job, database link, code e V$SQL. */
    @Override
    public java.util.Optional<deer.client.db.Recovery> recovery() {
        return java.util.Optional.of(new OracleRecovery());
    }

    @Override
    public String composedText(Object value) {
        return OracleComposite.text(value);
    }

    @Override
    public java.util.List<deer.client.db.catalog.ServerCatalogs> catalogs() {
        return java.util.List.of(new OracleExternalData());
    }

    @Override
    public deer.client.db.admin.AdminDialect admin() {
        return new OracleAdmin(this);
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

    /**
     * Una chiave di testo no, se non si sa come la sessione ordina il testo.
     * Il driver imposta la lingua della sessione da quella della JVM: con
     * l'italiano {@code NLS_SORT} diventa {@code WEST_EUROPEAN} e
     * l'{@code ORDER BY} segue l'ordine linguistico, mentre il confronto
     * {@code >} resta binario ({@code NLS_COMP}). Le pagine per chiave
     * perdevano righe (provato su Oracle Free 23). Ordinare e
     * confrontare con {@code NLSSORT(..., 'NLS_SORT=BINARY')} sarebbe giusto,
     * ma l'indice della chiave non dà più l'ordine: con un milione di righe
     * ogni pagina legge tutta la tabella (220 ms contro 10 o meno in sqlplus).
     * Con {@code NLS_SORT = BINARY} invece ordine e confronto sono binari e
     * l'indice serve: lo dice {@link #keysetOrders(ColumnDef, TableInfo)}.
     */
    @Override
    public boolean keysetOrders(ColumnDef column) {
        return switch (column.jdbcType()) {
            case java.sql.Types.CHAR, java.sql.Types.VARCHAR, java.sql.Types.NCHAR, java.sql.Types.NVARCHAR,
                    java.sql.Types.OTHER -> false;
            default -> true;
        };
    }

    /**
     * Una chiave di testo usa le pagine per chiave quando la sessione che le
     * legge ha {@code NLS_SORT = BINARY}: lo controlla
     * {@link #sessionTableInfo(Connection, TableInfo)}.
     */
    @Override
    public boolean keysetOrders(ColumnDef column, TableInfo table) {
        return keysetOrders(column) || table.binaryTextOrder() && isText(column.jdbcType());
    }

    private static boolean isText(int jdbcType) {
        return switch (jdbcType) {
            case java.sql.Types.CHAR, java.sql.Types.VARCHAR, java.sql.Types.NCHAR, java.sql.Types.NVARCHAR -> true;
            default -> false;
        };
    }

    /**
     * {@code NLS_SORT} della connessione che ordina le righe: può essere
     * diverso da quello della connessione dei metadati, per un
     * {@code ALTER SESSION} dato nell'editor. Si legge solo se la chiave
     * primaria ha una colonna di testo: altrimenti non cambia nulla.
     */
    @Override
    public TableInfo sessionTableInfo(Connection connection, TableInfo table) throws SQLException {
        boolean textKey = table.primaryKey().stream()
                .anyMatch(n -> table.column(n).filter(c -> isText(c.jdbcType())).isPresent());
        return textKey ? table.withBinaryTextOrder(binarySort(connection)) : table;
    }

    /** Vero se la sessione ordina il testo in modo binario: {@code NLS_SORT} è {@code BINARY}. */
    static boolean binarySort(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement();
                java.sql.ResultSet rs = st.executeQuery(
                        "SELECT value FROM nls_session_parameters WHERE parameter = 'NLS_SORT'")) {
            return rs.next() && "BINARY".equalsIgnoreCase(String.valueOf(rs.getString(1)).strip());
        }
    }

    /** Il limite si scrive {@code FETCH FIRST n ROWS ONLY} (Oracle 12c e successivi). */
    @Override
    public String dataQuery(MetaNode table, String where, String orderBy, int limit) {
        String query = selectFrom(table, where, orderBy);
        if (limit <= 0) {
            return query;
        }
        return query + (query.contains("\n") ? "\n" : " ") + "FETCH FIRST " + limit + " ROWS ONLY";
    }

    /**
     * {@code EXPLAIN PLAN FOR <sql>} e poi {@code DBMS_XPLAN.DISPLAY}. Con {@code analyze}
     * l'istruzione viene eseguita e misurata ({@link OracleMeasuredPlan}); un blocco PL/SQL
     * o un DDL non si misurano.
     */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        String s = sql.strip();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).strip();
        }
        Optional<String> measured = analyze ? OracleMeasuredPlan.hinted(s) : Optional.empty();
        return measured.map(m -> List.of(OracleMeasuredPlan.CHECK, m, OracleMeasuredPlan.QUERY))
                .orElseGet(() -> List.of("EXPLAIN PLAN FOR " + sql.strip().replaceFirst("[;\\s]+$", ""),
                        "SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY())"));
    }

    @Override
    public Optional<deer.client.db.plan.PlanCapture> planCapture() {
        return Optional.of(new OraclePlanCapture());
    }

    @Override
    public Optional<deer.client.db.plan.PlanReader> planReader() {
        return Optional.of(new OracleMeasuredPlan());
    }

    /** {@code DBMS_OUTPUT.ENABLE(NULL)}: il buffer è spento finché non lo si accende. */
    @Override
    public void enableServerOutput(Connection connection) throws SQLException {
        OracleServerOutput.enable(connection);
    }

    /** Le righe di {@code DBMS_OUTPUT}, lette con {@code GET_LINES}, e gli avvisi dello statement. */
    @Override
    public List<deer.client.db.ServerMessage> serverOutput(Connection connection, Statement statement)
            throws SQLException {
        List<deer.client.db.ServerMessage> out = new ArrayList<>(
                deer.client.db.ServerMessage.fromWarnings(statement.getWarnings()));
        out.addAll(OracleServerOutput.read(connection));
        return out;
    }

    @Override
    public List<ServerMessage> additionalWarnings(Connection connection, String sql, SQLWarning first)
            throws SQLException {
        return OracleCompilationDiagnostics.read(connection, sql, first);
    }

    /** Da {@code ALL_ERRORS}, con le righe contate nel testo di {@link #ddl}. */
    @Override
    public List<deer.client.db.CompileError> compileErrors(Connection connection, MetaNode node, String source)
            throws SQLException {
        return node.kind() == MetaKind.JAVA_SOURCE ? OracleJavaSource.errors(connection, node)
                : OracleCompilationDiagnostics.read(connection, node, source);
    }

    @Override
    public boolean tracksValidity() {
        return true;
    }

    @Override
    public List<deer.client.db.InvalidObject> invalidObjects(Connection connection, String schema)
            throws SQLException {
        return OracleValidity.read(connection, schema);
    }

    @Override
    public List<String> recompileSql(MetaNode node) {
        return OracleValidity.recompile(node);
    }

    /** {@code LONG} e {@code LONG RAW}, che sulla connessione principale restano in streaming. */
    @Override
    public boolean streamsColumn(int jdbcType) {
        return jdbcType == java.sql.Types.LONGVARCHAR || jdbcType == java.sql.Types.LONGVARBINARY;
    }

    /** {@code ALL_TABLES.NUM_ROWS}, dall'ultima raccolta delle statistiche. */
    @Override
    public java.util.OptionalLong estimateTableRows(Connection connection, MetaNode table) throws SQLException {
        return OracleServerOutput.tableRows(connection, table);
    }

    /** {@code FETCH FIRST n ROWS ONLY}, da Oracle 12c. */
    @Override
    public String limitQuery(String select, int limit) {
        return DatabasePlugin.stripTerminator(select) + "\nFETCH FIRST " + Math.max(1, limit) + " ROWS ONLY";
    }

    /**
     * La struttura di una tabella con le regole delle chiavi esterne come le
     * dà {@code ALL_CONSTRAINTS}, e come le dà {@link #schemaModel}. Il driver
     * chiama «RESTRICT» la regola che Oracle chiama «NO ACTION»: Oracle non ha
     * {@code ON DELETE RESTRICT}, e un DDL scritto con quel nome non sarebbe
     * valido.
     */
    @Override
    public TableInfo tableInfo(Connection connection, MetaNode table) throws SQLException {
        TableInfo t = JdbcMetadata.tableInfo(connection, table, indexes(connection, table));
        if (t.foreignKeys().stream().noneMatch(f -> "RESTRICT".equals(f.onDelete())
                || "RESTRICT".equals(f.onUpdate()))) {
            return t;
        }
        List<ForeignKeyDef> keys = new ArrayList<>(t.foreignKeys().size());
        for (ForeignKeyDef f : t.foreignKeys()) {
            keys.add(new ForeignKeyDef(f.name(), f.columns(), f.refSchema(), f.refTable(), f.refColumns(),
                    noRestrict(f.onUpdate()), noRestrict(f.onDelete())));
        }
        return new TableInfo(t.table(), t.columns(), t.primaryKey(), keys, t.indexes(), t.comment(),
                t.binaryTextOrder(), t.primaryKeyName());
    }

    /**
     * Gli indici dal catalogo, non dal driver: {@code getIndexInfo} non dice
     * tipo, ordine ed espressioni, e rifiuta una tabella con uno spazio, un
     * {@code %} o un trattino nel nome.
     */
    @Override
    public List<IndexDef> indexes(Connection connection, MetaNode table) throws SQLException {
        return IndexRows.read(connection, table, () -> OracleIndexes.read(this, connection, table));
    }

    private static String noRestrict(String rule) {
        return "RESTRICT".equals(rule) ? "NO ACTION" : rule;
    }

    /**
     * Le colonne con una chiamata JDBC per schema, chiavi primarie ed esterne
     * con due query su {@code ALL_CONSTRAINTS}: il driver non accetta una
     * tabella {@code null}.
     */
    @Override
    public List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            java.util.function.Consumer<List<MetaNode>> onNames) throws SQLException {
        DatabaseMetaData md = connection.getMetaData();
        List<MetaNode> tables = JdbcMetadata.tablesAndViews(md, catalog, schema);
        onNames.accept(java.util.Collections.unmodifiableList(tables));
        Map<String, List<ColumnDef>> columns = JdbcMetadata.columnsOfSchema(md, catalog, schema);
        Map<String, List<String>> pks = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT c.table_name, cc.column_name "
                + "FROM all_constraints c JOIN all_cons_columns cc ON cc.owner = c.owner "
                + "AND cc.constraint_name = c.constraint_name AND cc.table_name = c.table_name "
                + "WHERE c.owner = ? AND c.constraint_type = 'P' ORDER BY c.table_name, cc.position")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    pks.computeIfAbsent(rs.getString(1), t -> new ArrayList<>()).add(rs.getString(2));
                }
            }
        }
        Map<String, List<ForeignKeyDef>> fks = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT c.table_name, c.constraint_name, "
                + "cc.column_name, r.owner, r.table_name, rc.column_name, c.delete_rule "
                + "FROM all_constraints c "
                + "JOIN all_cons_columns cc ON cc.owner = c.owner AND cc.constraint_name = c.constraint_name "
                + "JOIN all_constraints r ON r.owner = c.r_owner AND r.constraint_name = c.r_constraint_name "
                + "JOIN all_cons_columns rc ON rc.owner = r.owner AND rc.constraint_name = r.constraint_name "
                + "AND rc.position = cc.position "
                + "WHERE c.owner = ? AND c.constraint_type = 'R' "
                + "ORDER BY c.table_name, c.constraint_name, cc.position")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                String table = null;
                String name = null;
                String refSchema = null;
                String refTable = null;
                String onDelete = null;
                List<String> cols = new ArrayList<>();
                List<String> refCols = new ArrayList<>();
                while (rs.next()) {
                    if (!rs.getString(1).equals(table) || !rs.getString(2).equals(name)) {
                        if (table != null) {
                            fks.computeIfAbsent(table, t -> new ArrayList<>()).add(new ForeignKeyDef(name, cols,
                                    refSchema, refTable, refCols, "NO ACTION", onDelete));
                        }
                        table = rs.getString(1);
                        name = rs.getString(2);
                        refSchema = rs.getString(4);
                        refTable = rs.getString(5);
                        onDelete = rs.getString(7);
                        cols = new ArrayList<>();
                        refCols = new ArrayList<>();
                    }
                    cols.add(rs.getString(3));
                    refCols.add(rs.getString(6));
                }
                if (table != null) {
                    fks.computeIfAbsent(table, t -> new ArrayList<>()).add(new ForeignKeyDef(name, cols, refSchema,
                            refTable, refCols, "NO ACTION", onDelete));
                }
            }
        }
        return JdbcMetadata.assemble(tables, columns, pks, fks);
    }

    /**
     * Il DDL da {@code DBMS_METADATA.GET_DDL} con il tipo dell'oggetto. Per una
     * tabella e una vista materializzata seguono gli altri indici, commenti e trigger, se ci sono.
     */
    @Override
    public boolean beginSnapshot(Connection connection) throws SQLException {
        connection.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
        connection.setAutoCommit(false);
        return true;
    }

    /**
     * Impronta da {@code STANDARD_HASH} di ogni valore, senza passare dal testo. Con un LOB il server rifiuta la
     * query e si leggono le righe.
     */
    @Override
    public java.util.Optional<String> fingerprintSql(MetaNode table, java.util.List<String> columns,
            String filter) {
        java.util.List<String> chunks = new java.util.ArrayList<>();
        // A blocchi, perché il testo concatenato resti entro il limite di una stringa.
        for (int from = 0; from < columns.size(); from += 60) {
            chunks.add("RAWTOHEX(STANDARD_HASH(" + String.join(" || ", columns
                    .subList(from, Math.min(columns.size(), from + 60)).stream().map(c -> "CASE WHEN "
                            + quoteIdentifier(c) + " IS NULL THEN 'N' ELSE RAWTOHEX(STANDARD_HASH("
                            + quoteIdentifier(c) + ", 'SHA256')) END").toList()) + ", 'SHA256'))");
        }
        return java.util.Optional.of("SELECT COUNT(*), NVL(SUM(TO_NUMBER(SUBSTR(RAWTOHEX(STANDARD_HASH("
                + String.join(" || ", chunks) + ", 'SHA256')), 1, 12), 'XXXXXXXXXXXX')), 0) FROM " + qualified(table)
                + (filter.isEmpty() ? "" : " WHERE (" + filter + "\n)"));
    }

    @Override
    public String ddl(Connection connection, MetaNode node) throws SQLException {
        String type = switch (node.kind()) {
            case TABLE, SYSTEM_TABLE -> "TABLE";
            case VIEW -> "VIEW";
            case MATERIALIZED_VIEW -> "MATERIALIZED_VIEW";
            case PROCEDURE -> "PROCEDURE";
            case FUNCTION -> "FUNCTION";
            case PACKAGE -> "PACKAGE";
            case SEQUENCE -> "SEQUENCE";
            case TRIGGER -> "TRIGGER";
            case TYPE -> "TYPE";
            case SYNONYM -> "SYNONYM";
            case INDEX -> "INDEX";
            case LIBRARY, OPERATOR, INDEXTYPE, CLUSTER, DIMENSION, JAVA_SOURCE -> node.kind().name();
            case APP_CONTEXT -> "CONTEXT";
            default -> null;
        };
        if (type == null) {
            return DdlWriter.unavailable(node);
        }
        try (CallableStatement cs = connection.prepareCall("BEGIN DBMS_METADATA.SET_TRANSFORM_PARAM("
                + "DBMS_METADATA.SESSION_TRANSFORM, 'SQLTERMINATOR', TRUE); END;")) {
            cs.execute();
        }
        StringBuilder sb = new StringBuilder(line(metadata(connection, type, node.name(),
                type.equals("CONTEXT") ? null : node.schema())));
        if (type.equals("TABLE")) {
            for (String index : ownIndexes(connection, node)) {
                append(sb, index);
            }
            for (String dependent : List.of("COMMENT", "TRIGGER")) {
                append(sb, dependentMetadata(connection, dependent, node));
            }
        } else if (type.equals("MATERIALIZED_VIEW") && !sb.isEmpty()) {
            OracleMaterializedView.details(connection, node).forEach(text -> append(sb, text));
        }
        return sb.isEmpty() ? DdlWriter.unavailable(node) : sb.toString();
    }

    /**
     * Gli indici che il {@code CREATE TABLE} non ricrea da sé. Quello su cui si regge una chiave primaria o un
     * vincolo {@code UNIQUE} è già nel testo della tabella, anche se è nato prima del vincolo, e quello di una
     * colonna LOB lo fa il server: riscritti, darebbero {@code ORA-00955}.
     */
    private static List<String> ownIndexes(Connection connection, MetaNode table) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT DBMS_METADATA.GET_DDL('INDEX', i.index_name, "
                + "i.owner) FROM all_indexes i WHERE i.table_owner = NVL(?, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')) "
                + "AND i.table_name = ? AND i.index_type <> 'LOB' AND NOT EXISTS (SELECT 1 FROM all_constraints c "
                + "WHERE c.owner = i.table_owner AND c.table_name = i.table_name AND c.index_name = i.index_name "
                + "AND c.constraint_type IN ('P', 'U')) ORDER BY i.index_name")) {
            ps.setString(1, table.schema());
            ps.setString(2, table.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (rs.getString(1) != null) {
                        out.add(rs.getString(1).strip());
                    }
                }
            }
        }
        return out;
    }

    private static void append(StringBuilder sb, String text) {
        if (!text.isEmpty()) {
            sb.append('\n').append(line(text));
        }
    }

    private static String line(String text) {
        return text.isEmpty() ? "" : text + "\n";
    }

    /** {@code DBMS_METADATA.GET_DDL} di un oggetto; vuoto se non risponde niente. */
    static String metadata(Connection connection, String type, String name, String schema) throws SQLException {
        return metadata(connection, "SELECT DBMS_METADATA.GET_DDL(?, ?, ?) FROM DUAL", type, name, schema, 0);
    }

    /** {@code DBMS_METADATA.GET_DEPENDENT_DDL}: ciò che sta sull'oggetto; vuoto se non c'è niente. */
    static String dependentMetadata(Connection connection, String type, MetaNode node) throws SQLException {
        return metadata(connection, "SELECT DBMS_METADATA.GET_DEPENDENT_DDL(?, ?, ?) FROM DUAL", type, node.name(),
                node.schema(), NO_DEPENDENT_OBJECTS);
    }

    private static String metadata(Connection connection, String sql, String type, String name, String schema,
            int nothing) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, type);
            ps.setString(2, name);
            ps.setString(3, schema);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getString(1) != null ? rs.getString(1).strip() : "";
            }
        } catch (SQLException e) {
            if (nothing != 0 && e.getErrorCode() == nothing) {
                return "";
            }
            throw e;
        }
    }

    /**
     * Il DDL; per una vista materializzata, che per cambiare si toglie e si ricrea, anche i permessi, il suo log e
     * il gruppo di aggiornamento.
     */
    @Override
    public String sourceOf(Connection connection, MetaNode node) throws SQLException {
        StringBuilder sb = new StringBuilder(ddl(connection, node));
        if (node.kind() == MetaKind.MATERIALIZED_VIEW) {
            OracleMaterializedView.surroundings(connection, node).forEach(text -> append(sb, text));
        }
        return sb.toString();
    }

    @Override
    public Optional<String> sourceTemplate(MetaKind kind, String schema, String name, String table) {
        String n = inSchema(schema, name);
        return Optional.ofNullable(switch (kind) {
            case PROCEDURE -> "CREATE OR REPLACE PROCEDURE " + n + " (p_id IN NUMBER) AS\nBEGIN\n    NULL;\nEND "
                    + name + ";\n/\n";
            case FUNCTION -> "CREATE OR REPLACE FUNCTION " + n + " (p_id IN NUMBER) RETURN NUMBER AS\nBEGIN\n"
                    + "    RETURN p_id;\nEND " + name + ";\n/\n";
            case TRIGGER -> "CREATE OR REPLACE TRIGGER " + n + "\nBEFORE INSERT ON "
                    + inSchema(schema, table == null ? "my_table" : quoteIdentifier(table))
                    + "\nFOR EACH ROW\nBEGIN\n    NULL;\nEND " + name + ";\n/\n";
            case PACKAGE -> "CREATE OR REPLACE PACKAGE " + n + " AS\n    PROCEDURE run (p_id IN NUMBER);\nEND "
                    + name + ";\n/\nCREATE OR REPLACE PACKAGE BODY " + n + " AS\n"
                    + "    PROCEDURE run (p_id IN NUMBER) IS\n    BEGIN\n        NULL;\n    END run;\nEND "
                    + name + ";\n/\n";
            case TYPE -> "CREATE OR REPLACE TYPE " + n + " AS OBJECT (\n    id NUMBER,\n    name VARCHAR2(100)\n);\n/\n";
            default -> null;
        });
    }

    @Override
    public Optional<deer.client.db.RunStatistics> runStatistics() {
        return Optional.of(new OracleRunStatistics());
    }

    @Override
    public Optional<deer.client.db.RoutineProfiler> profiler() {
        return Optional.of(new OracleProfiler());
    }

    @Override
    public Optional<deer.client.db.debug.RoutineDebugger> debugger() {
        return Optional.of(new OracleDebugger());
    }

    @Override
    public boolean supportsCompileOptions(MetaKind kind) {
        return switch (kind) {
            case PROCEDURE, FUNCTION, PACKAGE, TRIGGER, TYPE -> true;
            default -> false;
        };
    }

    @Override
    public String compileSql(MetaNode node, CompileOptions options) {
        String keyword = node.kind() == MetaKind.TYPE ? "TYPE" : DatabasePlugin.objectKeyword(node.kind());
        return "ALTER " + keyword + " " + qualified(node) + " COMPILE"
                + " PLSQL_OPTIMIZE_LEVEL = " + options.optimizeLevel()
                + " PLSQL_CODE_TYPE = " + (options.nativeCode() ? "NATIVE" : "INTERPRETED")
                + " PLSQL_DEBUG = " + (options.debug() ? "TRUE" : "FALSE")
                + " PLSQL_WARNINGS = '" + (options.warnings() ? "ENABLE:ALL" : "DISABLE:ALL") + "'"
                + " PLSCOPE_SETTINGS = '" + (options.identifiers() ? "IDENTIFIERS:ALL" : "IDENTIFIERS:NONE") + "'"
                + " REUSE SETTINGS;";
    }

    @Override
    public Optional<CompileOptions> compileSettings(Connection connection, MetaNode node) throws SQLException {
        String type = node.kind() == MetaKind.TYPE ? "TYPE" : DatabasePlugin.objectKeyword(node.kind());
        try (PreparedStatement ps = connection.prepareStatement("SELECT plsql_optimize_level, plsql_code_type, "
                + "plsql_debug, plsql_warnings, plscope_settings FROM all_plsql_object_settings "
                + "WHERE owner = ? AND name = ? AND type = ?")) {
            ps.setString(1, node.schema());
            ps.setString(2, node.name());
            ps.setString(3, type);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(new CompileOptions(rs.getInt(1), "NATIVE".equals(rs.getString(2)),
                        "TRUE".equals(rs.getString(3)), String.valueOf(rs.getString(4)).contains("ENABLE"),
                        String.valueOf(rs.getString(5)).contains("IDENTIFIERS:ALL"))) : Optional.empty();
            }
        }
    }

    @Override
    public boolean replacesSourceByDrop(MetaKind kind) {
        return kind == MetaKind.MATERIALIZED_VIEW;
    }

    @Override
    public Optional<SourceSwap> sourceSwap(MetaNode node, String source, SourceDefinition original) {
        return replacesSourceByDrop(node.kind())
                ? Optional.of(OracleMaterializedView.swap(node, qualified(node), source, original))
                : Optional.empty();
    }

    @Override
    public void onConnect(Connection connection, ConnectionProfile profile) throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("ALTER SESSION SET NLS_DATE_FORMAT = 'YYYY-MM-DD HH24:MI:SS'");
        }
    }

    /**
     * Le sessioni utente da {@code V$SESSION}, con il testo da
     * {@code V$SQLAREA}, l'evento d'attesa e la sessione che le blocca.
     * L'identificatore è {@code sid,serial#}. Servono i privilegi sulle viste
     * {@code V$}.
     */
    @Override
    public Optional<String> sessionsQuery() {
        return Optional.of("SELECT s.sid || ',' || s.serial# AS id, s.username, s.schemaname, s.status, "
                + "q.sql_text, s.logon_time, s.event || CASE WHEN s.blocking_session IS NOT NULL "
                + "THEN ' (bloccata da ' || s.blocking_session || ')' END AS waiting "
                + "FROM v$session s LEFT JOIN v$sqlarea q ON q.sql_id = s.sql_id "
                + "WHERE s.type = 'USER' ORDER BY s.sid");
    }

    @Override
    public Optional<deer.client.db.ServerActivity> serverActivity() {
        return Optional.of(new OracleActivity());
    }

    /** {@code ALTER SYSTEM CANCEL SQL 'sid,serial#'} (Oracle 18c e successivi). */
    @Override
    public Optional<String> sessionIdQuery() {
        return Optional.of("SELECT sid || ',' || serial# FROM v$session WHERE sid = SYS_CONTEXT('USERENV', 'SID')");
    }

    @Override
    public Optional<String> waitsQuery() {
        return Optional.of("SELECT w.sid || ',' || w.serial#, b.sid || ',' || b.serial#, b.username, b.program, q.sql_text, "
                + "ROUND((SYSDATE - t.start_date) * 86400) FROM v$session w "
                + "JOIN v$session b ON b.sid = w.blocking_session "
                + "LEFT JOIN v$sqlarea q ON q.sql_id = NVL(b.sql_id, b.prev_sql_id) "
                + "LEFT JOIN v$transaction t ON t.ses_addr = b.saddr");
    }

    @Override
    public Optional<String> progressQuery(String id) {
        String[] parts = sessionId(id).split(",");
        return Optional.of("SELECT ROUND(100 * sofar / totalwork) FROM v$session_longops WHERE sid = " + parts[0]
                + " AND serial# = " + parts[1] + " AND totalwork > 0 AND sofar < totalwork "
                + "ORDER BY start_time DESC");
    }

    @Override
    public Optional<String> cancelSessionSql(String id) {
        return Optional.of("ALTER SYSTEM CANCEL SQL '" + sessionId(id) + "'");
    }

    /** {@code ALTER SYSTEM KILL SESSION 'sid,serial#' IMMEDIATE}. */
    @Override
    public Optional<String> terminateSessionSql(String id) {
        return Optional.of("ALTER SYSTEM KILL SESSION '" + sessionId(id) + "' IMMEDIATE");
    }

    /** {@code sid,serial#} e, nei cluster, {@code ,@nodo}: finisce dentro un letterale SQL. */
    static String sessionId(String id) {
        String s = id == null ? "" : id.replace(" ", "");
        if (!s.matches("[0-9]{1,10},[0-9]{1,10}(,@[0-9]{1,3})?")) {
            throw new ExplainedArgumentException(Explanation.of(OracleProblem.BAD_SESSION_ID, id));
        }
        return s;
    }

    @Override
    public List<String> commonTypes() {
        return List.of("NUMBER", "NUMBER(10)", "NUMBER(10,2)", "INTEGER", "BINARY_DOUBLE", "FLOAT",
                "VARCHAR2(255 CHAR)", "NVARCHAR2(255)", "CHAR(1)", "CLOB", "NCLOB", "BLOB", "DATE", "TIMESTAMP",
                "TIMESTAMP WITH TIME ZONE", "INTERVAL DAY TO SECOND", "RAW(16)", "BOOLEAN", "JSON");
    }

    /** {@code ALTER TABLE t ADD (<definizione>)}. */
    @Override
    public String addColumnSql(MetaNode table, ColumnDef column) {
        return "ALTER TABLE " + qualified(table) + " ADD (" + columnDefinition(column) + ");";
    }

    /** {@code ALTER TABLE t MODIFY (c <tipo>)}. */
    @Override
    public String alterColumnTypeSql(MetaNode table, ColumnDef column) {
        return "ALTER TABLE " + qualified(table) + " MODIFY (" + quoteIdentifier(column.name()) + " "
                + DdlWriter.typeOf(column) + ");";
    }

    /** {@code ALTER TABLE t MODIFY (c NULL | NOT NULL)}. */
    @Override
    public String setNullableSql(MetaNode table, ColumnDef column) {
        return "ALTER TABLE " + qualified(table) + " MODIFY (" + quoteIdentifier(column.name())
                + (column.nullable() ? " NULL);" : " NOT NULL);");
    }

    /** {@code ALTER TABLE t MODIFY (c DEFAULT x)}; senza valore, {@code DEFAULT NULL}. */
    @Override
    public String setDefaultSql(MetaNode table, ColumnDef column) {
        String def = column.defaultValue() == null || column.defaultValue().isBlank() ? "NULL"
                : column.defaultValue().strip();
        return "ALTER TABLE " + qualified(table) + " MODIFY (" + quoteIdentifier(column.name()) + " DEFAULT " + def
                + ");";
    }

    // ---------------------------------------------------------------------
    // Editor degli oggetti e azioni del navigator

    /** I trigger da {@code ALL_TRIGGERS}, con il corpo. */
    @Override
    public Optional<String> triggersQuery() {
        return Optional.of("SELECT TRIGGER_NAME, TRIGGER_TYPE, TRIGGERING_EVENT, TRIGGER_BODY FROM ALL_TRIGGERS "
                + "WHERE TABLE_OWNER = ? AND TABLE_NAME = ? ORDER BY TRIGGER_NAME");
    }

    /** Le dipendenze da {@code ALL_DEPENDENCIES}, nei due versi. */
    @Override
    public boolean readsRoutineDependencies() {
        return true;
    }

    @Override
    public Optional<String> dependenciesQuery() {
        return Optional.of("SELECT OWNER, NAME, TYPE, 'USED_BY' FROM ALL_DEPENDENCIES "
                + "WHERE REFERENCED_OWNER = ? AND REFERENCED_NAME = ? "
                + "UNION ALL SELECT REFERENCED_OWNER, REFERENCED_NAME, REFERENCED_TYPE, 'USES' FROM ALL_DEPENDENCIES "
                + "WHERE OWNER = ? AND NAME = ? ORDER BY 4, 1, 2");
    }

    /** In ordine decrescente questo motore mette i {@code NULL} per primi. */
    @Override
    public String nullsLast() {
        return " NULLS LAST";
    }

    /** Ogni DDL conferma prima e dopo; {@code ALTER SESSION} e {@code ALTER SYSTEM} no. */
    @Override
    public boolean ddlCommits(String sql) {
        return !sql.startsWith("ALTER SESSION ") && !sql.startsWith("ALTER SYSTEM ");
    }

    /** L'identificatore della transazione c'è solo se ha modificato qualcosa; lo legge ogni utente. */
    @Override
    public Optional<Boolean> uncommittedChanges(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT DBMS_TRANSACTION.LOCAL_TRANSACTION_ID FROM DUAL")) {
            return Optional.of(rs.next() && rs.getString(1) != null);
        }
    }

    /** Righe dalle statistiche ({@code NUM_ROWS}) e segmenti delle tabelle dell'utente. */
    @Override
    public Optional<String> tableStatsQuery() {
        return Optional.of("SELECT USER, t.TABLE_NAME, t.NUM_ROWS, (SELECT SUM(s.BYTES) FROM USER_SEGMENTS s "
                + "WHERE s.SEGMENT_NAME = t.TABLE_NAME) FROM USER_TABLES t");
    }

    /** Lo spazio dei segmenti dell'utente. */
    @Override
    public Optional<String> databaseSizeQuery() {
        return Optional.of("SELECT SUM(BYTES) FROM USER_SEGMENTS");
    }

    /**
     * I segmenti della tabella, partizioni comprese. Una vista {@code ALL_SEGMENTS} non esiste: quelli dello
     * schema dell'utente li legge chiunque, per gli altri serve {@code DBA_SEGMENTS}.
     */
    @Override
    public Optional<Long> tableSize(Connection connection, MetaNode table) throws SQLException {
        Optional<Long> own = JdbcObjects.size(connection,
                "SELECT SUM(BYTES) FROM USER_SEGMENTS WHERE ? = USER AND SEGMENT_NAME = ?", table);
        if (own.isPresent()) {
            return own;
        }
        try {
            return JdbcObjects.size(connection,
                    "SELECT SUM(BYTES) FROM DBA_SEGMENTS WHERE OWNER = ? AND SEGMENT_NAME = ?", table);
        } catch (SQLException e) {
            if (e.getErrorCode() == NO_SUCH_TABLE || e.getErrorCode() == NO_PRIVILEGE) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public boolean supportsPurge() {
        return true;
    }

    @Override
    public boolean supportsSynonyms() {
        return true;
    }

    @Override
    public boolean supportsPublicSynonyms() {
        return true;
    }

    /** Non c'è {@code ALTER MATERIALIZED VIEW ... RENAME}, e {@code RENAME} non vale per le viste materializzate. */
    @Override
    public boolean supportsRename(MetaNode node) {
        return node.kind() != MetaKind.MATERIALIZED_VIEW;
    }

    @Override
    public String noCacheClause() {
        return "NOCACHE";
    }

    @Override
    public String noCycleClause() {
        return "NOCYCLE";
    }

    /** {@code RESTART START WITH}, da Oracle 18c. */
    @Override
    public String restartSequenceSql(MetaNode sequence, java.math.BigInteger next) {
        return "ALTER SEQUENCE " + qualified(sequence) + " RESTART START WITH " + next + ";";
    }

    /** {@code DROP TABLE ... CASCADE CONSTRAINTS}; gli altri oggetti non hanno {@code CASCADE}. */
    @Override
    public String dropSql(MetaNode node, boolean cascade) {
        if (cascade && node.kind() == MetaKind.TABLE) {
            return "DROP TABLE " + qualified(node) + " CASCADE CONSTRAINTS;";
        }
        if (node.kind() == MetaKind.SCHEMA) {
            return "DROP USER " + quoteIdentifier(node.name()) + (cascade ? " CASCADE;" : ";");
        }
        return switch (node.kind()) {
            case APP_CONTEXT -> "DROP CONTEXT " + quoteIdentifier(node.name()) + ";";
            case DB_LINK -> dropDatabaseLink(node);
            case QUEUE -> {
                String queue = stringLiteral(qualified(node));
                yield "BEGIN\n  DBMS_AQADM.STOP_QUEUE(queue_name => " + queue + ");\n  DBMS_AQADM.DROP_QUEUE("
                        + "queue_name => " + queue + ");\nEND;\n/";
            }
            case MVIEW_LOG -> "DROP MATERIALIZED VIEW LOG ON " + qualified(node) + ";";
            case REFRESH_GROUP -> "BEGIN\n  DBMS_REFRESH.DESTROY(" + stringLiteral(qualified(node)) + ");\nEND;\n/";
            default -> DatabasePlugin.super.dropSql(node, false);
        };
    }

    /**
     * {@code DROP DATABASE LINK} non accetta il proprietario: senza un controllo, dal link di un altro schema si
     * toglierebbe il proprio con lo stesso nome. Un link {@code PUBLIC} si toglie con la sua parola.
     */
    private String dropDatabaseLink(MetaNode node) {
        String name = OracleAdmin.linkName(node.name());
        if (node.schema() == null || "PUBLIC".equals(node.schema())) {
            return "DROP PUBLIC DATABASE LINK " + name + ";";
        }
        return "BEGIN\n  IF SYS_CONTEXT('USERENV', 'SESSION_USER') <> " + stringLiteral(node.schema()) + " THEN\n"
                + "    RAISE_APPLICATION_ERROR(-20000, " + stringLiteral(node.schema() + "." + name)
                + ");\n  END IF;\n  EXECUTE IMMEDIATE " + stringLiteral("DROP DATABASE LINK " + name)
                + ";\nEND;\n/";
    }

    /** Viste e sequenze si rinominano con {@code RENAME}, solo nel proprio schema. */
    @Override
    public String renameSql(MetaNode node, String newName) {
        if (node.kind() == MetaKind.VIEW || node.kind() == MetaKind.SEQUENCE) {
            return "RENAME " + quoteIdentifier(node.name()) + " TO " + quoteIdentifier(newName) + ";";
        }
        return DatabasePlugin.super.renameSql(node, newName);
    }

    /** Uno schema è un utente: un commento. */
    @Override
    public String createSchemaSql(String name) {
        return DdlWriter.unsupported(OracleNote.SCHEMA_IS_USER, quoteIdentifier(name));
    }

    @Override
    public boolean offersBulkLoadFiles() {
        return true;
    }

    @Override
    public java.util.Optional<deer.client.db.BulkLoadFiles> bulkLoadFiles(MetaNode table, List<ColumnDef> columns,
            String dataName) {
        MetaNode external = new MetaNode(table.kind(), table.name() + "_EXT", table.catalog(), table.schema(), null,
                null, "", false);
        return java.util.Optional.of(OracleBulkLoad.files(qualified(table), qualified(external), columns, dataName,
                this::quoteIdentifier));
    }

    /** {@code MERGE} con la riga in {@code SELECT ... FROM DUAL}, senza {@code AS} per gli alias. */
    @Override
    public String mergeSql(MetaNode table, List<String> columns, List<String> key, List<String> values) {
        List<String> rest = columns.stream().filter(c -> !key.contains(c)).toList();
        List<String> select = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            select.add(values.get(i) + " " + quoteIdentifier(columns.get(i)));
        }
        StringBuilder sb = new StringBuilder("MERGE INTO ").append(qualified(table)).append(" t\nUSING (SELECT ")
                .append(String.join(", ", select)).append(" FROM DUAL) s\nON (")
                .append(String.join(" AND ", key.stream().map(c -> "t." + quoteIdentifier(c) + " = s."
                        + quoteIdentifier(c)).toList())).append(')');
        if (!rest.isEmpty()) {
            sb.append("\nWHEN MATCHED THEN UPDATE SET ").append(String.join(", ", rest.stream()
                    .map(c -> "t." + quoteIdentifier(c) + " = s." + quoteIdentifier(c)).toList()));
        }
        sb.append("\nWHEN NOT MATCHED THEN INSERT (").append(DdlWriter.columnList(columns, this)).append(")\n  VALUES (")
                .append(String.join(", ", columns.stream().map(c -> "s." + quoteIdentifier(c)).toList()))
                .append(");");
        return sb.toString();
    }

    /** Oracle cambia lo schema corrente della sessione, non l'utente. */
    @Override
    public java.util.List<SessionSetting> sessionSettings() {
        return java.util.List.of(
                SessionSetting.text("NLS_DATE_FORMAT", "ALTER SESSION SET NLS_DATE_FORMAT = {}", "DD-MON-RR"),
                SessionSetting.text("NLS_TIMESTAMP_FORMAT", "ALTER SESSION SET NLS_TIMESTAMP_FORMAT = {}", "DD-MON-RR HH.MI.SSXFF AM"),
                SessionSetting.text("NLS_NUMERIC_CHARACTERS", "ALTER SESSION SET NLS_NUMERIC_CHARACTERS = {}", ".,"),
                SessionSetting.text("NLS_SORT", "ALTER SESSION SET NLS_SORT = {}", "BINARY"),
                SessionSetting.text("NLS_COMP", "ALTER SESSION SET NLS_COMP = {}", "BINARY"),
                SessionSetting.choice("OPTIMIZER_MODE", "ALTER SESSION SET OPTIMIZER_MODE = {}", "ALL_ROWS",
                        "ALL_ROWS", "FIRST_ROWS_1", "FIRST_ROWS_10", "FIRST_ROWS_100", "FIRST_ROWS_1000"),
                SessionSetting.number("DDL_LOCK_TIMEOUT", "ALTER SESSION SET DDL_LOCK_TIMEOUT = {}", "0"));
    }

    @Override
    public Optional<String> setSchemaSql(String schema) {
        return Optional.of("ALTER SESSION SET CURRENT_SCHEMA = " + quoteIdentifier(schema));
    }

    // ---------------------------------------------------------------------
    // Strumenti e copia (blocco E)

    @Override
    public Optional<String> sessionLabel(Connection connection) throws SQLException {
        return OracleEditionSession.current(connection);
    }

    @Override
    public Optional<String> restoreSchemaSql(Connection connection) throws SQLException {
        Optional<String> schema = currentSchema(connection).flatMap(this::setSchemaSql);
        return OracleEditionSession.restore(connection, schema);
    }

    /** Un sorgente Java si modifica come il resto del codice: l'istruzione che lo ricrea. */
    @Override
    public SourceDefinition definitionOf(Connection connection, MetaNode node) throws SQLException {
        return node.kind() == MetaKind.JAVA_SOURCE ? SourceDefinition.of(OracleJavaSource.read(connection, node,
                qualified(node))) : DatabasePlugin.super.definitionOf(connection, node);
    }

    @Override
    public boolean compiles(String sql) {
        return OracleCompilationDiagnostics.compiled(sql) != null;
    }

    @Override
    public Optional<List<String>> copyOnCompile(Connection connection, String sql) throws SQLException {
        return OracleEditionSession.copyOnCompile(connection, sql);
    }

    @Override
    public Optional<deer.client.db.backup.DataPump> dataPump() {
        return Optional.of(new OracleDataPump());
    }

    /** I lock di {@code v$lock} con la sessione e l'oggetto (serve il permesso di leggere le viste v$). */
    @Override
    public Optional<String> locksQuery() {
        // Un lock TX non porta l'oggetto: per chi aspetta lo dice la riga attesa della sessione.
        return Optional.of("SELECT l.sid AS sessione, s.username AS utente, s.status AS stato, l.type AS tipo, "
                + "l.lmode AS modalita, l.request AS richiesta, l.block AS blocca, "
                + "NVL2(o.object_name, o.owner || '.' || o.object_name, NULL) AS oggetto, s.program AS programma, "
                + "CASE WHEN o.object_type LIKE 'INDEX%' THEN o.object_name END AS indice "
                + "FROM v$lock l JOIN v$session s ON s.sid = l.sid "
                + "LEFT JOIN all_objects o ON o.object_id = CASE WHEN l.type = 'TM' THEN l.id1 "
                + "WHEN l.type = 'TX' AND l.request > 0 THEN s.row_wait_obj# END "
                + "WHERE s.username IS NOT NULL ORDER BY l.block DESC, oggetto, l.sid");
    }

    @Override
    public deer.client.db.monitor.ServerMonitor monitor() {
        return new OracleMonitor();
    }

    /** Sessioni utente attive, commit e rollback, letture fisiche da {@code v$sysstat}. */
    @Override
    public Optional<String> statsQuery() {
        return Optional.of("SELECT (SELECT COUNT(*) FROM v$session WHERE status = 'ACTIVE' AND type = 'USER') "
                + "AS sessioni, (SELECT SUM(value) FROM v$sysstat WHERE name IN ('user commits', 'user rollbacks')) "
                + "AS transazioni, (SELECT SUM(value) FROM v$sysstat WHERE name = 'physical reads') AS letture "
                + "FROM dual");
    }

    /** I tipi di Oracle: {@code NUMBER}, {@code VARCHAR2}, {@code BINARY_DOUBLE}. */
    @Override
    public String portableColumnType(int jdbcType, int size, int scale) {
        return switch (jdbcType) {
            case java.sql.Types.BIT, java.sql.Types.BOOLEAN -> "NUMBER(1)";
            case java.sql.Types.TINYINT, java.sql.Types.SMALLINT -> "NUMBER(5)";
            case java.sql.Types.INTEGER -> "NUMBER(10)";
            case java.sql.Types.BIGINT -> "NUMBER(19)";
            case java.sql.Types.DOUBLE -> "BINARY_DOUBLE";
            // Il FLOAT di Oracle è decimale, fino a 126 cifre binarie: un BINARY_DOUBLE ne tiene 53.
            case java.sql.Types.FLOAT -> size > 53 && size <= 126 ? "FLOAT(" + size + ")" : "BINARY_DOUBLE";
            case java.sql.Types.REAL -> "BINARY_FLOAT";
            case java.sql.Types.DECIMAL, java.sql.Types.NUMERIC -> DdlWriter.decimalType(size, scale, 38, 127,
                    "NUMBER");
            case java.sql.Types.TIME, java.sql.Types.TIME_WITH_TIMEZONE, java.sql.Types.TIMESTAMP ->
                    timestamp(scale);
            case java.sql.Types.TIMESTAMP_WITH_TIMEZONE -> timestamp(scale) + " WITH TIME ZONE";
            case java.sql.Types.VARCHAR, java.sql.Types.NVARCHAR -> size > 0 && size <= 4000
                    ? "VARCHAR2(" + size + ")" : "CLOB";
            default -> DdlWriter.portableType(jdbcType, size, scale, "CLOB", "BLOB");
        };
    }

    /** {@code TIMESTAMP} tiene sei decimali; fino a nove se l'origine ne ha di più. */
    private static String timestamp(int scale) {
        return scale > 6 ? "TIMESTAMP(" + Math.min(scale, 9) + ")" : "TIMESTAMP";
    }

    /** Un {@code BLOB} o un {@code CLOB} vuoto passato come {@code byte[]} o come stringa diventa {@code NULL}. */
    @Override
    public boolean emptyIsNull() {
        return true;
    }

    /**
     * Un {@code NUMBER} tiene almeno 38 cifre significative, un {@code FLOAT(b)} {@code b} cifre binarie. Un testo
     * o un binario vuoto resta vuoto solo in un LOB: in un {@code VARCHAR2} o in un {@code RAW} diventa {@code NULL}.
     */
    @Override
    public boolean keepsValue(deer.client.db.ColumnDef column, Object value) {
        if (value instanceof String s && s.isEmpty() || value instanceof byte[] b && b.length == 0) {
            return column.jdbcType() == java.sql.Types.BLOB || column.jdbcType() == java.sql.Types.CLOB
                    || column.jdbcType() == java.sql.Types.NCLOB;
        }
        if (column.jdbcType() == java.sql.Types.FLOAT && value instanceof java.math.BigDecimal d) {
            return d.stripTrailingZeros().precision() <= (int) (column.size() * 0.30103);
        }
        return deer.client.db.ExactValues.kept(column, value, 38, false);
    }

    /** Le funzioni tipiche del dialetto, proposte dall'autocompletamento. */
    @Override
    public java.util.Map<String, deer.client.core.Explanation> sqlFunctions() {
        return java.util.Map.ofEntries(
                java.util.Map.entry("NVL", SqlFunctionText.VALUE_IF_NULL.text()),
                java.util.Map.entry("NVL2", SqlFunctionText.VALUE_IF_NULL_OR_NOT.text()),
                java.util.Map.entry("DECODE", SqlFunctionText.DECODE.text()),
                java.util.Map.entry("TO_CHAR", SqlFunctionText.FORMAT_AS_TEXT.text()),
                java.util.Map.entry("TO_DATE", SqlFunctionText.TEXT_TO_DATE.text()),
                java.util.Map.entry("TO_NUMBER", SqlFunctionText.TEXT_TO_NUMBER.text()),
                java.util.Map.entry("TRUNC", SqlFunctionText.TRUNCATE_VALUE.text()),
                java.util.Map.entry("SYSDATE", SqlFunctionText.SERVER_DATE_TIME.text()),
                java.util.Map.entry("SYSTIMESTAMP", SqlFunctionText.SERVER_DATE_TIME.text()),
                java.util.Map.entry("ADD_MONTHS", SqlFunctionText.ADD_MONTHS.text()),
                java.util.Map.entry("LISTAGG", SqlFunctionText.CONCAT_GROUP.text()),
                java.util.Map.entry("INSTR", SqlFunctionText.POSITION_IN_TEXT.text()),
                java.util.Map.entry("REGEXP_SUBSTR", SqlFunctionText.REGEX_PART.text()));
    }

    /** Il driver thin: {@code oracle.net.CONNECT_TIMEOUT}, in millisecondi. */
    @Override
    public java.util.Map<String, String> connectTimeoutProperties(int seconds) {
        return java.util.Map.of("oracle.net.CONNECT_TIMEOUT", String.valueOf(seconds * 1000L));
    }

    /** {@code FETCH FIRST n ROWS ONLY} (Oracle 12c e successivi). */
    @Override
    public String analysisLimit(String query, int rows) {
        return DatabasePlugin.stripTerminator(query) + "\nFETCH FIRST " + Math.max(1, rows) + " ROWS ONLY";
    }

    /** {@code SDO_GEOMETRY} di Oracle Spatial, con o senza lo schema {@code MDSYS}. */
    @Override
    public boolean isSpatialType(String typeName) {
        String t = typeName == null ? "" : typeName.toUpperCase(Locale.ROOT);
        return t.equals("SDO_GEOMETRY") || t.equals("MDSYS.SDO_GEOMETRY");
    }

    /** {@code SDO_UTIL.TO_WKTGEOMETRY}. */
    @Override
    public String spatialAsWkt(String quotedColumn) {
        return "SDO_UTIL.TO_WKTGEOMETRY(" + quotedColumn + ")";
    }

    /** Oracle non ha escape: {@code 'AB' || CHR(13) || 'CD'}. */
    @Override
    public String controlLiteral(String text) {
        return ControlCharacters.joined(ControlCharacters.pieces(text, this::stringLiteral, "CHR(%d)"::formatted),
                " || ");
    }

    /** {@code TIMESTAMP WITH TIME ZONE} e {@code WITH LOCAL TIME ZONE} hanno un numero di Oracle. */
    @Override
    public int standardType(int driverType) {
        return driverType == TIMESTAMPTZ || driverType == TIMESTAMPLTZ ? java.sql.Types.TIMESTAMP_WITH_TIMEZONE
                : driverType;
    }

    @Override
    public String textLiteral(String text, int jdbcType) {
        return OracleLiterals.text(text, jdbcType, this::stringLiteral);
    }

    /** I caratteri di controllo si scrivono dentro i pezzi di un testo lungo, che devono restare sotto il limite. */
    @Override
    public String shownTextLiteral(String text, int jdbcType) {
        return OracleLiterals.text(text, jdbcType,
                s -> ControlCharacters.in(s) ? controlLiteral(s) : stringLiteral(s));
    }

    @Override
    public deer.client.db.LongBinaries longBinaries() {
        return OracleLiterals.BINARIES;
    }

    /**
     * Oracle non ha booleani in SQL (1 e 0) e scrive i binari con {@code HEXTORAW}; uno vuoto può venire solo da un
     * {@code BLOB}, perché un {@code RAW} vuoto è {@code NULL}.
     */
    @Override
    public String valueLiteral(Object value, int jdbcType) {
        if (value instanceof Boolean b) {
            return b ? "1" : "0";
        }
        if (value instanceof byte[] bytes) {
            if (OracleLiterals.BINARIES.tooLong(bytes)) {
                throw new deer.client.core.ExplainedArgumentException(
                        deer.client.core.Explanation.of(OracleProblem.LONG_BINARY, bytes.length));
            }
            return bytes.length == 0 ? "EMPTY_BLOB()" : "HEXTORAW('" + DatabasePlugin.hex(bytes) + "')";
        }
        if (value instanceof String s && DatabasePlugin.numberText(value, jdbcType) == null) {
            return textLiteral(s, jdbcType);
        }
        if (value instanceof java.time.OffsetDateTime || value instanceof java.time.Instant) {
            // Uno scostamento zero si scrive +00:00: Z, per Oracle, non è un fuso.
            return textLiteral(DatabasePlugin.temporalText(value), java.sql.Types.TIMESTAMP_WITH_TIMEZONE);
        }
        return DatabasePlugin.super.valueLiteral(value, jdbcType);
    }

    /** Oracle passa i LOB vuoti come NULL con i normali parametri di testo e byte. */
    @Override
    public String writeValueExpression(Object value, ColumnDef column) {
        int type = column.jdbcType();
        if (value instanceof String text && text.isEmpty()
                && (type == java.sql.Types.CLOB || type == java.sql.Types.NCLOB)) {
            return textLiteral(text, type);
        }
        if (value instanceof byte[] bytes && bytes.length == 0 && type == java.sql.Types.BLOB) {
            return valueLiteral(bytes, type);
        }
        return null;
    }

    /** Oracle commenta tabelle e viste con {@code COMMENT ON TABLE}, le viste materializzate col loro nome. */
    @Override
    public java.util.Optional<String> commentSql(MetaNode node, String comment) {
        String kind = switch (node.kind()) {
            case TABLE, VIEW -> "TABLE";
            case MATERIALIZED_VIEW -> "MATERIALIZED VIEW";
            default -> null;
        };
        return kind == null ? java.util.Optional.empty() : java.util.Optional.of("COMMENT ON " + kind + " "
                + qualified(node) + " IS " + stringLiteral(comment));
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione scritta da altri

    /** Il driver thin; {@code jdbc:oracle:oci:} chiederebbe il client nativo, ma l'URL resta di Oracle. */
    @Override
    public List<String> urlPrefixes() {
        return List.of("jdbc:oracle:");
    }

    /**
     * Lo schema degli URL ({@code oracle://}), il nome del driver Python
     * ({@code oracledb}), l'id di DBeaver ({@code oracle_thin}) e di DataGrip
     * ({@code oracle}).
     */
    @Override
    public List<String> knownNames() {
        return List.of("oracle", "oracle_thin", "oracle.thin", "oracledb", "ojdbc");
    }

    /** Le immagini di Gerald Venzl e quelle del registro di Oracle, con e senza il registro. */
    @Override
    public List<String> dockerImages() {
        return List.of("gvenzl/oracle-free", "gvenzl/oracle-xe", "container-registry.oracle.com/database/free",
                "database/free", "container-registry.oracle.com/database/express", "database/express",
                "container-registry.oracle.com/database/enterprise", "database/enterprise",
                "container-registry.oracle.com/database/adb-free", "database/adb-free");
    }

    /** {@code tnsnames.ora}, il file dei nomi di servizio di Oracle Net. */
    @Override
    public List<deer.client.db.ConnectionFileFormat> connectionFileFormats() {
        return List.of(new TnsNamesFormat(), new OracleConnectionsJsonFormat());
    }

    // ---------------------------------------------------------------------
    // Password scaduta

    /** ORA-28001: la password è scaduta. ORA-28002 («scadrà tra n giorni») è solo un avviso. */
    static final int PASSWORD_EXPIRED = 28001;
    /** La proprietà del driver thin che cambia la password durante l'accesso. */
    static final String NEW_PASSWORD_PROPERTY = "oracle.jdbc.newPassword";

    @Override
    public boolean passwordExpired(String sqlState, int vendorCode, String message) {
        return vendorCode == PASSWORD_EXPIRED || (message != null && message.contains("ORA-28001"));
    }

    /**
     * {@code oracle.jdbc.newPassword}: il driver thin si autentica con la
     * password scaduta e la sostituisce con quella nuova nello stesso accesso.
     * Non serve SQL.
     */
    @Override
    public Map<String, String> changePasswordProperties(char[] newPassword) {
        if (newPassword == null || newPassword.length == 0) {
            return Map.of();
        }
        return Map.of(NEW_PASSWORD_PROPERTY, new String(newPassword));
    }

    /**
     * Oracle legge sempre con un cursore lato server, {@code fetchSize} righe
     * per viaggio (il predefinito del driver è 10, «defaultRowPrefetch»), in
     * qualunque stato dell'auto-commit. Misurato con ojdbc17 23.26.4 e 20 ms di
     * andata e ritorno: la prima pagina arriva con un viaggio, le dieci
     * successive con 2 invece di 4. Nessuna
     * proprietà: il fetch size lo dà la sessione a ogni istruzione.
     */
    static final deer.client.db.FetchStrategy FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.ALWAYS;
        }

        @Override
        public String toString() {
            return "FetchStrategy Oracle";
        }
    };

    /**
     * Una pagina più una riga al primo viaggio, poi viaggi che raddoppiano:
     * senza, il driver ne chiederebbe 10 per viaggio.
     */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return FETCH;
    }

    /**
     * Numeri, date e intervalli si cercano con {@code TO_CHAR}, le date nella
     * forma ISO. {@code LONG} non si confronta, gli altri tipi non si convertono.
     */
    @Override
    public Optional<String> searchableText(ColumnDef column) {
        String name = quoteIdentifier(column.name());
        String type = column.typeName() == null ? "" : column.typeName().toUpperCase(java.util.Locale.ROOT);
        if (type.equals("DATE") || type.startsWith("TIMESTAMP")) {
            return Optional.of("TO_CHAR(" + name + ", 'YYYY-MM-DD HH24:MI:SS')");
        }
        if (type.equals("NUMBER") || type.equals("FLOAT") || type.startsWith("BINARY_")
                || type.startsWith("INTERVAL")) {
            return Optional.of("TO_CHAR(" + name + ")");
        }
        return type.startsWith("LONG") || !DatabasePlugin.textType(column.jdbcType()) ? Optional.empty()
                : Optional.of(name);
    }

    /** Oracle non accetta i nomi delle colonne dopo una tabella derivata. */
    @Override
    public String renamedColumnsQuery(String query, java.util.List<String> names) {
        return deer.client.db.AnalysisSql.renamedWithCte(this, query, names);
    }

    /** Oracle non ha {@code OVERRIDING SYSTEM VALUE}: per scrivere la chiave va cambiata la colonna. */
    @Override
    public deer.client.db.AssignedColumns assignedColumns(Connection connection, TableInfo table)
            throws SQLException {
        return deer.client.db.AssignedColumns.read(connection, table, "SELECT COLUMN_NAME"
                + " FROM ALL_TAB_IDENTITY_COLS WHERE OWNER = ? AND TABLE_NAME = ? AND GENERATION_TYPE = 'ALWAYS'",
                deer.client.db.IdentityInsert.REFUSED);
    }

    @Override
    public String lockedQuery(String select) {
        return select + "\nFOR UPDATE";
    }

    @Override
    public String catalogStamp(java.sql.Connection connection, String catalog, String schema)
            throws java.sql.SQLException {
        try (var statement = connection.prepareStatement("""
                select count(*) || ':' || to_char(max(last_ddl_time), 'YYYYMMDDHH24MISS')
                from all_objects where owner = ?""")) {
            statement.setString(1, schema);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? String.valueOf(rows.getString(1)) : "";
            }
        }
    }

    @Override
    public java.util.Set<String> sourcesWithout(Connection connection, String word) throws SQLException {
        java.util.Set<String> out = new java.util.HashSet<>();
        try (var statement = connection.prepareStatement("""
                SELECT owner, name, REPLACE(type, ' BODY')
                FROM all_source
                WHERE owner NOT IN (SELECT username FROM all_users WHERE oracle_maintained = 'Y')
                GROUP BY owner, name, REPLACE(type, ' BODY')
                HAVING SUM(CASE WHEN UPPER(text) LIKE UPPER(?)
                        OR (line = 1 AND LOWER(text) LIKE '%wrapped%') THEN 1 ELSE 0 END) = 0
                """)) {
            statement.setString(1, "%" + word + "%");
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    MetaKind kind = switch (rows.getString(3)) {
                        case "PROCEDURE" -> MetaKind.PROCEDURE;
                        case "FUNCTION" -> MetaKind.FUNCTION;
                        case "PACKAGE" -> MetaKind.PACKAGE;
                        case "TRIGGER" -> MetaKind.TRIGGER;
                        case "TYPE" -> MetaKind.TYPE;
                        default -> null;
                    };
                    if (kind != null) {
                        out.add(DatabasePlugin.sourceKey(kind, rows.getString(1), rows.getString(2)));
                    }
                }
            }
        }
        return out;
    }
    @Override
    public java.util.Optional<String> createIfMissing(MetaNode node, String ddl) {
        String type = switch (node.kind()) {
            case TABLE, VIEW, SEQUENCE, PROCEDURE, FUNCTION, PACKAGE, TRIGGER, SYNONYM, TYPE -> node.kind().name();
            case MATERIALIZED_VIEW -> "MATERIALIZED VIEW";
            default -> null;
        };
        if (type == null) {
            return java.util.Optional.empty();
        }
        String owner = node.schema() == null || node.schema().isEmpty()
                ? "SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')" : stringLiteral(node.schema());
        StringBuilder out = new StringBuilder("DECLARE\n  n NUMBER;\nBEGIN\n  SELECT COUNT(*) INTO n FROM "
                + "all_objects WHERE owner = " + owner + " AND object_name = " + stringLiteral(node.name())
                + " AND object_type = '" + type + "';\n  IF n = 0 THEN\n");
        for (String statement : deer.client.db.IfMissing.statements(flavor(), ddl)) {
            out.append("    EXECUTE IMMEDIATE ").append(stringLiteral(statement)).append(";\n");
        }
        return java.util.Optional.of(out.append("  END IF;\nEND;\n/\n").toString());
    }

    @Override
    public java.util.List<deer.client.db.AdminScript> adminScripts() {
        return java.util.List.of(
                new deer.client.db.AdminScript("sessions", 1, "SELECT_CATALOG_ROLE",
                        "SELECT sid, serial#, username, status, machine, program FROM v$session WHERE type = 'USER'"),
                new deer.client.db.AdminScript("blocking", 1, "SELECT_CATALOG_ROLE",
                        "SELECT sid, blocking_session, event, seconds_in_wait FROM v$session WHERE blocking_session IS NOT NULL"),
                new deer.client.db.AdminScript("sizes", 1, "SELECT_CATALOG_ROLE",
                        "SELECT owner, ROUND(SUM(bytes) / 1048576) AS size_mb FROM dba_segments GROUP BY owner ORDER BY size_mb DESC"),
                new deer.client.db.AdminScript("invalid", 1, "SELECT_CATALOG_ROLE",
                        "SELECT owner, object_type, object_name FROM dba_objects WHERE status <> 'VALID' ORDER BY 1, 2, 3"));
    }


    @Override
    public java.util.Set<deer.client.core.SignIn.Kind> signInKinds() {
        return java.util.EnumSet.allOf(deer.client.core.SignIn.Kind.class);
    }

    /** Con un gettone ojdbc non vuole utente e password; il server lo accetta solo su TCPS. */
    @Override
    public void applyToken(java.util.Properties props, String token) {
        props.remove("user");
        props.remove("password");
        props.setProperty("oracle.jdbc.accessToken", token);
    }

    @Override
    public java.util.List<String> versionTypes(int majorVersion) {
        java.util.List<String> types = new java.util.ArrayList<>();
        if (majorVersion >= 21) {
            types.add("JSON");
        }
        if (majorVersion >= 23) {
            types.add("VECTOR(3, FLOAT32)");
        }
        return types;
    }
    @Override
    public List<MetaNode> annotate(Connection connection, MetaNode parent, List<MetaNode> nodes) {
        return parent.folderOf() == MetaKind.TABLE && parent.schema() != null
                ? OracleImmutable.annotate(connection, parent.schema(), nodes) : nodes;
    }

    @Override
    public List<String> routineGrants(Connection connection, MetaNode routine) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT grantee, grantable FROM all_tab_privs "
                + "WHERE table_schema = ? AND table_name = ? AND privilege = 'EXECUTE' AND grantee <> table_schema "
                + "ORDER BY 1")) {
            ps.setString(1, routine.schema());
            ps.setString(2, routine.name());
            List<String> out = new java.util.ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String who = rs.getString(1);
                    out.add("GRANT EXECUTE ON " + qualified(routine) + " TO "
                            + (who.equals("PUBLIC") ? who : quoteIdentifier(who))
                            + ("YES".equals(rs.getString(2)) ? " WITH GRANT OPTION" : "") + ";");
                }
            }
            return out;
        }
    }

    @Override
    public java.util.List<deer.client.db.VersionTarget> targetVersions() {
        return java.util.List.of(
                new deer.client.db.VersionTarget("11.2", 11, 2),
                new deer.client.db.VersionTarget("12.1", 12, 1),
                new deer.client.db.VersionTarget("12.2", 12, 2),
                new deer.client.db.VersionTarget("18", 18, 0),
                new deer.client.db.VersionTarget("19", 19, 0),
                new deer.client.db.VersionTarget("21", 21, 0),
                new deer.client.db.VersionTarget("23", 23, 0));
    }

    @Override
    public java.util.List<deer.client.db.VersionFeature> versionFeatures() {
        return java.util.List.of(
                new deer.client.db.VersionFeature("IDENTITY",
                        "\\bGENERATED\\b[^,]*?\\bAS\\s+IDENTITY\\b", new deer.client.db.VersionTarget("12.1", 12, 1)),
                new deer.client.db.VersionFeature("INVISIBLE",
                        "\\bINVISIBLE\\b", new deer.client.db.VersionTarget("12.1", 12, 1)),
                new deer.client.db.VersionFeature("ACCESSIBLE BY",
                        "\\bACCESSIBLE\\s+BY\\b", new deer.client.db.VersionTarget("12.1", 12, 1)),
                new deer.client.db.VersionFeature("COLLATE",
                        "\\bCOLLATE\\s+\\w+", new deer.client.db.VersionTarget("12.2", 12, 2)),
                new deer.client.db.VersionFeature("PRIVATE TEMPORARY TABLE",
                        "\\bPRIVATE\\s+TEMPORARY\\b", new deer.client.db.VersionTarget("18", 18, 0)),
                new deer.client.db.VersionFeature("JSON",
                        "[\\s(,]\\w+\\s+JSON\\s*(?=[,)]|NOT\\b|DEFAULT\\b)", new deer.client.db.VersionTarget("21", 21, 0)),
                new deer.client.db.VersionFeature("BLOCKCHAIN/IMMUTABLE TABLE",
                        "\\b(?:BLOCKCHAIN|IMMUTABLE)\\s+TABLE\\b", new deer.client.db.VersionTarget("21", 21, 0)),
                new deer.client.db.VersionFeature("BOOLEAN",
                        "[(,]\\s*\\w+\\s+BOOLEAN\\b", new deer.client.db.VersionTarget("23", 23, 0)),
                new deer.client.db.VersionFeature("VECTOR",
                        "\\bVECTOR\\s*\\(", new deer.client.db.VersionTarget("23", 23, 0)),
                new deer.client.db.VersionFeature("IF NOT EXISTS",
                        "\\bIF\\s+NOT\\s+EXISTS\\b", new deer.client.db.VersionTarget("23", 23, 0)),
                new deer.client.db.VersionFeature("DOMAIN",
                        "\\bCREATE\\s+(?:OR\\s+REPLACE\\s+)?(?:USECASE\\s+)?DOMAIN\\b", new deer.client.db.VersionTarget("23", 23, 0)));
    }

    @Override
    public java.util.List<String> spaceClauses() {
        return java.util.List.of(
                "\\bPCTFREE\\s+\\d+",
                "\\bPCTUSED\\s+\\d+",
                "\\bINITRANS\\s+\\d+",
                "\\bMAXTRANS\\s+\\d+",
                "\\bSTORAGE\\s*\\([^()]*\\)",
                "\\bSEGMENT\\s+CREATION\\s+(?:IMMEDIATE|DEFERRED)\\b",
                "\\bNOCOMPRESS\\b",
                "\\b(?:ROW\\s+STORE\\s+)?COMPRESS(?:\\s+(?:FOR\\s+\\w+(?:\\s+(?:LOW|HIGH))?|BASIC|ADVANCED|\\d+))?\\b",
                "\\b(?:NO)?LOGGING\\b");
    }

    @Override
    public java.util.Optional<deer.client.db.DatabaseCopy> databaseCopy() {
        return java.util.Optional.of(new OracleDatabaseCopy());
    }
}
