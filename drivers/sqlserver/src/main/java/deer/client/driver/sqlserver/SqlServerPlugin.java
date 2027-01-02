package deer.client.driver.sqlserver;

import deer.client.db.SessionSetting;
import deer.client.db.ScriptDialect;
import deer.client.db.SyntaxProblem;
import deer.client.db.ControlCharacters;
import deer.client.db.DbText;
import deer.client.db.SqlFunctionText;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.DdlWriter;
import deer.client.db.DriverSource;
import deer.client.db.IndexDef;
import deer.client.db.IndexRows;
import deer.client.db.MavenArtifact;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.ServerDatabase;
import deer.client.db.TableInfo;
import deer.client.sql.SqlFlavor;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Microsoft SQL Server e Azure SQL con il driver mssql-jdbc. Il driver è sotto
 * licenza MIT ma non è incluso: si scarica da Maven Central quando serve,
 * con la verifica SHA-256, come gli altri driver scaricati.
 *
 * <p>Il navigator mostra gli schemi del database del profilo ({@code dbo} e
 * quelli dell'utente); {@code sys}, {@code INFORMATION_SCHEMA}, {@code guest}
 * e gli schemi dei ruoli {@code db_*} sono di sistema. Gli identificatori si
 * scrivono tra parentesi quadre, che non dipendono da {@code QUOTED_IDENTIFIER}.
 * Cifratura e certificato si impostano con le proprietà del profilo, per
 * esempio {@code encrypt} e {@code trustServerCertificate}.
 */
public final class SqlServerPlugin implements DatabasePlugin {
    @Override
    public java.util.Optional<deer.client.db.Routines> routines() {
        return java.util.Optional.of(new SqlServerRoutines(this));
    }

    private static final String TIME_AS_DATETIME = "sendTimeAsDatetime";
    /** Una data come la tiene la griglia: il giorno e, se c'è, l'ora. */
    private static final java.util.regex.Pattern DATE_TIME = java.util.regex.Pattern.compile(
            "(\\d{4}-\\d{2}-\\d{2})(?: (\\d{2}:\\d{2})(:\\d{2}(?:\\.\\d+)?)?)?");
    static final MavenArtifact MSSQL_JDBC = new MavenArtifact("com.microsoft.sqlserver", "mssql-jdbc",
            "13.6.3.jre11", "68d62bf746aebd53379d85d98dcf52f71c1ea959341f3e649bd15eedd43964a6", 1_585_245L,
            "MIT License", "https://github.com/microsoft/mssql-jdbc/blob/main/LICENSE");

    private static final Set<String> SYSTEM_SCHEMAS = Set.of("sys", "information_schema", "guest");

    @Override
    public boolean startupDmlInTransaction() {
        return true;
    }

    /** 41368: tabella ottimizzata per la memoria in READ COMMITTED; 7391: server collegato senza transazioni distribuite. */
    @Override
    public boolean startupRefusedInTransaction(SQLException error) {
        return error.getErrorCode() == 41368 || error.getErrorCode() == 7391;
    }

    @Override
    public java.util.List<SessionSetting> sessionSettings() {
        return java.util.List.of(
                SessionSetting.choice("NOCOUNT", "SET NOCOUNT {}", "OFF", "ON", "OFF"),
                SessionSetting.choice("ARITHABORT", "SET ARITHABORT {}", "OFF", "ON", "OFF"),
                SessionSetting.choice("ANSI_NULLS", "SET ANSI_NULLS {}", "ON", "ON", "OFF"),
                SessionSetting.choice("ANSI_WARNINGS", "SET ANSI_WARNINGS {}", "ON", "ON", "OFF"),
                SessionSetting.choice("ANSI_PADDING", "SET ANSI_PADDING {}", "ON", "ON", "OFF"),
                SessionSetting.choice("QUOTED_IDENTIFIER", "SET QUOTED_IDENTIFIER {}", "ON", "ON", "OFF"),
                SessionSetting.choice("XACT_ABORT", "SET XACT_ABORT {}", "OFF", "ON", "OFF"),
                SessionSetting.choice("DEADLOCK_PRIORITY", "SET DEADLOCK_PRIORITY {}", "NORMAL", "LOW", "NORMAL", "HIGH"),
                SessionSetting.number("LOCK_TIMEOUT", "SET LOCK_TIMEOUT {}", "-1"),
                SessionSetting.number("ROWCOUNT", "SET ROWCOUNT {}", "0"));
    }

    @Override
    public java.util.Optional<deer.client.db.admin.SizeSource> sizeEstimates() {
        return java.util.Optional.of(new SqlServerSizes());
    }

    @Override
    public String id() {
        return "sqlserver";
    }

    @Override
    public List<deer.client.db.ConnectionFileFormat> connectionFileFormats() {
        return List.of(new RegisteredServersFormat());
    }

    @Override
    public String displayName() {
        return "Microsoft SQL Server";
    }

    @Override
    public int defaultPort() {
        return 1433;
    }

    @Override
    public boolean fileBased() {
        return false;
    }

    @Override
    public deer.client.sql.IdentifierCase identifierCase() {
        return deer.client.sql.IdentifierCase.PRESERVED;
    }

    /**
     * Un nome senza schema va nello schema dell'utente e poi in {@code dbo}: lo schema lo dice
     * {@code OBJECT_ID}, che risolve il nome come le query.
     */
    @Override
    public java.util.Optional<deer.client.db.TableOrigin> locateTable(java.sql.Connection connection,
            deer.client.sql.SingleTableSelect source, java.util.function.Consumer<java.sql.Statement> running)
            throws java.sql.SQLException {
        if (source.schema() != null) {
            return DatabasePlugin.super.locateTable(connection, source, running);
        }
        try (java.sql.PreparedStatement ps = connection
                .prepareStatement("SELECT OBJECT_SCHEMA_NAME(OBJECT_ID(?))")) {
            ps.setString(1, quoteIdentifier(source.table()));
            running.accept(ps);
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                return java.util.Optional.ofNullable(rs.next() ? rs.getString(1) : null)
                        .map(schema -> deer.client.db.TableOrigin.of(null, schema, true, source));
            }
        }
    }

    @Override
    public boolean describesWithoutRunning() {
        return true;
    }

    @Override
    public SqlFlavor flavor() {
        return SqlFlavor.SQLSERVER;
    }

    @Override
    public ScriptDialect scriptDialect() {
        return new ScriptDialect(ScriptDialect.Style.SQLCMD,
                Set.of(":SETVAR", ":R", ":CONNECT", ":ON", ":OUT", ":EXIT", ":QUIT"));
    }

    @Override
    public java.util.Optional<deer.client.db.ProjectPackages> projectPackages() {
        return java.util.Optional.of(new SqlServerPackages());
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Download(MSSQL_JDBC, "com.microsoft.sqlserver.jdbc.SQLServerDriver");
    }

    /**
     * {@code jdbc:sqlserver://host:porta;databaseName={db};applicationName=Deer Client}.
     * Il nome del database va tra graffe, così può contenere {@code ;}.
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
        StringBuilder url = new StringBuilder("jdbc:sqlserver://").append(host).append(':').append(port);
        if (!profile.database().isEmpty()) {
            url.append(";databaseName=").append(braced(profile.database()));
        }
        return url.append(";applicationName={Deer Client}").toString();
    }

    /**
     * Le ore partono come {@code TIME}: per difetto mssql-jdbc le manda come {@code DATETIME}, che arrotonda a
     * 1/300 di secondo e porta 23:59:59.9999999 a mezzanotte. Chi imposta la proprietà nel profilo, o la
     * scrive nell'URL, decide per sé.
     */
    @Override
    public java.util.Set<deer.client.core.SignIn.Kind> signInKinds() {
        return java.util.EnumSet.allOf(deer.client.core.SignIn.Kind.class);
    }

    /** Con un gettone mssql-jdbc rifiuta utente e password. */
    @Override
    public void applyToken(java.util.Properties props, String token) {
        props.remove("user");
        props.remove("password");
        props.setProperty("accessToken", token);
    }

    @Override
    public java.util.Properties connectionProperties(ConnectionProfile profile, char[] password) {
        java.util.Properties props = DatabasePlugin.super.connectionProperties(profile, password);
        boolean chosen = props.stringPropertyNames().stream().anyMatch(TIME_AS_DATETIME::equalsIgnoreCase)
                || profile.customUrl().toLowerCase(Locale.ROOT).contains(TIME_AS_DATETIME.toLowerCase(Locale.ROOT));
        if (!chosen) {
            props.setProperty(TIME_AS_DATETIME, "false");
        }
        // Senza, un vettore arriva come oggetto del driver: come testo JSON si legge ed esporta intero.
        if (props.getProperty("vectorTypeSupport") == null) {
            props.setProperty("vectorTypeSupport", "off");
        }
        return props;
    }

    /** Un valore tra graffe per l'URL di mssql-jdbc, con le graffe chiuse raddoppiate. */
    static String braced(String value) {
        return "{" + value.replace("}", "}}") + "}";
    }

    /** Stato, sola lettura, accesso e database di sistema, con una sola lettura di {@code sys.databases}. */
    static final String DATABASES = "SELECT d.name, d.state_desc, d.is_read_only, HAS_DBACCESS(d.name), "
            + "CASE WHEN d.database_id <= 4 OR d.is_distributor = 1 THEN 1 ELSE 0 END "
            + "FROM sys.databases d ORDER BY d.name";

    @Override
    public boolean listsDatabases() {
        return true;
    }

    @Override
    public List<ServerDatabase> databases(Connection connection) throws SQLException {
        List<ServerDatabase> out = new java.util.ArrayList<>();
        try (java.sql.Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(DATABASES)) {
            while (rs.next()) {
                out.add(new ServerDatabase(rs.getString(1),
                        state(rs.getString(2), rs.getBoolean(3), rs.getInt(4) == 1), rs.getInt(5) == 1));
            }
        }
        return out;
    }

    /** Lo stato viene prima del permesso: di un database fuori linea il server nega anche l'accesso. */
    static ServerDatabase.State state(String described, boolean readOnly, boolean access) {
        return switch (described == null ? "" : described) {
            case "ONLINE" -> !access ? ServerDatabase.State.NO_ACCESS
                    : readOnly ? ServerDatabase.State.READ_ONLY : ServerDatabase.State.ONLINE;
            case "OFFLINE", "OFFLINE_SECONDARY" -> ServerDatabase.State.OFFLINE;
            case "RESTORING" -> ServerDatabase.State.RESTORING;
            default -> ServerDatabase.State.UNAVAILABLE;
        };
    }

    /** Con il database, se il nodo lo dice: il nome a tre parti vale da qualunque database della sessione. */
    @Override
    public String qualified(MetaNode node) {
        String name = DatabasePlugin.super.qualified(node);
        String catalog = node.catalog();
        if (catalog == null || catalog.isEmpty()) {
            return name;
        }
        boolean schema = node.schema() != null && !node.schema().isEmpty();
        return quoteIdentifier(catalog) + (schema ? "." : "..") + name;
    }

    @Override
    public boolean isSystemSchema(String schema) {
        String s = schema.toLowerCase(Locale.ROOT);
        return SYSTEM_SCHEMAS.contains(s) || s.startsWith("db_");
    }

    @Override
    public String quoteIdentifier(String identifier) {
        return "[" + identifier.replace("]", "]]") + "]";
    }

    /**
     * Le chiavi primarie di uno schema dalle viste {@code sys}, con le colonne
     * di {@code getPrimaryKeys}.
     *
     * @param sys il prefisso delle viste: {@code sys}, o {@code [database].sys}
     */
    static String primaryKeysSql(String sys) {
        return "SELECT t.name AS TABLE_NAME, c.name AS COLUMN_NAME, ic.key_ordinal AS KEY_SEQ, k.name AS PK_NAME"
                + " FROM " + sys + ".key_constraints k"
                + " JOIN " + sys + ".tables t ON t.object_id = k.parent_object_id"
                + " JOIN " + sys + ".schemas s ON s.schema_id = t.schema_id"
                + " JOIN " + sys + ".index_columns ic ON ic.object_id = k.parent_object_id"
                + " AND ic.index_id = k.unique_index_id AND ic.key_ordinal > 0"
                + " JOIN " + sys + ".columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id"
                + " WHERE k.type = 'PK' AND s.name = ? ORDER BY t.name, ic.key_ordinal";
    }

    /**
     * Le chiavi esterne di uno schema dalle viste {@code sys}, con le colonne
     * di {@code getImportedKeys} e i numeri JDBC delle regole. L'ordine è
     * quello del driver, per tabella riferita; tra due chiavi verso la stessa
     * tabella il driver non ne promette uno, qui è il nome del vincolo.
     *
     * @param sys il prefisso delle viste: {@code sys}, o {@code [database].sys}
     */
    static String foreignKeysSql(String sys) {
        return "SELECT t.name AS FKTABLE_NAME, f.name AS FK_NAME, fc.constraint_column_id AS KEY_SEQ,"
                + " rs.name AS PKTABLE_SCHEM, rt.name AS PKTABLE_NAME, c.name AS FKCOLUMN_NAME,"
                + " rc.name AS PKCOLUMN_NAME, " + rule("f.update_referential_action") + " AS UPDATE_RULE, "
                + rule("f.delete_referential_action") + " AS DELETE_RULE"
                + " FROM " + sys + ".foreign_keys f"
                + " JOIN " + sys + ".tables t ON t.object_id = f.parent_object_id"
                + " JOIN " + sys + ".schemas s ON s.schema_id = t.schema_id"
                + " JOIN " + sys + ".tables rt ON rt.object_id = f.referenced_object_id"
                + " JOIN " + sys + ".schemas rs ON rs.schema_id = rt.schema_id"
                + " JOIN " + sys + ".foreign_key_columns fc ON fc.constraint_object_id = f.object_id"
                + " JOIN " + sys + ".columns c ON c.object_id = fc.parent_object_id AND c.column_id = fc.parent_column_id"
                + " JOIN " + sys + ".columns rc ON rc.object_id = fc.referenced_object_id"
                + " AND rc.column_id = fc.referenced_column_id"
                + " WHERE s.name = ? ORDER BY t.name, rs.name, rt.name, f.name, fc.constraint_column_id";
    }

    /** Dal numero di {@code sys.foreign_keys} (0 nessuna azione, 1 cascata, 2 NULL, 3 predefinito) a quello JDBC. */
    private static String rule(String column) {
        return "CASE " + column + " WHEN 1 THEN " + java.sql.DatabaseMetaData.importedKeyCascade
                + " WHEN 2 THEN " + java.sql.DatabaseMetaData.importedKeySetNull
                + " WHEN 3 THEN " + java.sql.DatabaseMetaData.importedKeySetDefault
                + " ELSE " + java.sql.DatabaseMetaData.importedKeyNoAction + " END";
    }

    /**
     * Colonne, chiavi primarie ed esterne con tre query sulle viste
     * {@code sys}: {@code sp_columns}, che il driver usa, è lenta con molte
     * tabelle ({@link SqlServerColumns}), {@code sp_pkeys} e
     * {@code sp_fkeys} vogliono una tabella alla volta. Se una query fallisce,
     * o lo schema non è nominato, quella parte la legge il driver.
     */
    @Override
    public List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            java.util.function.Consumer<List<MetaNode>> onNames) throws SQLException {
        List<TableInfo> tables = deer.client.db.JdbcMetadata.schemaModelWithViews(connection, catalog, schema,
                (c, cat, sch) -> named(sch) ? SqlServerColumns.read(c, sys(cat), sch) : null,
                (c, cat, sch) -> named(sch) ? deer.client.db.JdbcMetadata.keysFromQueries(c,
                        primaryKeysSql(sys(cat)), foreignKeysSql(sys(cat)), sch) : null,
                onNames);
        return named(schema) ? SqlServerComments.read(connection, sys(catalog), schema, null, tables) : tables;
    }

    /** Anche le descrizioni della tabella e delle colonne, che il driver non dà ({@link SqlServerComments}). */
    @Override
    public TableInfo tableInfo(Connection connection, MetaNode table) throws SQLException {
        return SqlServerComments.read(connection, sys(table.catalog()), table.schema(), table.name(),
                List.of(DatabasePlugin.super.tableInfo(connection, table))).getFirst();
    }

    private static boolean named(String schema) {
        return schema != null && !schema.isEmpty();
    }

    /** Il prefisso delle viste di catalogo: {@code sys}, o {@code [database].sys}. */
    private String sys(String catalog) {
        return catalog == null || catalog.isEmpty() ? "sys" : quoteIdentifier(catalog) + ".sys";
    }

    /** Utenti e ruoli del database, privilegi, manutenzione degli indici, job dell'Agent e statistiche. */
    @Override
    public java.util.Optional<deer.client.db.Recovery> recovery() {
        return java.util.Optional.of(new SqlServerRecovery());
    }

    @Override
    public java.util.Optional<deer.client.db.analytics.AnalyticsServer> analytics() {
        return java.util.Optional.of(new XmlaAnalytics());
    }

    @Override
    public boolean hasReportServer() {
        return true;
    }

    @Override
    public java.util.Optional<deer.client.core.Explanation> connectionAdvice(SQLException refused) {
        return SqlServerCloud.blockedAddress(refused.getErrorCode(), refused.getMessage()).map(ip ->
                deer.client.core.Explanation.of(SqlServerText.FIREWALL_BLOCKED, ip, SqlServerCloud.rule(ip)));
    }

    @Override
    public java.util.List<deer.client.db.catalog.ServerCatalogs> catalogs() {
        return java.util.List.of(new SqlServerExternalData(), new SqlServerPackageCatalog(),
                new SqlServerProperties(), new SqlServerCloud());
    }

    @Override
    public deer.client.db.admin.AdminDialect admin() {
        return new SqlServerAdmin(this);
    }

    @Override
    public java.util.Map<String, deer.client.db.ObjectState> objectStates(Connection connection, String container)
            throws SQLException {
        return deer.client.db.ObjectState.read(connection, "SELECT o.name, COALESCE(t.is_disabled, 0), o.modify_date "
                + "FROM sys.objects o LEFT JOIN sys.triggers t ON t.object_id = o.object_id "
                + "WHERE SCHEMA_NAME(o.schema_id) = ?", container);
    }

    @Override
    public java.util.Map<String, String> tableNotes(Connection connection, String catalog, String schema) {
        String sys = (catalog == null || catalog.isBlank() ? "" : quoteIdentifier(catalog) + ".") + "sys.";
        java.util.Map<String, String> out = new java.util.HashMap<>();
        // Una sola passata su sys.tables: un join con sé stessa, con migliaia di tabelle, dura minuti.
        try (var ps = connection.prepareStatement("SELECT OBJECT_NAME(t.history_table_id, d.id), "
                + "OBJECT_SCHEMA_NAME(t.object_id, d.id) + '.' + t.name FROM " + sys + "tables t "
                + "CROSS JOIN (SELECT COALESCE(DB_ID(?), DB_ID()) AS id) d "
                + "WHERE t.temporal_type = 2 AND OBJECT_SCHEMA_NAME(t.history_table_id, d.id) = ?")) {
            ps.setString(1, catalog == null || catalog.isBlank() ? null : catalog);
            ps.setString(2, schema);
            try (var rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getString(1), "SYSTEM_VERSIONING HISTORY · " + rs.getString(2));
                }
            }
        } catch (SQLException e) {
            // Versioni senza tabelle temporali: nessuna nota.
        }
        return out;
    }

    @Override
    public java.util.Optional<deer.client.db.restore.RestoreDialect> restore() {
        return java.util.Optional.of(new SqlServerRestore());
    }

    @Override
    public java.util.Optional<deer.client.db.events.EventSessions> eventSessions() {
        return java.util.Optional.of(new SqlServerEventSessions(this));
    }

    @Override
    public Optional<deer.client.db.search.TextSearch> textSearch() {
        return Optional.of(new SqlServerTextSearch(this));
    }

    @Override
    public Optional<deer.client.db.search.SpecialIndexes> specialIndexes() {
        return Optional.of(new SqlServerSpecialIndexes(this));
    }

    @Override
    public List<ObjectFolder> extraFolders() {
        return List.of(
                new ObjectFolder(MetaKind.XML_SCHEMA, DbText.XML_SCHEMAS.text(),
                        "SELECT name, 'XML' FROM sys.xml_schema_collections WHERE SCHEMA_NAME(schema_id) = ? "
                                + "AND xml_collection_id > 1 ORDER BY 1"),
                new ObjectFolder(MetaKind.TEXT_INDEX, DbText.TEXT_INDEXES.text(),
                        "SELECT o.name, c.name FROM sys.fulltext_indexes i "
                                + "JOIN sys.objects o ON o.object_id = i.object_id "
                                + "JOIN sys.fulltext_catalogs c ON c.fulltext_catalog_id = i.fulltext_catalog_id "
                                + "WHERE SCHEMA_NAME(o.schema_id) = ? ORDER BY 1"),
                // I cataloghi sono del database: il parametro dello schema non li filtra.
                new ObjectFolder(MetaKind.TEXT_CATALOG, DbText.TEXT_CATALOGS.text(),
                        "SELECT name, '' FROM sys.fulltext_catalogs WHERE SCHEMA_ID(?) IS NOT NULL ORDER BY 1"),
                new ObjectFolder(MetaKind.SEQUENCE, DbText.SEQUENCES.text(),
                        "SELECT s.name, TYPE_NAME(s.user_type_id) FROM sys.sequences s "
                                + "WHERE SCHEMA_NAME(s.schema_id) = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.TRIGGER, DbText.TRIGGERS.text(),
                        "SELECT t.name, OBJECT_NAME(t.parent_id) FROM sys.triggers t "
                                + "JOIN sys.objects o ON o.object_id = t.object_id "
                                + "WHERE SCHEMA_NAME(o.schema_id) = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.SYNONYM, DbText.SYNONYMS.text(),
                        "SELECT name, base_object_name FROM sys.synonyms WHERE SCHEMA_NAME(schema_id) = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.TYPE, DbText.TYPES.text(),
                        "SELECT name, CASE WHEN is_table_type = 1 THEN 'table' ELSE TYPE_NAME(system_type_id) END "
                                + "FROM sys.types WHERE is_user_defined = 1 AND SCHEMA_NAME(schema_id) = ? ORDER BY 1"));
    }

    /**
     * {@code SELECT TOP (n)}: il limite va dopo {@code SELECT} (e dopo
     * {@code DISTINCT}, se c'è).
     */
    @Override
    public String limitRows(String select, int limit) {
        String query = DatabasePlugin.stripTerminator(select);
        if (limit <= 0) {
            return query;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?is)^(\\s*SELECT(\\s+DISTINCT)?)\\s")
                .matcher(query);
        if (!m.find()) {
            return query;
        }
        return m.group(1) + " TOP (" + limit + ")" + query.substring(m.end(1));
    }

    /**
     * Un testo non Unicode ({@code char}, {@code varchar}) si confronta con un
     * {@code varchar}. mssql-jdbc manda le stringhe come {@code nvarchar}
     * ({@code sendStringParametersAsUnicode}, predefinito): il confronto
     * converte la colonna e, con una collation SQL come quella predefinita
     * {@code SQL_Latin1_General_CP1_CI_AS}, segue le regole Unicode invece di
     * quelle dell'{@code ORDER BY} sulla colonna. Le pagine per chiave
     * perdevano righe (provato su SQL Server 2022). Con il
     * {@code CAST} vale la collation della colonna, e l'indice si usa.
     */
    @Override
    public String keyParameter(ColumnDef column) {
        return switch (column.jdbcType()) {
            case java.sql.Types.CHAR, java.sql.Types.VARCHAR -> "CAST(? AS VARCHAR("
                    + (column.size() > 0 && column.size() <= 8000 ? String.valueOf(column.size()) : "MAX") + "))";
            default -> "?";
        };
    }

    /**
     * {@code SELECT TOP (n) * FROM ...}: funziona anche senza
     * {@code ORDER BY}, a differenza di {@code OFFSET ... FETCH}.
     */
    @Override
    public String dataQuery(MetaNode table, String where, String orderBy, int limit) {
        String query = selectFrom(table, where, orderBy);
        if (limit <= 0) {
            return query;
        }
        return "SELECT TOP (" + limit + ") *" + query.substring("SELECT *".length());
    }

    @Override
    public String dataSearchQuery(MetaNode table, String condition, int limit) {
        // NOWAIT vale solo per questa tabella. Un lock incompatibile produce
        // l'errore 1222: la ricerca lo mostra e passa alla tabella successiva.
        return "SELECT TOP (" + limit + ") * FROM " + qualified(table) + " WITH (NOWAIT)\nWHERE " + condition;
    }

    /**
     * Il piano stimato con {@code SET SHOWPLAN_ALL ON}, che restituisce il piano
     * senza eseguire l'istruzione; con {@code analyze}, {@code SET STATISTICS
     * XML ON}, che la esegue e restituisce dopo i suoi risultati il piano XML
     * con i conteggi veri. Sono impostazioni di sessione: le spegne
     * {@link #explainCleanup(boolean)}.
     */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        return List.of(analyze ? "SET STATISTICS XML ON" : "SET SHOWPLAN_ALL ON",
                serverText(DatabasePlugin.stripTerminator(sql)));
    }

    @Override
    public java.util.Optional<deer.client.db.plan.PlanReader> planReader() {
        return java.util.Optional.of(new SqlServerPlanReader());
    }

    /** Conteggi per operazione delle DMV, dal 2019 accesi senza altre impostazioni. */
    @Override
    public java.util.Optional<deer.client.db.plan.PlanCapture> planCapture() {
        return java.util.Optional.of(new SqlServerPlanCapture());
    }

    @Override
    public java.util.Optional<deer.client.db.LivePlanSource> livePlan() {
        return java.util.Optional.of(new SqlServerLivePlan());
    }

    /** Un {@code MERGE} senza il punto e virgola finale è un errore (10713). */
    @Override
    public String serverText(String sql) {
        return SqlServerExecution.terminated(sql);
    }

    /** {@code SET SHOWPLAN_ALL OFF} o {@code SET STATISTICS XML OFF}. */
    @Override
    public List<String> explainCleanup(boolean analyze) {
        return List.of(analyze ? "SET STATISTICS XML OFF" : "SET SHOWPLAN_ALL OFF");
    }

    /** I {@code PRINT} e gli avvisi arrivano come catena di avvisi dello statement. */
    @Override
    public List<deer.client.db.ServerMessage> serverOutput(Connection connection, java.sql.Statement statement)
            throws SQLException {
        return deer.client.db.ServerMessage.fromWarnings(statement.getWarnings());
    }

    /** Le righe stimate dell'operatore che scrive, dal piano di {@code SET SHOWPLAN_ALL}. */
    @Override
    public java.util.OptionalLong estimateAffectedRows(Connection connection, String sql) throws SQLException {
        return SqlServerExecution.affectedRows(connection, sql);
    }

    /** Le righe dell'heap o dell'indice cluster in {@code sys.partitions}. */
    @Override
    public java.util.OptionalLong estimateTableRows(Connection connection, MetaNode table) throws SQLException {
        return SqlServerExecution.tableRows(connection, qualified(table));
    }

    /** {@code TOP (n)}, o {@code OFFSET ... FETCH} se la lettura ha già un {@code ORDER BY}. */
    @Override
    public String limitQuery(String select, int limit) {
        return SqlServerExecution.limitQuery(select, limit);
    }

    @Override
    public java.util.List<deer.client.db.lock.LockRule> lockRules() {
        return SqlServerLocks.RULES;
    }

    @Override
    public deer.client.db.lock.TableState tableState(Connection connection, String object, boolean index)
            throws SQLException {
        return SqlServerLocks.state(connection, object, index);
    }

    @Override
    public java.util.Optional<String> lockTimeoutStatement(int seconds) {
        return java.util.Optional.of("SET LOCK_TIMEOUT " + seconds * 1000);
    }

    /** In SQL Server il DDL sta nella transazione. */
    @Override
    public boolean transactionalDdl() {
        return true;
    }

    /**
     * Viste, procedure, funzioni e trigger con {@code OBJECT_DEFINITION}, che
     * dà il testo come l'ha scritto l'utente; le sequenze da
     * {@code sys.sequences}; le tabelle da {@link SqlServerTables} e gli indici
     * con il DDL generico, perché SQL Server non ha un comando che li scriva.
     */
    @Override
    public String ddl(Connection connection, MetaNode node) throws SQLException {
        String text = definition(connection, node);
        if (node.kind() == MetaKind.TABLE) {
            text += SqlServerSpaceOptions.script(connection, sys(node.catalog()) + ".", objectName(node));
        }
        String full = text;
        return switch (node.kind()) {
            case TABLE, VIEW, PROCEDURE, FUNCTION, TRIGGER -> full
                    + SqlServerProperties.script(connection, sys(node.catalog()), objectName(node));
            default -> full;
        };
    }

    @Override
    public java.util.Optional<deer.client.db.cloud.ServiceApi> serviceApi() {
        return java.util.Optional.of(SqlServerCloudApi.API);
    }

    /** L'istantanea vale solo se il database la consente ({@code ALLOW_SNAPSHOT_ISOLATION}). */
    @Override
    public boolean beginSnapshot(Connection connection) throws SQLException {
        try (var statement = connection.createStatement(); ResultSet rs = statement.executeQuery(
                "SELECT snapshot_isolation_state FROM sys.databases WHERE database_id = DB_ID()")) {
            if (!rs.next() || rs.getInt(1) != 1) {
                return false;
            }
        }
        // Il livello proprio del driver.
        connection.setTransactionIsolation(4096);
        connection.setAutoCommit(false);
        return true;
    }

    /** Impronta dai byte di ogni valore: nessuna conversione in testo che possa perdere cifre. */
    @Override
    public java.util.Optional<String> fingerprintSql(MetaNode table, java.util.List<String> columns,
            String filter) {
        StringBuilder row = new StringBuilder("CAST(0x AS varbinary(max))");
        for (String column : columns) {
            String bytes = "CAST(" + quoteIdentifier(column) + " AS varbinary(max))";
            row.append(" + ISNULL(0x01 + CAST(DATALENGTH(").append(bytes).append(") AS binary(8)) + ")
                    .append(bytes).append(", 0x00)");
        }
        return java.util.Optional.of("SELECT COUNT_BIG(*), COALESCE(SUM(CAST(CONVERT(bigint, SUBSTRING("
                + "HASHBYTES('SHA2_256', " + row + "), 1, 6)) AS decimal(38, 0))), 0) FROM " + qualified(table)
                + (filter.isEmpty() ? "" : " WHERE (" + filter + "\n)"));
    }

    @Override
    public java.util.Optional<String> reportHistorySql(String database, String path, boolean onlyFailed) {
        String where = (path.isEmpty() ? "" : " AND ItemPath = N" + deer.client.db.catalog.CatalogSql.literal(path))
                + (onlyFailed ? " AND Status <> 'rsSuccess'" : "");
        return java.util.Optional.of("SELECT TOP 1000 TimeStart, UserName, ItemPath, Status, RequestType, Format,"
                + " Parameters, TimeEnd, InstanceName, CAST(AdditionalInfo AS nvarchar(4000)) AS AdditionalInfo"
                + " FROM [" + database.replace("]", "]]") + "].dbo.ExecutionLog3 WHERE 1 = 1" + where
                + " ORDER BY TimeStart DESC");
    }

    @Override
    public boolean hasSchemaProperties() {
        return true;
    }

    @Override
    public java.util.List<deer.client.db.SchemaProperty> schemaProperties(Connection connection, String catalog,
            String schema, String as) throws SQLException {
        return SqlServerProperties.ofSchema(connection, sys(catalog), schema, as);
    }

    @Override
    public String ddlWithoutProperties(Connection connection, MetaNode node) throws SQLException {
        return definition(connection, node);
    }

    private String definition(Connection connection, MetaNode node) throws SQLException {
        return switch (node.kind()) {
            case VIEW, PROCEDURE, FUNCTION, TRIGGER -> {
                try (PreparedStatement ps = connection.prepareStatement("SELECT OBJECT_DEFINITION(OBJECT_ID(?))")) {
                    ps.setString(1, objectName(node));
                    try (ResultSet rs = ps.executeQuery()) {
                        String text = rs.next() ? rs.getString(1) : null;
                        yield text == null || text.isBlank() ? DdlWriter.unavailable(node) : text.strip() + "\n";
                    }
                }
            }
            case SEQUENCE -> {
                try (PreparedStatement ps = connection.prepareStatement("SELECT TYPE_NAME(user_type_id), "
                        + "CAST(start_value AS varchar(40)), CAST(increment AS varchar(40)), "
                        + "CAST(minimum_value AS varchar(40)), CAST(maximum_value AS varchar(40)), is_cycling "
                        + "FROM sys.sequences WHERE object_id = OBJECT_ID(?)")) {
                    ps.setString(1, objectName(node));
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            yield DdlWriter.unavailable(node);
                        }
                        yield "CREATE SEQUENCE " + qualified(node) + " AS " + rs.getString(1) + "\n    START WITH "
                                + rs.getString(2) + "\n    INCREMENT BY " + rs.getString(3) + "\n    MINVALUE "
                                + rs.getString(4) + "\n    MAXVALUE " + rs.getString(5) + "\n    "
                                + (rs.getBoolean(6) ? "CYCLE" : "NO CYCLE") + ";\n";
                    }
                }
            }
            case TABLE, SYSTEM_TABLE -> SqlServerTables.ddl(this, connection, node);
            case XML_SCHEMA -> SqlServerSpecialIndexes.collectionDdl(this, connection, node);
            case TEXT_INDEX -> new SqlServerTextSearch(this).ddl(connection, node);
            case TEXT_CATALOG -> new SqlServerTextSearch(this).createCatalogSql(node.name()) + "\n";
            default -> DatabasePlugin.super.ddl(connection, node);
        };
    }

    /** Il nome per {@code OBJECT_ID}: {@code [schema].[nome]}. */
    String objectName(MetaNode node) {
        return qualified(node);
    }

    /**
     * Le sessioni utente da {@code sys.dm_exec_sessions}, con l'istruzione in
     * corso da {@code sys.dm_exec_requests} e la sessione che le blocca. Serve
     * il permesso {@code VIEW SERVER STATE}.
     */
    @Override
    public Optional<deer.client.db.security.KeyVault> keyVault() {
        return Optional.of(new SqlServerKeys(this));
    }

    @Override
    public Optional<String> sessionsQuery() {
        return Optional.of("SELECT CAST(s.session_id AS varchar(10)) AS id, s.login_name AS user_name, "
                + "DB_NAME(s.database_id) AS database_name, COALESCE(r.status, s.status) AS state, t.text AS query, "
                + "COALESCE(r.start_time, s.login_time) AS started_at, "
                + "CASE WHEN r.blocking_session_id > 0 THEN CONCAT(r.wait_type, ' bloccata da ', r.blocking_session_id) "
                + "ELSE COALESCE(r.wait_type, '') END AS waiting "
                + "FROM sys.dm_exec_sessions s LEFT JOIN sys.dm_exec_requests r ON r.session_id = s.session_id "
                + "OUTER APPLY sys.dm_exec_sql_text(r.sql_handle) t WHERE s.is_user_process = 1 "
                + "ORDER BY s.session_id");
    }

    @Override
    public Optional<deer.client.db.ServerActivity> serverActivity() {
        return Optional.of(new SqlServerActivity());
    }

    /** SQL Server non interrompe l'istruzione di un'altra sessione senza chiuderla: nessuna istruzione. */
    @Override
    public Optional<String> sessionIdQuery() {
        return Optional.of("SELECT CAST(@@SPID AS varchar(10))");
    }

    @Override
    public Optional<String> waitsQuery() {
        return Optional.of("SELECT CAST(r.session_id AS varchar(10)), CAST(r.blocking_session_id AS varchar(10)), "
                + "s.login_name, s.program_name, t.text, DATEDIFF(SECOND, a.transaction_begin_time, GETDATE()) "
                + "FROM sys.dm_exec_requests r "
                + "LEFT JOIN sys.dm_exec_sessions s ON s.session_id = r.blocking_session_id "
                + "LEFT JOIN sys.dm_exec_connections c ON c.session_id = r.blocking_session_id "
                + "AND c.parent_connection_id IS NULL "
                + "OUTER APPLY sys.dm_exec_sql_text(c.most_recent_sql_handle) t "
                + "LEFT JOIN sys.dm_tran_session_transactions st ON st.session_id = r.blocking_session_id "
                + "LEFT JOIN sys.dm_tran_active_transactions a ON a.transaction_id = st.transaction_id "
                + "WHERE r.blocking_session_id > 0");
    }

    @Override
    public Optional<String> progressQuery(String id) {
        return Optional.of("SELECT CAST(percent_complete AS int) FROM sys.dm_exec_requests WHERE session_id = "
                + DatabasePlugin.numericSessionId(id) + " AND percent_complete > 0");
    }

    @Override
    public Optional<String> cancelSessionSql(String id) {
        DatabasePlugin.numericSessionId(id);
        return Optional.empty();
    }

    /** {@code KILL n}: chiude la sessione e annulla la sua transazione. */
    @Override
    public Optional<String> terminateSessionSql(String id) {
        return Optional.of("KILL " + DatabasePlugin.numericSessionId(id));
    }

    @Override
    public List<String> commonTypes() {
        return List.of("int", "bigint", "smallint", "tinyint", "bit", "decimal(18,2)", "numeric(18,2)", "money",
                "float", "real", "date", "time", "datetime2", "datetimeoffset", "datetime", "char(10)",
                "varchar(255)", "varchar(max)", "nvarchar(255)", "nvarchar(max)", "varbinary(max)", "uniqueidentifier",
                "xml");
    }

    /**
     * mssql-jdbc elenca procedure e funzioni insieme, sia in {@code getProcedures} sia in
     * {@code getFunctions}, e aggiunge {@code ;1} al nome di una procedura e {@code ;0} a quello di una
     * funzione.
     */
    @Override
    public Optional<String> routineName(MetaKind kind, String driverName) {
        int at = driverName == null ? -1 : driverName.lastIndexOf(';');
        if (at < 0) {
            return Optional.ofNullable(driverName);
        }
        String wanted = kind == MetaKind.FUNCTION ? "0" : "1";
        return driverName.substring(at + 1).equals(wanted) ? Optional.of(driverName.substring(0, at))
                : Optional.empty();
    }

    /** Il tipo ha la dimensione solo dove SQL Server la accetta ({@link SqlServerTables}). */
    @Override
    public String columnDefinition(ColumnDef column) {
        return SqlServerTables.definition(column, this);
    }

    /** SQL Server non ha {@code COMMENT ON}: i commenti si scrivono con {@link SqlServerComments}. */
    @Override
    public String createTableSql(TableInfo table) {
        return createTableSql(table, List.of());
    }

    /** Come {@link #createTableSql(TableInfo)}, con i vincoli letti da {@link SqlServerTables}. */
    String createTableSql(TableInfo table, List<String> constraints) {
        return DdlWriter.createTable(DdlWriter.withoutComments(table), constraints, this)
                + SqlServerComments.afterCreate(this, table);
    }

    /** {@code ALTER TABLE t ADD <definizione>}, senza {@code COLUMN}. */
    @Override
    public String addColumnSql(MetaNode table, ColumnDef column) {
        return "ALTER TABLE " + qualified(table) + " ADD " + columnDefinition(column) + ";";
    }

    /** {@code ALTER TABLE t ALTER COLUMN c <tipo> NULL | NOT NULL}. */
    @Override
    public String alterColumnTypeSql(MetaNode table, ColumnDef column) {
        return "ALTER TABLE " + qualified(table) + " ALTER COLUMN " + quoteIdentifier(column.name()) + " "
                + SqlServerTables.typeOf(column) + (column.nullable() ? " NULL;" : " NOT NULL;");
    }

    /** Come {@link #alterColumnTypeSql}: in SQL Server la nullabilità si cambia ridichiarando il tipo. */
    @Override
    public String setNullableSql(MetaNode table, ColumnDef column) {
        return alterColumnTypeSql(table, column);
    }

    /**
     * In SQL Server il valore predefinito è un vincolo con un nome: per
     * cambiarlo va tolto quello vecchio, che si trova in
     * {@code sys.default_constraints}. La prima istruzione lo cerca e lo toglie
     * con SQL dinamico, in un solo {@code EXEC sp_executesql} (così resta
     * un'istruzione anche se lo script si divide sui punti e virgola); la
     * seconda aggiunge il nuovo con {@code ADD DEFAULT ... FOR}.
     */
    @Override
    public String setDefaultSql(MetaNode table, ColumnDef column) {
        String t = qualified(table);
        String drop = dynamic("DECLARE @df sysname = (SELECT d.name FROM sys.default_constraints d "
                + "JOIN sys.columns c ON c.object_id = d.parent_object_id AND c.column_id = d.parent_column_id "
                + "WHERE d.parent_object_id = OBJECT_ID(" + nLiteral(t) + ") AND c.name = " + nLiteral(column.name())
                + "); " + dropConstraint(t, "@df"));
        String def = column.defaultValue();
        if (def == null || def.isBlank()) {
            return drop;
        }
        return drop + "\nALTER TABLE " + t + " ADD DEFAULT " + def.strip() + " FOR " + quoteIdentifier(column.name())
                + ";";
    }

    /** Un'istruzione di SQL dinamico: {@code EXEC sp_executesql N'...';}. */
    static String dynamic(String sql) {
        return "EXEC sp_executesql " + nLiteral(sql) + ";";
    }

    /** Un letterale Unicode: {@code N'...'} con gli apici raddoppiati. */
    static String nLiteral(String text) {
        return "N" + DdlWriter.literal(text);
    }

    /** {@code EXEC sp_rename 'schema.tabella.colonna', 'nuovo', 'COLUMN'}. */
    @Override
    public String renameColumnSql(MetaNode table, String from, String to) {
        return "EXEC sp_rename " + nLiteral(qualified(table) + "." + quoteIdentifier(from)) + ", "
                + nLiteral(to) + ", 'COLUMN';";
    }

    @Override
    public List<IndexDef> indexes(Connection connection, MetaNode table) throws SQLException {
        return IndexRows.read(connection, table,
                () -> SqlServerIndexes.read(this, connection, table));
    }

    /** {@code DROP INDEX i ON t}. */
    @Override
    public String dropIndexSql(MetaNode table, String index) {
        return "DROP INDEX " + quoteIdentifier(index) + " ON " + qualified(table) + ";";
    }

    /**
     * Senza il nome del vincolo, l'istruzione lo cerca in
     * {@code sys.key_constraints} e lo toglie con SQL dinamico.
     */
    @Override
    public String dropPrimaryKeySql(MetaNode table, String constraintName) {
        if (constraintName != null && !constraintName.isBlank()) {
            return DatabasePlugin.super.dropPrimaryKeySql(table, constraintName);
        }
        String t = qualified(table);
        return dynamic("DECLARE @pk sysname = (SELECT name FROM sys.key_constraints WHERE type = 'PK' "
                + "AND parent_object_id = OBJECT_ID(" + nLiteral(t) + ")); " + dropConstraint(t, "@pk"));
    }

    /**
     * Toglie il vincolo il cui nome sta in una variabile, se c'è. {@code EXEC (…)} concatena solo testi e
     * variabili, non accetta una funzione: il testo si prepara prima.
     */
    private static String dropConstraint(String table, String variable) {
        return "DECLARE @sql nvarchar(max) = " + nLiteral("ALTER TABLE " + table + " DROP CONSTRAINT ")
                + " + QUOTENAME(" + variable + "); IF " + variable + " IS NOT NULL EXEC (@sql)";
    }

    // ---------------------------------------------------------------------
    // Editor degli oggetti e azioni del navigator

    /** I trigger da {@code sys.triggers}, con il testo da {@code OBJECT_DEFINITION}. */
    @Override
    public Optional<String> triggersQuery() {
        return Optional.of("SELECT tr.name, CASE WHEN tr.is_instead_of_trigger = 1 THEN 'INSTEAD OF' ELSE 'AFTER' "
                + "END, '', OBJECT_DEFINITION(tr.object_id) FROM sys.triggers tr "
                + "JOIN sys.tables t ON t.object_id = tr.parent_id JOIN sys.schemas s ON s.schema_id = t.schema_id "
                + "WHERE s.name = ? AND t.name = ? ORDER BY tr.name");
    }

    @Override
    public Optional<String> dependenciesQuery() {
        return Optional.of(DEPENDENCIES_QUERY);
    }

    @Override
    public boolean supportsSynonyms() {
        return true;
    }

    @Override
    public String noCacheClause() {
        return "NO CACHE";
    }

    @Override
    public String dropSql(MetaNode node, boolean cascade) {
        return switch (node.kind()) {
            case DATABASE_TRIGGER -> "DROP TRIGGER " + quoteIdentifier(node.name()) + " ON DATABASE;";
            case LINKED_SERVER -> "EXEC sp_dropserver @server = " + nLiteral(node.name())
                    + ", @droplogins = 'droplogins';";
            default -> DatabasePlugin.super.dropSql(node, cascade);
        };
    }

    @Override
    public boolean readsRoutineDependencies() {
        return true;
    }

    /** L'oggetto nominato: un nome non ancora risolto dal server si cerca nello schema di chi lo scrive. */
    private static final String REFERENCED_ID = "COALESCE(d.referenced_id, OBJECT_ID(QUOTENAME("
            + "COALESCE(d.referenced_schema_name, OBJECT_SCHEMA_NAME(d.referencing_id))) + N'.' "
            + "+ QUOTENAME(d.referenced_entity_name)))";

    private static final String OBJECT_TYPE = "CASE WHEN o.type IN ('P', 'PC', 'X', 'RF') THEN 'PROCEDURE' "
            + "WHEN o.type IN ('FN', 'IF', 'TF', 'FS', 'FT', 'AF') THEN 'FUNCTION' WHEN o.type = 'V' THEN 'VIEW' "
            + "WHEN o.type IN ('TR', 'TA') THEN 'TRIGGER' WHEN o.type = 'SN' THEN 'SYNONYM' "
            + "WHEN o.type = 'SO' THEN 'SEQUENCE' ELSE 'TABLE' END";

    /** Da {@code sys.sql_expression_dependencies}: viste, procedure, funzioni e trigger, nei due versi. */
    private static final String DEPENDENCIES_QUERY = "SELECT DISTINCT OBJECT_SCHEMA_NAME(o.object_id), o.name, "
            + OBJECT_TYPE + ", 'USED_BY' FROM sys.sql_expression_dependencies d "
            + "JOIN sys.objects o ON o.object_id = d.referencing_id "
            + "WHERE d.referencing_class = 1 AND d.referenced_database_name IS NULL "
            + "AND " + REFERENCED_ID + " = OBJECT_ID(QUOTENAME(?) + N'.' + QUOTENAME(?)) "
            + "UNION SELECT OBJECT_SCHEMA_NAME(o.object_id), o.name, " + OBJECT_TYPE + ", 'USES' "
            + "FROM sys.sql_expression_dependencies d JOIN sys.objects o ON o.object_id = " + REFERENCED_ID + " "
            + "WHERE d.referencing_class = 1 AND d.referenced_database_name IS NULL "
            + "AND d.referencing_id = OBJECT_ID(QUOTENAME(?) + N'.' + QUOTENAME(?)) ORDER BY 4, 1, 2";

    /** {@code DROP} di SQL Server non ha {@code CASCADE}. */
    @Override
    public boolean supportsDropCascade() {
        return false;
    }

    /** Si rinomina con {@code sp_rename}; senza {@code N} un nome fuori dalla collation diventa «??». */
    @Override
    public String renameSql(MetaNode node, String newName) {
        return switch (node.kind()) {
            case TABLE, VIEW, PROCEDURE, FUNCTION, SEQUENCE -> "EXEC sp_rename "
                    + nLiteral(node.qualifiedName()) + ", " + nLiteral(newName) + ";";
            case INDEX -> node.table() == null ? DatabasePlugin.super.renameSql(node, newName)
                    : "EXEC sp_rename " + nLiteral((node.schema() == null ? "" : node.schema() + ".")
                            + node.table() + "." + node.name()) + ", " + nLiteral(newName) + ", 'INDEX';";
            default -> DatabasePlugin.super.renameSql(node, newName);
        };
    }

    @Override
    public java.util.Optional<String> sourceTemplate(MetaKind kind, String schema, String name, String table) {
        String n = inSchema(schema, name);
        return java.util.Optional.ofNullable(switch (kind) {
            case PROCEDURE -> "CREATE PROCEDURE " + n + "\n    @id int\nAS\nBEGIN\n    SET NOCOUNT ON;\n"
                    + "    SELECT @id AS id;\nEND\n";
            case FUNCTION -> "CREATE FUNCTION " + n + " (@id int)\nRETURNS int\nAS\nBEGIN\n    RETURN @id;\nEND\n";
            case TRIGGER -> "CREATE TRIGGER " + n + "\nON "
                    + inSchema(schema, table == null ? "my_table" : quoteIdentifier(table))
                    + "\nAFTER INSERT\nAS\nBEGIN\n    SET NOCOUNT ON;\nEND\n";
            default -> null;
        });
    }

    /** {@code CREATE OR ALTER}, da SQL Server 2016 SP1. */
    @Override
    public String replaceSourceSql(MetaNode node, String source) {
        return DatabasePlugin.orReplace(source, "CREATE OR ALTER");
    }

    // ---------------------------------------------------------------------
    // Rete, strumenti e copia (blocco E)

    /**
     * {@code encrypt} e {@code trustServerCertificate} di mssql-jdbc; la CA
     * si dà come truststore (JKS o PKCS12) in {@code trustStore}. Il driver
     * non usa certificati del client.
     */
    @Override
    public java.util.Map<String, String> sslProperties(deer.client.core.SslSettings ssl) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        switch (ssl.mode()) {
            case DEFAULT -> {
                return java.util.Map.of();
            }
            case DISABLE -> out.put("encrypt", "false");
            case REQUIRE -> {
                out.put("encrypt", "true");
                out.put("trustServerCertificate", "true");
            }
            case VERIFY_CA, VERIFY_FULL -> {
                out.put("encrypt", "true");
                out.put("trustServerCertificate", "false");
            }
        }
        if (ssl.mode() == deer.client.core.SslMode.VERIFY_CA || ssl.mode() == deer.client.core.SslMode.VERIFY_FULL) {
            if (!ssl.caCertificate().isEmpty()) {
                out.put("trustStore", ssl.caCertificate());
            }
        }
        return java.util.Map.copyOf(out);
    }

    @Override
    public Optional<deer.client.db.backup.ServerBackup> serverBackup() {
        return Optional.of(new SqlServerBackup(this));
    }

    /**
     * I lock di {@code sys.dm_tran_locks}, prima quelli in coda. Attesa e
     * sessione che blocca vengono dalla richiesta e valgono solo per il lock
     * che aspetta: chi ne tiene uno può aspettare altro, per esempio un
     * {@code WAITFOR}, e non è contesa.
     */
    @Override
    public Optional<deer.client.db.deadlock.DeadlockDialect> deadlocks() {
        return Optional.of(new SqlServerDeadlocks());
    }

    @Override
    public Optional<String> locksQuery() {
        // I nomi da hobt_id stanno solo nel database corrente; altrove resta il numero.
        return Optional.of("SELECT l.request_session_id AS sessione, s.login_name AS utente, "
                + "DB_NAME(l.resource_database_id) AS database_name, l.resource_type AS tipo, "
                + "COALESCE(OBJECT_SCHEMA_NAME(o.id, l.resource_database_id) + '.' "
                + "+ OBJECT_NAME(o.id, l.resource_database_id), "
                + "CAST(l.resource_associated_entity_id AS varchar(20))) AS oggetto, l.request_mode AS modalita, "
                + "l.request_status AS stato, CASE WHEN l.request_status <> 'GRANT' THEN r.wait_time END AS attesa_ms, "
                + "CASE WHEN l.request_status <> 'GRANT' THEN NULLIF(r.blocking_session_id, 0) END AS bloccata_da, "
                + "i.name AS indice "
                + "FROM sys.dm_tran_locks l LEFT JOIN sys.dm_exec_sessions s ON s.session_id = l.request_session_id "
                + "LEFT JOIN sys.dm_exec_requests r ON r.session_id = l.request_session_id "
                + "AND r.request_id = l.request_request_id "
                + "LEFT JOIN sys.partitions p ON l.resource_database_id = DB_ID() "
                + "AND l.resource_type IN ('PAGE', 'KEY', 'RID', 'HOBT') AND p.hobt_id = l.resource_associated_entity_id "
                + "LEFT JOIN sys.indexes i ON i.object_id = p.object_id AND i.index_id = p.index_id "
                + "CROSS APPLY (SELECT CASE WHEN l.resource_type = 'OBJECT' "
                + "THEN CAST(l.resource_associated_entity_id AS int) ELSE p.object_id END AS id) o "
                + "WHERE l.request_session_id <> @@SPID "
                + "ORDER BY CASE WHEN l.request_status = 'GRANT' THEN 1 ELSE 0 END, oggetto, l.request_session_id");
    }

    /** Righe e pagine usate delle partizioni di ogni tabella, da {@code sys.dm_db_partition_stats}. */
    @Override
    public Optional<String> tableStatsQuery() {
        return Optional.of("SELECT s.name AS table_schema, t.name AS table_name, "
                + "SUM(CASE WHEN p.index_id IN (0, 1) THEN p.row_count ELSE 0 END) AS row_estimate, "
                + "SUM(p.used_page_count) * 8192 AS size_bytes FROM sys.tables t JOIN sys.schemas s ON s.schema_id = t.schema_id "
                + "JOIN sys.dm_db_partition_stats p ON p.object_id = t.object_id GROUP BY s.name, t.name");
    }

    /** Pagine dei file del database corrente. */
    @Override
    public Optional<String> databaseSizeQuery() {
        return Optional.of("SELECT SUM(CAST(size AS BIGINT)) * 8192 FROM sys.database_files");
    }

    @Override
    public deer.client.db.monitor.ServerMonitor monitor() {
        return new SqlServerMonitor();
    }

    /**
     * Richieste in corso degli utenti, senza i processi interni del motore, e i contatori cumulativi di
     * transazioni e pagine lette.
     */
    @Override
    public Optional<String> statsQuery() {
        return Optional.of("SELECT (SELECT COUNT(*) FROM sys.dm_exec_requests r JOIN sys.dm_exec_sessions s "
                + "ON s.session_id = r.session_id WHERE s.is_user_process = 1 AND r.session_id <> @@SPID) AS sessioni, "
                + "(SELECT SUM(cntr_value) FROM sys.dm_os_performance_counters WHERE counter_name = "
                + "'Transactions/sec' AND instance_name = '_Total') AS transazioni, "
                + "(SELECT SUM(cntr_value) FROM sys.dm_os_performance_counters WHERE counter_name = "
                + "'Page reads/sec') AS letture");
    }

    /**
     * Il catalogo dice sempre la scala. {@code datetime} ne dichiara tre ma va a passi di 1/300 di secondo: esatti
     * sono solo i centesimi, e 0,999 diventa il secondo dopo. {@code smalldatetime} arrotonda ai minuti.
     */
    @Override
    public int fractionDigits(deer.client.db.ColumnDef column) {
        return switch (column.typeName().toLowerCase(java.util.Locale.ROOT)) {
            case "datetime" -> 2;
            case "smalldatetime" -> -1;
            default -> deer.client.db.ExactValues.fractionDigits(column, 0);
        };
    }

    /** I tipi di SQL Server: {@code BIT}, {@code DATETIME2}, {@code NVARCHAR(MAX)}, {@code VARBINARY(MAX)}. */
    @Override
    public String portableColumnType(int jdbcType, int size, int scale) {
        return switch (jdbcType) {
            case java.sql.Types.BIT, java.sql.Types.BOOLEAN -> "BIT";
            case java.sql.Types.DOUBLE -> "FLOAT";
            case java.sql.Types.TIMESTAMP -> "DATETIME2";
            case java.sql.Types.TIMESTAMP_WITH_TIMEZONE -> "DATETIMEOFFSET";
            case java.sql.Types.TIME_WITH_TIMEZONE -> "TIME";
            case java.sql.Types.VARCHAR, java.sql.Types.NVARCHAR -> size > 0 && size <= 4000
                    ? "NVARCHAR(" + size + ")" : "NVARCHAR(MAX)";
            case java.sql.Types.CHAR, java.sql.Types.NCHAR -> size > 0 && size <= 4000
                    ? "NCHAR(" + size + ")" : "NVARCHAR(MAX)";
            default -> DdlWriter.portableType(jdbcType, size, scale, "NVARCHAR(MAX)", "VARBINARY(MAX)");
        };
    }

    /** {@code UNIQUEIDENTIFIER} per gli UUID del modello logico; gli altri tipi come lo standard. */
    @Override
    public String columnTypeOf(deer.client.db.LogicalType type) {
        return type.kind() == deer.client.db.LogicalType.Kind.UUID ? "UNIQUEIDENTIFIER"
                : DatabasePlugin.super.columnTypeOf(type);
    }

    /** {@code UNIQUEIDENTIFIER} torna UUID nel modello logico. */
    @Override
    public java.util.Optional<deer.client.db.LogicalType> logicalTypeOf(ColumnDef column) {
        if (column.typeName().equalsIgnoreCase("uniqueidentifier")) {
            return java.util.Optional.of(deer.client.db.LogicalType.of(deer.client.db.LogicalType.Kind.UUID));
        }
        return DatabasePlugin.super.logicalTypeOf(column);
    }

    /** Le funzioni tipiche del dialetto, proposte dall'autocompletamento. */
    @Override
    public java.util.Map<String, deer.client.core.Explanation> sqlFunctions() {
        return java.util.Map.ofEntries(
                java.util.Map.entry("ISNULL", SqlFunctionText.VALUE_IF_NULL.text()),
                java.util.Map.entry("GETDATE", SqlFunctionText.CURRENT_DATE_TIME.text()),
                java.util.Map.entry("DATEADD", SqlFunctionText.ADD_TO_DATE.text()),
                java.util.Map.entry("DATEDIFF", SqlFunctionText.DATE_DIFFERENCE.text()),
                java.util.Map.entry("DATEPART", SqlFunctionText.DATE_PART.text()),
                java.util.Map.entry("FORMAT", SqlFunctionText.FORMAT.text()),
                java.util.Map.entry("CONVERT", SqlFunctionText.CONVERT_TYPE.text()),
                java.util.Map.entry("LEN", SqlFunctionText.TEXT_LENGTH.text()),
                java.util.Map.entry("IIF", SqlFunctionText.CONDITION.text()),
                java.util.Map.entry("STRING_AGG", SqlFunctionText.CONCAT_GROUP.text()),
                java.util.Map.entry("CHARINDEX", SqlFunctionText.POSITION_IN_TEXT.text()));
    }

    /** Il driver Microsoft: {@code loginTimeout}, in secondi. */
    @Override
    public java.util.Map<String, String> connectTimeoutProperties(int seconds) {
        return java.util.Map.of("loginTimeout", String.valueOf(seconds));
    }

    /**
     * SQL Server rifiuta un {@code ORDER BY} in una tabella derivata senza
     * {@code TOP} o {@code OFFSET}: se la query lo ha, si aggiunge
     * {@code OFFSET 0 ROWS}, che non toglie righe.
     */
    @Override
    public String derivedTable(String query) {
        String q = DatabasePlugin.stripTerminator(query);
        if (deer.client.db.AnalysisSql.hasTopLevelOrderBy(q) && !deer.client.db.AnalysisSql.hasTopLevelWord(q, "OFFSET")
                && !deer.client.db.AnalysisSql.hasTopLevelWord(q, "TOP")) {
            q = q + "\nOFFSET 0 ROWS";
        }
        return "(\n" + q + "\n) " + deer.client.db.AnalysisSql.ALIAS;
    }

    /** {@code OFFSET 0 ROWS FETCH NEXT n ROWS ONLY}, che vuole un {@code ORDER BY}: se manca, uno neutro. */
    @Override
    public String analysisLimit(String query, int rows) {
        String q = DatabasePlugin.stripTerminator(query);
        return q + (deer.client.db.AnalysisSql.hasTopLevelOrderBy(q) ? "" : "\nORDER BY (SELECT NULL)")
                + "\nOFFSET 0 ROWS FETCH NEXT " + Math.max(1, rows) + " ROWS ONLY";
    }

    /** {@code geometry} e {@code geography}. */
    @Override
    public boolean isSpatialType(String typeName) {
        String t = typeName == null ? "" : typeName.toLowerCase(Locale.ROOT);
        return t.equals("geometry") || t.equals("geography");
    }

    /** Il metodo {@code .STAsText()} dei tipi spaziali. */
    @Override
    public String spatialAsWkt(String quotedColumn) {
        return quotedColumn + ".STAsText()";
    }

    /**
     * Fuori dall'ASCII serve {@code N'…'}: senza, il testo passa dalla codepage
     * del database e i caratteri che non ha diventano «?», senza errori.
     * Il resto si scrive senza: su una colonna {@code varchar} la {@code N}
     * farebbe convertire la colonna, e la ricerca non userebbe più l'indice.
     */
    @Override
    public String stringLiteral(String text) {
        String literal = DatabasePlugin.super.stringLiteral(text);
        return text.chars().allMatch(c -> c < 128) ? literal : "N" + literal;
    }

    /**
     * SQL Server non ha escape: {@code 'AB' + CHAR(13) + 'CD'}. Un'unione di stringhe si ferma a 8.000 byte senza
     * errori, salvo che un pezzo sia {@code max}: per un testo lungo lo è ogni carattere di controllo.
     */
    @Override
    public String controlLiteral(String text) {
        String control = text.length() > 4000 ? "CAST(CHAR(%d) AS varchar(max))" : "CHAR(%d)";
        return ControlCharacters.joined(ControlCharacters.pieces(text, this::stringLiteral, control::formatted),
                " + ");
    }

    /**
     * Una data con l'ora si scrive con la {@code T}, per il motivo detto in {@link #valueLiteral}; solo se
     * la colonna è una data: altrove il testo resta com'è.
     */
    @Override
    public String textLiteral(String text, int jdbcType) {
        java.util.regex.Matcher date = DATE_TIME.matcher(text);
        if (jdbcType != java.sql.Types.TIMESTAMP || !date.matches()) {
            return stringLiteral(text);
        }
        String time = date.group(2) == null ? "00:00" : date.group(2);
        return stringLiteral(date.group(1) + "T" + time + (date.group(3) == null ? ":00" : date.group(3)));
    }

    /**
     * SQL Server non ha i letterali {@code DATE '…'}: date e ore sono stringhe
     * ISO, che converte da sé; i booleani ({@code bit}) sono 1 e 0, i binari {@code 0x…}.
     * Tra data e ora va la {@code T}: con lo spazio, o con la data da sola, {@code datetime} e
     * {@code smalldatetime} leggono giorno e mese nell'ordine della lingua del login.
     */
    @Override
    public String valueLiteral(Object value, int jdbcType) {
        if (value instanceof Boolean b) {
            return b ? "1" : "0";
        }
        if (value instanceof byte[] bytes) {
            return "0x" + DatabasePlugin.hex(bytes);
        }
        String temporal = DatabasePlugin.temporalText(value);
        if (temporal == null) {
            return DatabasePlugin.super.valueLiteral(value, jdbcType);
        }
        boolean midnight = jdbcType == java.sql.Types.TIMESTAMP
                && (value instanceof java.time.LocalDate || value instanceof java.sql.Date);
        return stringLiteral(midnight ? temporal + "T00:00:00" : temporal.replace(' ', 'T'));
    }

    /** Tabelle e viste, con la proprietà estesa {@code MS_Description} ({@link SqlServerComments}). */
    @Override
    public java.util.Optional<String> commentSql(MetaNode node, String comment) {
        return node.kind() == MetaKind.TABLE || node.kind() == MetaKind.VIEW
                ? java.util.Optional.of(SqlServerComments.write(this, node, null, comment)) : java.util.Optional.empty();
    }

    /** Come {@link #commentSql}, per una colonna. */
    @Override
    public java.util.Optional<String> columnCommentSql(MetaNode table, String column, String comment) {
        return table.kind() == MetaKind.TABLE || table.kind() == MetaKind.VIEW
                ? java.util.Optional.of(SqlServerComments.write(this, table, column, comment))
                : java.util.Optional.empty();
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione scritta da altri

    @Override
    public List<String> urlPrefixes() {
        return List.of("jdbc:sqlserver:");
    }

    /**
     * Gli schemi degli URL ({@code sqlserver://}, {@code mssql://}), gli id di
     * DBeaver ({@code mssql_jdbc_ms_new}, {@code mssql_jdbc_ms},
     * {@code jtds_sqlserver}) e di DataGrip ({@code sqlserver.ms},
     * {@code sqlserver.jtds}). Le connessioni jTDS si aprono con il driver
     * Microsoft.
     */
    @Override
    public List<String> knownNames() {
        return List.of("sqlserver", "mssql", "mssql_jdbc_ms_new", "mssql_jdbc_ms", "jtds_sqlserver", "sqlserver.ms",
                "sqlserver.jtds", "azure_sql", "azuresql");
    }

    @Override
    public List<String> dockerImages() {
        return List.of("mcr.microsoft.com/mssql/server", "mssql/server", "mcr.microsoft.com/mssql/rhel/server",
                "mssql/rhel/server", "mcr.microsoft.com/azure-sql-edge", "azure-sql-edge",
                "microsoft/mssql-server-linux");
    }

    // ---------------------------------------------------------------------
    // Password scaduta

    /** Msg 18487: la password dell'accesso SQL Server è scaduta. */
    static final int PASSWORD_EXPIRED = 18487;
    /** Msg 18488: la password va cambiata al primo accesso (MUST_CHANGE). */
    static final int PASSWORD_MUST_CHANGE = 18488;

    /**
     * Riconosce 18487 e 18488. Il cambio non si offre: il driver JDBC di
     * Microsoft non ha un modo di cambiare la password durante l'accesso (lo
     * hanno solo ODBC e OLE DB), e senza accesso non si esegue
     * {@code ALTER LOGIN}. Si cambia con un altro accesso che ne abbia i
     * permessi.
     */
    @Override
    public boolean passwordExpired(String sqlState, int vendorCode, String message) {
        return vendorCode == PASSWORD_EXPIRED || vendorCode == PASSWORD_MUST_CHANGE;
    }

    /** Griglia: il tipo {@code uniqueidentifier} è un UUID, con «Genera» nell'editor. */
    @Override
    public deer.client.db.ValueKind valueKind(int jdbcType, String typeName) {
        if (typeName != null && typeName.equalsIgnoreCase("uniqueidentifier")) {
            return deer.client.db.ValueKind.UUID;
        }
        return DatabasePlugin.super.valueKind(jdbcType, typeName);
    }

    /**
     * mssql-jdbc 13.6.3 ha per predefiniti {@code responseBuffering=adaptive}
     * e {@code selectMethod=direct} ({@code SQLServerDriver}): il driver legge
     * la risposta del server man mano che servono le righe, senza cursore lato
     * server, in qualunque stato dell'auto-commit. Il fetch size conta solo con
     * {@code selectMethod=cursor}, che costerebbe un viaggio per blocco anche
     * alla prima pagina. Nessuna proprietà da aggiungere: quella predefinita è
     * già {@code adaptive}, e un profilo che dice {@code full} lo fa apposta.
     * Come per MariaDB, chiudere un risultato a metà legge le righe rimaste.
     */
    static final deer.client.db.FetchStrategy FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.ALWAYS;
        }

        @Override
        public String toString() {
            return "FetchStrategy SQL Server";
        }
    };

    /** SQL Server rifiuta {@code DEFAULT} per una colonna {@code IDENTITY}. */
    @Override
    public boolean acceptsDefaultInValues() {
        return false;
    }

    /**
     * Le righe per viaggio della strategia predefinita: in
     * {@code selectMethod=direct} il driver non le usa, ma non costano niente.
     */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return FETCH;
    }

    /** In SQL Server anche {@code [} è un carattere jolly. */
    @Override
    public ContainsPattern containsPattern(String text) {
        return DatabasePlugin.containsPattern(text, "%_[");
    }

    /**
     * Le colonne non testuali si cercano come testo, le date nella forma ISO.
     * {@code UPPER} non accetta {@code text}, {@code ntext} e {@code xml}.
     */
    @Override
    public Optional<String> searchableText(ColumnDef column) {
        if (DatabasePlugin.binaryType(column.jdbcType()) || isSpatialType(column.typeName())) {
            return Optional.empty();
        }
        String name = quoteIdentifier(column.name());
        String type = column.typeName() == null ? "" : column.typeName().toLowerCase(java.util.Locale.ROOT);
        if (type.startsWith("date") || type.startsWith("time") || type.startsWith("smalldatetime")) {
            return Optional.of("CONVERT(NVARCHAR(MAX), " + name + ", 121)");
        }
        boolean refused = type.equals("text") || type.equals("ntext") || type.equals("xml");
        return Optional.of(DatabasePlugin.textType(column.jdbcType()) && !refused ? name
                : "CAST(" + name + " AS NVARCHAR(MAX))");
    }

    /** Le {@code IDENTITY}, e {@code ROWVERSION}, che il driver chiama {@code timestamp}: basta la tabella letta. */
    @Override
    public deer.client.db.AssignedColumns assignedColumns(Connection connection, TableInfo table) {
        java.util.Set<String> versions = new java.util.HashSet<>();
        java.util.Set<String> identity = new java.util.HashSet<>();
        for (ColumnDef c : table.columns()) {
            if (c.typeName().equalsIgnoreCase("timestamp") || c.typeName().equalsIgnoreCase("rowversion")) {
                versions.add(c.name());
            } else if (c.autoIncrement()) {
                identity.add(c.name());
            }
        }
        return new deer.client.db.AssignedColumns(versions, identity, deer.client.db.IdentityInsert.SWITCHED);
    }

    @Override
    public String catalogStamp(java.sql.Connection connection, String catalog, String schema)
            throws java.sql.SQLException {
        try (var statement = connection.prepareStatement("""
                select concat(count(*), ':', convert(varchar(30), max(o.modify_date), 126))
                from sys.objects o where o.schema_id = schema_id(?)""")) {
            statement.setString(1, schema);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? String.valueOf(rows.getString(1)) : "";
            }
        }
    }

    @Override
    public boolean checksSyntax() {
        return true;
    }

    @Override
    public Optional<String> syntaxCheckBlocker(String script) {
        return SqlServerSyntaxCheck.blocker(script);
    }

    @Override
    public List<SyntaxProblem> checkSyntax(Connection connection, String script) throws SQLException {
        return SqlServerSyntaxCheck.run(connection, script);
    }

    @Override
    public java.util.Set<String> sourcesWithout(Connection connection, String word) throws SQLException {
        java.util.Set<String> out = new java.util.HashSet<>();
        try (var statement = connection.prepareStatement("""
                SELECT s.name, o.name, o.type
                FROM sys.sql_modules m
                JOIN sys.objects o ON o.object_id = m.object_id
                JOIN sys.schemas s ON s.schema_id = o.schema_id
                WHERE m.definition IS NOT NULL AND LOWER(m.definition) NOT LIKE LOWER(?)
                """)) {
            statement.setString(1, "%" + word + "%");
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    MetaKind kind = switch (rows.getString(3).strip()) {
                        case "V" -> MetaKind.VIEW;
                        case "P" -> MetaKind.PROCEDURE;
                        case "FN", "IF", "TF" -> MetaKind.FUNCTION;
                        case "TR" -> MetaKind.TRIGGER;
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
    public java.util.Optional<deer.client.db.RunStatistics> runStatistics() {
        return java.util.Optional.of(new SqlServerRunStatistics());
    }
    @Override
    public java.util.Optional<String> createIfMissing(MetaNode node, String ddl) {
        String name = "N'" + qualified(node).replace("'", "''") + "'";
        String missing = switch (node.kind()) {
            case TABLE, VIEW, SEQUENCE, PROCEDURE, FUNCTION, TRIGGER, SYNONYM -> "OBJECT_ID(" + name + ") IS NULL";
            case TYPE -> "TYPE_ID(" + name + ") IS NULL";
            default -> null;
        };
        if (missing == null) {
            return java.util.Optional.empty();
        }
        StringBuilder out = new StringBuilder("IF " + missing + "\nBEGIN\n");
        for (String statement : deer.client.db.IfMissing.statements(flavor(), ddl)) {
            out.append("  EXEC sys.sp_executesql N'").append(statement.replace("'", "''")).append("';\n");
        }
        return java.util.Optional.of(out.append("END;\n").toString());
    }

    @Override
    public java.util.List<deer.client.db.AdminScript> adminScripts() {
        return java.util.List.of(
                new deer.client.db.AdminScript("sessions", 1, "VIEW SERVER STATE",
                        "SELECT session_id, login_name, status, host_name, program_name, cpu_time, logical_reads FROM sys.dm_exec_sessions WHERE is_user_process = 1 ORDER BY cpu_time DESC"),
                new deer.client.db.AdminScript("blocking", 1, "VIEW SERVER STATE",
                        "SELECT session_id, blocking_session_id, wait_type, wait_time, command FROM sys.dm_exec_requests WHERE blocking_session_id <> 0"),
                new deer.client.db.AdminScript("sizes", 1, "VIEW ANY DEFINITION",
                        "SELECT DB_NAME(database_id) AS database_name, SUM(CAST(size AS bigint)) * 8 / 1024 AS size_mb FROM sys.master_files GROUP BY database_id ORDER BY size_mb DESC"),
                new deer.client.db.AdminScript("backups", 1, "SELECT on msdb",
                        "SELECT d.name, MAX(b.backup_finish_date) AS last_backup FROM sys.databases d LEFT JOIN msdb.dbo.backupset b ON b.database_name = d.name GROUP BY d.name ORDER BY last_backup"));
    }

    @Override
    public String replaceViewPrefix() {
        return "CREATE OR ALTER VIEW ";
    }

    @Override
    public java.util.Optional<String> sharedServersSql() {
        return java.util.Optional.of("WITH g AS (SELECT server_group_id, CAST(N'' AS nvarchar(4000)) AS path "
                + "FROM msdb.dbo.sysmanagement_shared_server_groups WHERE parent_id IS NULL UNION ALL "
                + "SELECT c.server_group_id, CAST(CASE WHEN g.path = N'' THEN c.name ELSE g.path + N'/' + c.name END "
                + "AS nvarchar(4000)) FROM msdb.dbo.sysmanagement_shared_server_groups c "
                + "JOIN g ON c.parent_id = g.server_group_id) "
                + "SELECT g.path, s.name, s.server_name FROM msdb.dbo.sysmanagement_shared_registered_servers s "
                + "JOIN g ON g.server_group_id = s.server_group_id");
    }


    @Override
    public java.util.List<String> versionTypes(int majorVersion) {
        java.util.List<String> types = new java.util.ArrayList<>();
        if (majorVersion >= 17) {
            types.add("json");
            types.add("vector(3)");
        }
        return types;
    }
    @Override
    public List<MetaNode> annotate(Connection connection, MetaNode parent, List<MetaNode> nodes) {
        return parent.folderOf() == MetaKind.TABLE && parent.schema() != null
                ? SqlServerLedger.annotate(connection, parent.schema(), nodes) : nodes;
    }

    @Override
    public List<String> routineGrants(Connection connection, MetaNode routine) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT p.state_desc, p.permission_name, u.name "
                + "FROM sys.database_permissions p JOIN sys.database_principals u "
                + "ON u.principal_id = p.grantee_principal_id WHERE p.class = 1 AND p.major_id = OBJECT_ID(?) "
                + "ORDER BY 3, 2")) {
            ps.setString(1, qualified(routine));
            List<String> out = new java.util.ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String state = rs.getString(1);
                    boolean option = "GRANT_WITH_GRANT_OPTION".equals(state);
                    out.add((option ? "GRANT" : state) + " " + rs.getString(2) + " ON " + qualified(routine) + " TO "
                            + quoteIdentifier(rs.getString(3)) + (option ? " WITH GRANT OPTION" : "") + ";");
                }
            }
            return out;
        }
    }

    @Override
    public java.util.List<deer.client.db.VersionTarget> targetVersions() {
        return java.util.List.of(
                new deer.client.db.VersionTarget("2012", 11, 0),
                new deer.client.db.VersionTarget("2014", 12, 0),
                new deer.client.db.VersionTarget("2016", 13, 0),
                new deer.client.db.VersionTarget("2017", 14, 0),
                new deer.client.db.VersionTarget("2019", 15, 0),
                new deer.client.db.VersionTarget("2022", 16, 0),
                new deer.client.db.VersionTarget("2025", 17, 0));
    }

    @Override
    public java.util.List<deer.client.db.VersionFeature> versionFeatures() {
        return java.util.List.of(
                new deer.client.db.VersionFeature("MEMORY_OPTIMIZED",
                        "\\bMEMORY_OPTIMIZED\\s*=\\s*ON\\b", new deer.client.db.VersionTarget("2014", 12, 0)),
                new deer.client.db.VersionFeature("SYSTEM_VERSIONING",
                        "\\bSYSTEM_VERSIONING\\b|\\bPERIOD\\s+FOR\\s+SYSTEM_TIME\\b", new deer.client.db.VersionTarget("2016", 13, 0)),
                new deer.client.db.VersionFeature("SECURITY POLICY",
                        "\\bSECURITY\\s+POLICY\\b", new deer.client.db.VersionTarget("2016", 13, 0)),
                new deer.client.db.VersionFeature("MASKED WITH",
                        "\\bMASKED\\s+WITH\\b", new deer.client.db.VersionTarget("2016", 13, 0)),
                new deer.client.db.VersionFeature("CREATE OR ALTER",
                        "\\bCREATE\\s+OR\\s+ALTER\\b", new deer.client.db.VersionTarget("2016", 13, 0)),
                new deer.client.db.VersionFeature("STRING_AGG",
                        "\\bSTRING_AGG\\s*\\(", new deer.client.db.VersionTarget("2017", 14, 0)),
                new deer.client.db.VersionFeature("AS NODE / AS EDGE",
                        "\\bAS\\s+(?:NODE|EDGE)\\b", new deer.client.db.VersionTarget("2017", 14, 0)),
                new deer.client.db.VersionFeature("LEDGER",
                        "\\bLEDGER\\s*=\\s*ON\\b", new deer.client.db.VersionTarget("2022", 16, 0)),
                new deer.client.db.VersionFeature("XML_COMPRESSION",
                        "\\bXML_COMPRESSION\\b", new deer.client.db.VersionTarget("2022", 16, 0)),
                new deer.client.db.VersionFeature("json",
                        "[(,]\\s*\\w+\\s+json\\b", new deer.client.db.VersionTarget("2025", 17, 0)));
    }

    @Override
    public java.util.List<String> spaceClauses() {
        return java.util.List.of(
                "\\bALTER\\s+(?:TABLE|INDEX)\\b[^;\\n]*?\\bREBUILD\\s+(?:PARTITION\\s*=\\s*\\w+\\s+)?WITH\\s*\\([^()]*\\)\\s*;?",
                "\\bWITH\\s*\\(\\s*(?:(?:FILLFACTOR|PAD_INDEX|DATA_COMPRESSION|XML_COMPRESSION)\\s*=\\s*\\w+\\s*,?\\s*)+\\)");
    }

    @Override
    public java.util.Optional<deer.client.db.DatabaseCopy> databaseCopy() {
        return java.util.Optional.of(new SqlServerDatabaseCopy());
    }
}
