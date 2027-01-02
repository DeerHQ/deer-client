package deer.client.driver.mysql;

import deer.client.db.ControlCharacters;
import deer.client.db.DbText;
import deer.client.db.SqlFunctionText;
import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.DbProblem;
import deer.client.db.DdlWriter;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.IndexRows;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.TableInfo;
import deer.client.sql.SqlFlavor;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ciò che MySQL e MariaDB hanno in comune: identificatori tra apici inversi,
 * database come cataloghi (niente schemi), DDL da {@code SHOW CREATE},
 * {@code LIMIT}, sessioni da {@code PROCESSLIST} e {@code KILL}. I due plugin
 * restano separati perché hanno driver e licenze diversi, da accettare uno per
 * uno, e perché il piano misurato si chiede in modi diversi.
 */
abstract sealed class MySqlFamilyPlugin implements DatabasePlugin permits MySqlPlugin, MariaDbPlugin {
    @Override
    public java.util.Optional<deer.client.db.Routines> routines() {
        return java.util.Optional.of(new MySqlRoutines(this));
    }

    /** Un'istruzione, in maiuscolo, che crea o toglie una tabella temporanea: non chiude la transazione. */
    private static final Pattern TEMPORARY_TABLE = Pattern.compile("^(CREATE( OR REPLACE)?|DROP) TEMPORARY ");

    /** Un tratto di sole barre rovesciate, o uno senza. */
    private static final Pattern BACKSLASHES_OR_TEXT = Pattern.compile("\\\\+|[^\\\\]+");

    private static final String DATE_FIELDS = "\\d{4}-(?:0\\d|1[0-2])-(?:[0-2]\\d|3[01])";
    private static final Pattern SERVER_DATE = Pattern.compile(DATE_FIELDS);
    private static final Pattern SERVER_TIMESTAMP = Pattern.compile(
            DATE_FIELDS + "[ T](?:[01]\\d|2[0-3]):[0-5]\\d:[0-5]\\d(?:\\.\\d{1,6})?");

    private static final Set<String> SYSTEM_DATABASES = Set.of("information_schema", "mysql", "performance_schema",
            "sys");
    private static final String YEAR_AS_DATE = "yearIsDateType";

    /** Lo schema dell'URL JDBC: {@code mysql} o {@code mariadb}. */
    abstract String urlScheme();

    @Override
    public int defaultPort() {
        return 3306;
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
    public java.util.Optional<String> currentSchema(Connection connection) throws java.sql.SQLException {
        // Chiesto al server: un «USE» scritto a mano vale anche se il driver non lo ha visto.
        try (Statement st = connection.createStatement();
                java.sql.ResultSet rs = st.executeQuery("SELECT DATABASE()")) {
            return java.util.Optional.ofNullable(rs.next() ? rs.getString(1) : null);
        }
    }

    /** Una tabella temporanea nasconde quella vera solo in questa sessione: il salvataggio andrebbe in quella. */
    @Override
    public java.util.Optional<deer.client.db.TableOrigin> locateTable(Connection connection,
            deer.client.sql.SingleTableSelect source, java.util.function.Consumer<java.sql.Statement> running)
            throws java.sql.SQLException {
        java.util.Optional<deer.client.db.TableOrigin> found =
                DatabasePlugin.super.locateTable(connection, source, running);
        if (found.isEmpty()) {
            return found;
        }
        try (Statement st = connection.createStatement()) {
            running.accept(st);
            try (java.sql.ResultSet rs = st.executeQuery("SHOW CREATE TABLE "
                    + quoteIdentifier(found.get().catalog()) + "." + quoteIdentifier(source.table()))) {
                return rs.next() && rs.getString(2).startsWith("CREATE TEMPORARY")
                        ? java.util.Optional.empty() : found;
            }
        }
    }

    @Override
    public SqlFlavor flavor() {
        return SqlFlavor.MYSQL;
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
        return "jdbc:" + urlScheme() + "://" + host + ":" + port + "/"
                + URLEncoder.encode(profile.database(), StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * Un {@code YEAR} resta un numero: per difetto i due driver ne fanno il primo gennaio di quell'anno, una data
     * che il server non riaccetta nella stessa colonna. Chi imposta la proprietà nel profilo, o la scrive
     * nell'URL, decide per sé.
     */
    @Override
    public java.util.Properties connectionProperties(ConnectionProfile profile, char[] password) {
        java.util.Properties props = DatabasePlugin.super.connectionProperties(profile, password);
        boolean chosen = props.stringPropertyNames().stream().anyMatch(YEAR_AS_DATE::equalsIgnoreCase)
                || profile.customUrl().toLowerCase(Locale.ROOT).contains(YEAR_AS_DATE.toLowerCase(Locale.ROOT));
        if (!chosen) {
            props.setProperty(YEAR_AS_DATE, "false");
        }
        return props;
    }

    /** I database sono i cataloghi JDBC: il navigator parte da lì. */
    @Override
    public boolean usesCatalogs() {
        return true;
    }

    @Override
    public boolean usesSchemas() {
        return false;
    }

    /** {@code information_schema}, {@code mysql}, {@code performance_schema} e {@code sys}. */
    @Override
    public boolean isSystemSchema(String schema) {
        return SYSTEM_DATABASES.contains(schema.toLowerCase(Locale.ROOT));
    }

    @Override
    public String quoteIdentifier(String identifier) {
        return "`" + identifier.replace("`", "``") + "`";
    }

    /** {@code `database`.`tabella`}, con il catalogo del nodo (o lo schema, se è quello a esserci). */
    @Override
    public String qualified(MetaNode node) {
        String database = database(node);
        String name = quoteIdentifier(node.name());
        return database == null || database.isEmpty() ? name : quoteIdentifier(database) + "." + name;
    }

    /** Avvisi e note dell'ultima istruzione, con {@code SHOW WARNINGS}. */
    @Override
    public List<deer.client.db.ServerMessage> serverOutput(Connection connection, Statement statement)
            throws SQLException {
        return MySqlExecution.showWarnings(connection);
    }

    /** {@code rows} per {@code filtered} della prima riga di {@code EXPLAIN}. */
    @Override
    public java.util.OptionalLong estimateAffectedRows(Connection connection, String sql) throws SQLException {
        return MySqlExecution.affectedRows(connection, sql);
    }

    /** {@code information_schema.TABLES.TABLE_ROWS}: esatto per MyISAM, stimato per InnoDB. */
    @Override
    public java.util.OptionalLong estimateTableRows(Connection connection, MetaNode table) throws SQLException {
        return MySqlExecution.tableRows(connection, table);
    }

    /** Account e ruoli, privilegi, manutenzione delle tabelle, partizioni e statistiche. */
    @Override
    public deer.client.db.admin.AdminDialect admin() {
        return new MySqlAdmin(this, this instanceof MariaDbPlugin);
    }

    /** Le chiavi primarie di un database, con le colonne di {@code getPrimaryKeys}. */
    static final String PRIMARY_KEYS_SQL = "SELECT TABLE_NAME AS TABLE_NAME, COLUMN_NAME AS COLUMN_NAME,"
            + " SEQ_IN_INDEX AS KEY_SEQ, INDEX_NAME AS PK_NAME FROM information_schema.STATISTICS"
            + " WHERE TABLE_SCHEMA = ? AND INDEX_NAME = 'PRIMARY' ORDER BY TABLE_NAME, SEQ_IN_INDEX";

    /**
     * Le chiavi esterne di un database, con le colonne di
     * {@code getImportedKeys} e nello stesso ordine: tabella riferita, poi
     * posizione della colonna. Lo schema puntato è l'altro database, solo se
     * la chiave esce da questo. I numeri delle regole sono quelli che dà il
     * driver, che cambia da MySQL a MariaDB: {@link #foreignKeyRule}.
     */
    final String foreignKeysSql() {
        return "SELECT K.TABLE_NAME AS FKTABLE_NAME, K.CONSTRAINT_NAME AS FK_NAME, K.ORDINAL_POSITION AS KEY_SEQ,"
                + " NULLIF(K.REFERENCED_TABLE_SCHEMA, K.TABLE_SCHEMA) AS PKTABLE_SCHEM,"
                + " K.REFERENCED_TABLE_NAME AS PKTABLE_NAME, K.COLUMN_NAME AS FKCOLUMN_NAME,"
                + " K.REFERENCED_COLUMN_NAME AS PKCOLUMN_NAME, " + foreignKeyRule("R.UPDATE_RULE")
                + " AS UPDATE_RULE, " + foreignKeyRule("R.DELETE_RULE") + " AS DELETE_RULE"
                + " FROM information_schema.KEY_COLUMN_USAGE K"
                + " JOIN information_schema.REFERENTIAL_CONSTRAINTS R ON R.CONSTRAINT_SCHEMA = K.CONSTRAINT_SCHEMA"
                + " AND R.CONSTRAINT_NAME = K.CONSTRAINT_NAME AND R.TABLE_NAME = K.TABLE_NAME"
                + " WHERE K.TABLE_SCHEMA = ? AND K.REFERENCED_TABLE_NAME IS NOT NULL"
                + " ORDER BY K.TABLE_NAME, K.REFERENCED_TABLE_SCHEMA, K.REFERENCED_TABLE_NAME, K.ORDINAL_POSITION";
    }

    /**
     * L'espressione SQL che dà il numero JDBC della regola di una chiave
     * esterna, come lo dà il driver per una tabella.
     *
     * @param column la colonna di {@code REFERENTIAL_CONSTRAINTS} con il nome della regola
     */
    abstract String foreignKeyRule(String column);

    /** Un {@code CASE} dal nome della regola al numero JDBC; {@code noAction} è il numero di «NO ACTION». */
    static String ruleCase(String column, int noAction) {
        return "CASE " + column + " WHEN 'CASCADE' THEN " + java.sql.DatabaseMetaData.importedKeyCascade
                + " WHEN 'SET NULL' THEN " + java.sql.DatabaseMetaData.importedKeySetNull
                + " WHEN 'SET DEFAULT' THEN " + java.sql.DatabaseMetaData.importedKeySetDefault
                + " WHEN 'RESTRICT' THEN " + java.sql.DatabaseMetaData.importedKeyRestrict
                + " WHEN 'NO ACTION' THEN " + noAction
                + " ELSE " + java.sql.DatabaseMetaData.importedKeyRestrict + " END";
    }

    /**
     * Le colonne con una chiamata JDBC per database, chiavi primarie ed
     * esterne con due query su {@code information_schema}: i driver vogliono
     * una tabella alla volta. Se le query falliscono, o il database non è
     * nominato, le chiavi si leggono per tabella.
     */
    @Override
    public List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            java.util.function.Consumer<List<MetaNode>> onNames) throws SQLException {
        return MySqlColumns.described(connection, deer.client.db.JdbcMetadata.schemaModelWithViews(connection, catalog, schema,
                (c, cat, sch) -> {
                    String database = cat != null && !cat.isEmpty() ? cat : sch;
                    if (database == null || database.isEmpty()) {
                        return null;
                    }
                    return deer.client.db.JdbcMetadata.keysFromQueries(c, PRIMARY_KEYS_SQL, foreignKeysSql(),
                            database);
                }, onNames));
    }

    @Override
    public TableInfo tableInfo(Connection connection, MetaNode table) throws SQLException {
        return MySqlColumns.described(connection, List.of(DatabasePlugin.super.tableInfo(connection, table))).getFirst();
    }

    @Override
    public List<IndexDef> indexes(Connection connection, MetaNode table) throws SQLException {
        return IndexRows.read(connection, table, () -> MySqlIndexes.read(this, connection, table));
    }

    /** Con il tipo intero e {@code ON UPDATE}: vedi {@link MySqlColumns#withFullTypes}. */
    @Override
    public List<TableInfo> comparableTables(Connection connection, List<TableInfo> tables) throws SQLException {
        return MySqlColumns.withFullTypes(connection, tables);
    }

    /** Con ciò che {@code MODIFY COLUMN} toglierebbe: vedi {@link MySqlColumns#editable}. */
    @Override
    public List<TableInfo> editableTables(Connection connection, List<TableInfo> tables) throws SQLException {
        return MySqlColumns.editable(connection, tables);
    }

    static String database(MetaNode node) {
        return node.catalog() != null && !node.catalog().isEmpty() ? node.catalog() : node.schema();
    }

    /** Anche gli eventi, che per questo plugin sono gli oggetti «altro». */
    @Override
    public java.util.Set<MetaKind> sourceKinds() {
        var kinds = new java.util.HashSet<>(DatabasePlugin.super.sourceKinds());
        kinds.add(MetaKind.OTHER);
        return kinds;
    }

    @Override
    public java.util.Map<String, deer.client.db.ObjectState> objectStates(Connection connection, String container)
            throws SQLException {
        return deer.client.db.ObjectState.read(connection, "SELECT ROUTINE_NAME, 0, LAST_ALTERED "
                + "FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA = ?", container);
    }

    @Override
    public List<ObjectFolder> extraFolders() {
        return List.of(
                new ObjectFolder(MetaKind.TRIGGER, DbText.TRIGGERS.text(),
                        "SELECT TRIGGER_NAME, EVENT_OBJECT_TABLE FROM information_schema.TRIGGERS "
                                + "WHERE TRIGGER_SCHEMA = ? ORDER BY 1"),
                new ObjectFolder(MetaKind.OTHER, DbText.EVENTS.text(),
                        "SELECT EVENT_NAME, STATUS FROM information_schema.EVENTS WHERE EVENT_SCHEMA = ? ORDER BY 1"));
    }

    /**
     * Il DDL da {@code SHOW CREATE TABLE | VIEW | PROCEDURE | FUNCTION |
     * TRIGGER | EVENT}; gli oggetti {@link MetaKind#OTHER} di questo plugin
     * sono gli eventi. Un indice ha il DDL generico.
     */
    @Override
    public String ddl(Connection connection, MetaNode node) throws SQLException {
        String what = switch (node.kind()) {
            case TABLE, SYSTEM_TABLE -> "TABLE";
            case VIEW -> "VIEW";
            case PROCEDURE -> "PROCEDURE";
            case FUNCTION -> "FUNCTION";
            case TRIGGER -> "TRIGGER";
            case SEQUENCE -> "SEQUENCE";
            case OTHER -> "EVENT";
            default -> null;
        };
        if (what == null) {
            return DatabasePlugin.super.ddl(connection, node);
        }
        return definition(connection, node, what).text();
    }

    /**
     * Il testo e, per routine e trigger, il {@code sql_mode} con cui sono nati: ricreati con un altro potrebbero non
     * tornare o cambiare significato (virgolette doppie, barra rovesciata). Il testo di un trigger dice anche prima
     * di quale altro viene.
     */
    @Override
    public SourceDefinition definitionOf(Connection connection, MetaNode node) throws SQLException {
        if (node.kind() == MetaKind.VIEW) {
            return viewDefinition(connection, node);
        }
        if (!replacesSourceByDrop(node.kind())) {
            return DatabasePlugin.super.definitionOf(connection, node);
        }
        SourceDefinition read = definition(connection, node, DatabasePlugin.objectKeyword(node.kind()));
        return node.kind() == MetaKind.TRIGGER && !read.text().equals(DdlWriter.unavailable(node))
                ? inOrder(connection, node, read) : read;
    }

    /**
     * Per una vista del database attivo {@code SHOW CREATE VIEW} toglie il database anche dalle tabelle del corpo, e
     * chi salva può averne attivo un altro: si legge da {@code information_schema}, che c'è sempre.
     */
    private SourceDefinition viewDefinition(Connection connection, MetaNode node) throws SQLException {
        String active = connection.getCatalog();
        if (active == null || active.isEmpty()) {
            return definition(connection, node, "VIEW");
        }
        connection.setCatalog("information_schema");
        try {
            return definition(connection, node, "VIEW");
        } finally {
            connection.setCatalog(active);
        }
    }

    /**
     * Con {@code PRECEDES} se il trigger ne ha un altro dopo, per la stessa tabella, momento ed evento: il server non
     * lo scrive in {@code SHOW CREATE}, e un trigger ricreato senza va in coda. All'ultimo non serve.
     */
    private static SourceDefinition inOrder(Connection connection, MetaNode node, SourceDefinition read)
            throws SQLException {
        // I nomi delle tabelle possono differire solo per le maiuscole: si confrontano i byte.
        try (var ps = connection.prepareStatement("SELECT n.TRIGGER_NAME FROM information_schema.TRIGGERS t "
                + "JOIN information_schema.TRIGGERS n ON CAST(n.EVENT_OBJECT_TABLE AS BINARY) = "
                + "CAST(t.EVENT_OBJECT_TABLE AS BINARY) AND n.ACTION_TIMING = t.ACTION_TIMING "
                + "AND n.EVENT_MANIPULATION = t.EVENT_MANIPULATION AND n.ACTION_ORDER > t.ACTION_ORDER "
                + "WHERE t.TRIGGER_SCHEMA = ? AND n.TRIGGER_SCHEMA = ? AND t.TRIGGER_NAME = ? "
                + "ORDER BY n.ACTION_ORDER LIMIT 1")) {
            ps.setString(1, database(node));
            ps.setString(2, database(node));
            ps.setString(3, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read.withText(MySqlSource.precedes(read.text(), rs.getString(1))) : read;
            }
        }
    }

    private SourceDefinition definition(Connection connection, MetaNode node, String what) throws SQLException {
        String sql = showCreate(what, node);
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            if (!rs.next()) {
                return SourceDefinition.of(DdlWriter.unavailable(node));
            }
            ResultSetMetaData md = rs.getMetaData();
            String text = rs.getString(definitionColumn(md, what));
            if (text == null || text.isBlank()) {
                return SourceDefinition.of(DdlWriter.unavailable(node));
            }
            String mode = null;
            for (int i = 1; i <= md.getColumnCount(); i++) {
                if ("sql_mode".equalsIgnoreCase(md.getColumnLabel(i))) {
                    mode = rs.getString(i);
                }
            }
            return withMode(text.strip() + ";\n", mode);
        }
    }

    /** La definizione con le istruzioni che mettono il suo {@code sql_mode} e poi quello della sessione. */
    static SourceDefinition withMode(String text, String mode) {
        return mode == null ? SourceDefinition.of(text) : new SourceDefinition(text,
                List.of("SET @deer_client_sql_mode = @@SESSION.sql_mode", "SET SESSION sql_mode = " + literal(mode)),
                List.of("SET SESSION sql_mode = @deer_client_sql_mode"));
    }

    /** {@code SHOW CREATE <tipo> `database`.`nome`}. */
    String showCreate(String what, MetaNode node) {
        return "SHOW CREATE " + what + " " + qualified(node);
    }

    /** La colonna con il testo: «Create Table», «Create View»... o «SQL Original Statement» per i trigger. */
    static int definitionColumn(ResultSetMetaData md, String what) throws SQLException {
        String wanted = switch (what) {
            case "TRIGGER" -> "SQL Original Statement";
            case "SEQUENCE" -> "Create Table";
            default -> "Create " + what.charAt(0) + what.substring(1).toLowerCase(Locale.ROOT);
        };
        for (int i = 1; i <= md.getColumnCount(); i++) {
            if (wanted.equalsIgnoreCase(md.getColumnLabel(i))) {
                return i;
            }
        }
        return Math.min(2, md.getColumnCount());
    }

    /**
     * Le sessioni da {@code information_schema.PROCESSLIST}: l'inizio è
     * ricavato dai secondi trascorsi nello stato, l'attesa è lo stato del thread.
     */
    @Override
    public Optional<String> sessionsQuery() {
        return Optional.of("SELECT CAST(ID AS CHAR) AS id, USER AS user_name, DB AS database_name, "
                + "COMMAND AS state, INFO AS query, NOW() - INTERVAL TIME SECOND AS started_at, "
                + "COALESCE(STATE, '') AS waiting FROM information_schema.PROCESSLIST ORDER BY ID");
    }

    /** {@code KILL QUERY n}: interrompe l'istruzione e lascia aperta la connessione. */
    @Override
    public Optional<String> sessionIdQuery() {
        return Optional.of("SELECT CAST(CONNECTION_ID() AS CHAR)");
    }

    @Override
    public Optional<String> waitsQuery() {
        return Optional.of("SELECT CAST(r.trx_mysql_thread_id AS CHAR), CAST(b.trx_mysql_thread_id AS CHAR), p.USER, '', "
                + "COALESCE(b.trx_query, (SELECT s.SQL_TEXT FROM performance_schema.events_statements_current s "
                + "JOIN performance_schema.threads t ON t.THREAD_ID = s.THREAD_ID "
                + "WHERE t.PROCESSLIST_ID = b.trx_mysql_thread_id LIMIT 1)), "
                + "TIMESTAMPDIFF(SECOND, b.trx_started, NOW()) FROM performance_schema.data_lock_waits w "
                + "JOIN information_schema.INNODB_TRX r ON r.trx_id = w.REQUESTING_ENGINE_TRANSACTION_ID "
                + "JOIN information_schema.INNODB_TRX b ON b.trx_id = w.BLOCKING_ENGINE_TRANSACTION_ID "
                + "LEFT JOIN information_schema.PROCESSLIST p ON p.ID = b.trx_mysql_thread_id");
    }

    @Override
    public Optional<String> progressQuery(String id) {
        String thread = DatabasePlugin.numericSessionId(id);
        return Optional.of("SELECT ROUND(100 * s.WORK_COMPLETED / s.WORK_ESTIMATED) "
                + "FROM performance_schema.events_stages_current s "
                + "JOIN performance_schema.threads t ON t.THREAD_ID = s.THREAD_ID "
                + "WHERE t.PROCESSLIST_ID = " + thread + " AND s.WORK_ESTIMATED > 0");
    }

    @Override
    public Optional<String> cancelSessionSql(String id) {
        return Optional.of("KILL QUERY " + DatabasePlugin.numericSessionId(id));
    }

    /** {@code KILL n}: chiude la connessione. */
    @Override
    public Optional<String> terminateSessionSql(String id) {
        return Optional.of("KILL " + DatabasePlugin.numericSessionId(id));
    }

    @Override
    public List<String> commonTypes() {
        return List.of("INT", "BIGINT", "SMALLINT", "TINYINT", "DECIMAL(10,2)", "DOUBLE", "FLOAT", "BOOLEAN",
                "BIT(1)", "CHAR(10)", "VARCHAR(255)", "TEXT", "MEDIUMTEXT", "LONGTEXT", "DATE", "DATETIME",
                "TIMESTAMP", "TIME", "YEAR", "JSON", "BLOB", "LONGBLOB", "BINARY(16)", "VARBINARY(255)");
    }

    /** Come il predefinito, con {@code ON UPDATE CURRENT_TIMESTAMP}, {@code AUTO_INCREMENT} e il commento in linea. */
    @Override
    public String columnDefinition(ColumnDef column) {
        // MariaDB dice «NULL» il predefinito che non c'è, e in una colonna obbligatoria lo rifiuta.
        boolean noDefault = !column.nullable() && "NULL".equalsIgnoreCase(column.defaultValue());
        StringBuilder sb = new StringBuilder(DdlWriter.columnDefinition(noDefault ? new ColumnDef(column.name(),
                column.typeName(), column.jdbcType(), column.size(), column.scale(), false, null,
                column.autoIncrement(), column.comment(), column.ordinal()) : column, this));
        String update = MySqlColumns.onUpdate(column);
        if (!update.isEmpty()) {
            sb.append(' ').append(update);
        }
        if (column.autoIncrement()) {
            sb.append(" AUTO_INCREMENT");
        }
        if (!column.comment().isEmpty()) {
            sb.append(" COMMENT ").append(literal(column.comment()));
        }
        return sb.toString();
    }

    @Override
    public boolean writesAutoIncrement(ColumnDef current, ColumnDef wanted, boolean onlyKey) {
        return true;
    }

    /**
     * Il {@code CREATE TABLE} generico; il commento della tabella si scrive con
     * {@code ALTER TABLE ... COMMENT}, quelli delle colonne nelle loro
     * definizioni, perché MySQL non ha {@code COMMENT ON}.
     */
    @Override
    public String createTableSql(TableInfo table) {
        TableInfo bare = new TableInfo(table.table(), table.columns(), table.primaryKey(), table.foreignKeys(),
                table.indexes(), "");
        String ddl = DdlWriter.createTable(bare, this);
        // DdlWriter aggiunge COMMENT ON COLUMN per le colonne commentate: qui sono già in linea.
        List<String> lines = new ArrayList<>();
        for (String line : ddl.split("\n", -1)) {
            if (!line.startsWith("COMMENT ON COLUMN ")) {
                lines.add(line);
            }
        }
        String out = String.join("\n", lines).strip() + "\n";
        if (!table.comment().isEmpty()) {
            out += "\nALTER TABLE " + qualified(table.table()) + " COMMENT = " + literal(table.comment()) + ";\n";
        }
        return out;
    }

    /** {@code ALTER TABLE t MODIFY COLUMN <definizione intera>}: MySQL ridefinisce la colonna tutta. */
    @Override
    public String alterColumnTypeSql(MetaNode table, ColumnDef column) {
        return "ALTER TABLE " + qualified(table) + " MODIFY COLUMN " + columnDefinition(column) + ";";
    }

    /** Come {@link #alterColumnTypeSql}: {@code MODIFY COLUMN} con la definizione intera. */
    @Override
    public String setNullableSql(MetaNode table, ColumnDef column) {
        return alterColumnTypeSql(table, column);
    }

    /**
     * Un'istruzione sola: {@code CHANGE COLUMN} se cambia il nome,
     * {@code MODIFY COLUMN} se cambiano tipo, nullabilità, {@code ON UPDATE} o {@code AUTO_INCREMENT},
     * altrimenti {@code ALTER COLUMN ... SET DEFAULT | DROP DEFAULT}. {@code SET DEFAULT}
     * non prende {@code CURRENT_TIMESTAMP}: anche lì {@code MODIFY COLUMN}.
     */
    @Override
    public String alterColumnSql(MetaNode table, ColumnDef current, ColumnDef wanted) {
        boolean rename = !current.name().equals(wanted.name());
        boolean redefine = !DdlWriter.sameType(current, wanted) || current.nullable() != wanted.nullable()
                || !MySqlColumns.onUpdate(current.generation()).equals(MySqlColumns.onUpdate(wanted.generation()))
                || current.autoIncrement() != wanted.autoIncrement();
        boolean def = !DdlWriter.sameDefault(current.defaultValue(), wanted.defaultValue());
        if (rename) {
            return "ALTER TABLE " + qualified(table) + " CHANGE COLUMN " + quoteIdentifier(current.name()) + " "
                    + columnDefinition(wanted) + ";";
        }
        if (redefine || def && MySqlColumns.isCurrentTimestamp(wanted.defaultValue())) {
            return alterColumnTypeSql(table, wanted);
        }
        return def ? setDefaultSql(table, wanted) : "";
    }

    /** {@code DROP INDEX i ON t}. */
    @Override
    public String dropIndexSql(MetaNode table, String index) {
        return "DROP INDEX " + quoteIdentifier(index) + " ON " + qualified(table) + ";";
    }

    /** {@code ALTER TABLE t DROP PRIMARY KEY}: in MySQL la chiave primaria non ha un nome da usare. */
    @Override
    public String dropPrimaryKeySql(MetaNode table, String constraintName) {
        return "ALTER TABLE " + qualified(table) + " DROP PRIMARY KEY;";
    }

    /** {@code ALTER TABLE t DROP FOREIGN KEY nome}. */
    @Override
    public String dropForeignKeySql(MetaNode table, ForeignKeyDef foreignKey) {
        if (foreignKey.name().isEmpty()) {
            return DatabasePlugin.super.dropForeignKeySql(table, foreignKey);
        }
        return "ALTER TABLE " + qualified(table) + " DROP FOREIGN KEY " + quoteIdentifier(foreignKey.name()) + ";";
    }

    /**
     * Un letterale stringa con apici e barre rovesciate raddoppiati. Con il
     * {@code sql_mode} predefinito la barra rovesciata è un carattere di escape:
     * senza raddoppiarla {@code \'} chiuderebbe la stringa in anticipo. Con
     * {@code NO_BACKSLASH_ESCAPES} il letterale resta una stringa sola (nessuna
     * injection), ma ogni barra rovesciata del valore vi compare due volte: per
     * i valori c'è {@link #textLiteral}, questo resta dove il server vuole un
     * letterale semplice, come in un commento.
     */
    static String literal(String text) {
        return "'" + text.replace("\\", "\\\\").replace("'", "''") + "'";
    }

    @Override
    public String stringLiteral(String text) {
        if (text.indexOf('\0') >= 0) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NUL_CHARACTER));
        }
        return literal(text);
    }

    /**
     * Un testo con una barra rovesciata si scrive senza metterla in un letterale: con {@code NO_BACKSLASH_ESCAPES}
     * {@code 'C:\\dati'} varrebbe due barre, e chi rilegge un export non sa con quale {@code sql_mode} girerà
     *.
     */
    @Override
    public String textLiteral(String text, int jdbcType) {
        String literal = stringLiteral(text);
        return literal.indexOf('\\') < 0 ? literal : controlLiteral(text);
    }

    @Override
    public String valueLiteral(Object value, int jdbcType) {
        String literal = DatabasePlugin.super.valueLiteral(value, jdbcType);
        return literal.indexOf('\\') < 0 ? literal : textLiteral(value.toString(), jdbcType);
    }

    /**
     * {@code CONCAT(_utf8mb4'AB', CHAR(13 USING utf8mb4), _utf8mb4'CD')}, con le barre rovesciate scritte allo stesso
     * modo. Un escape come {@code \r} c'è solo per qualche carattere, e con {@code NO_BACKSLASH_ESCAPES} varrebbe due
     * caratteri; senza {@code USING} il confronto sarebbe tra byte. Senza {@code _utf8mb4} i tratti avrebbero la
     * collation della connessione: se è un'altra, il confronto con una colonna dà l'errore 1267.
     */
    @Override
    public String controlLiteral(String text) {
        List<String> pieces = ControlCharacters.pieces(text, MySqlFamilyPlugin::backslashes,
                "CHAR(%d USING utf8mb4)"::formatted);
        return "CONCAT(" + String.join(", ", pieces) + ")";
    }

    /** Un tratto senza caratteri di controllo: {@code _utf8mb4'C:', CHAR(92 USING utf8mb4), _utf8mb4'dati'}. */
    private static String backslashes(String text) {
        List<String> out = new ArrayList<>();
        Matcher piece = BACKSLASHES_OR_TEXT.matcher(text);
        while (piece.find()) {
            String s = piece.group();
            out.add(s.charAt(0) == '\\' ? "CHAR(" + "92, ".repeat(s.length() - 1) + "92 USING utf8mb4)"
                    : "_utf8mb4" + literal(s));
        }
        return String.join(", ", out);
    }

    // ---------------------------------------------------------------------
    // Editor degli oggetti e azioni del navigator

    @Override
    public Optional<String> dependenciesQuery() {
        return Optional.of(STANDARD_DEPENDENCIES_QUERY);
    }

    /** Righe stimate e spazio di dati e indici da {@code information_schema.TABLES}. */
    @Override
    public Optional<String> tableStatsQuery() {
        return Optional.of("SELECT TABLE_SCHEMA, TABLE_NAME, TABLE_ROWS, DATA_LENGTH + INDEX_LENGTH "
                + "FROM information_schema.TABLES WHERE TABLE_TYPE = 'BASE TABLE' AND TABLE_SCHEMA NOT IN "
                + "('mysql', 'information_schema', 'performance_schema', 'sys')");
    }

    /** Richieste servite dal buffer pool di InnoDB su tutte le richieste di lettura. */
    @Override
    public Optional<String> cacheHitQuery() {
        return Optional.of("SELECT 100.0 * (1 - r.v / NULLIF(q.v, 0)) FROM "
                + "(SELECT VARIABLE_VALUE + 0 AS v FROM performance_schema.global_status "
                + "WHERE VARIABLE_NAME = 'Innodb_buffer_pool_reads') r, "
                + "(SELECT VARIABLE_VALUE + 0 AS v FROM performance_schema.global_status "
                + "WHERE VARIABLE_NAME = 'Innodb_buffer_pool_read_requests') q");
    }

    /** Dati e indici del database corrente. */
    @Override
    public Optional<String> databaseSizeQuery() {
        return Optional.of("SELECT SUM(DATA_LENGTH + INDEX_LENGTH) FROM information_schema.TABLES "
                + "WHERE TABLE_SCHEMA = DATABASE()");
    }

    /** Ogni istruzione di schema conferma, anche un {@code GRANT}, tranne creare o togliere una tabella temporanea. */
    @Override
    public boolean ddlCommits(String sql) {
        return !TEMPORARY_TABLE.matcher(sql).find();
    }

    /** Dati più indici, da {@code information_schema.TABLES}. */
    @Override
    public Optional<String> tableSizeQuery() {
        return Optional.of("SELECT DATA_LENGTH + INDEX_LENGTH FROM information_schema.TABLES "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?");
    }

    /** {@code CASCADE} in {@code DROP TABLE} si accetta ma non fa nulla: non si propone. */
    @Override
    public boolean supportsDropCascade() {
        return false;
    }

    /** Tabelle e viste si rinominano con {@code RENAME TABLE}. */
    @Override
    public String renameSql(MetaNode node, String newName) {
        if (node.kind() == MetaKind.TABLE || node.kind() == MetaKind.VIEW) {
            MetaNode renamed = new MetaNode(node.kind(), newName, node.catalog(), node.schema(), null, null, "", true);
            return "RENAME TABLE " + qualified(node) + " TO " + qualified(renamed) + ";";
        }
        if (node.kind() == MetaKind.INDEX && node.table() != null) {
            MetaNode table = new MetaNode(MetaKind.TABLE, node.table(), node.catalog(), node.schema(), null, null,
                    "", false);
            return "ALTER TABLE " + qualified(table) + " RENAME INDEX " + quoteIdentifier(node.name()) + " TO "
                    + quoteIdentifier(newName) + ";";
        }
        return DatabasePlugin.super.renameSql(node, newName);
    }

    /** Uno schema è un database: {@code CREATE DATABASE}. */
    @Override
    public String createSchemaSql(String name) {
        return "CREATE DATABASE " + quoteIdentifier(name) + ";";
    }

    @Override
    public boolean supportsSequences() {
        return false;
    }

    /** Niente sequenze: un commento. */
    @Override
    public String createSequenceSql(String schema, String name, long start, long increment) {
        return DdlWriter.unsupported(MySqlNote.NO_SEQUENCES, displayName());
    }

    /** {@code INSERT ... ON DUPLICATE KEY UPDATE}. */
    @Override
    public String mergeSql(MetaNode table, List<String> columns, List<String> key, List<String> values) {
        List<String> rest = columns.stream().filter(c -> !key.contains(c)).toList();
        List<String> update = (rest.isEmpty() ? key : rest).stream()
                .map(c -> quoteIdentifier(c) + " = VALUES(" + quoteIdentifier(c) + ")").toList();
        return "INSERT INTO " + qualified(table) + " (" + DdlWriter.columnList(columns, this) + ")\nVALUES ("
                + String.join(", ", values) + ")\nON DUPLICATE KEY UPDATE " + String.join(", ", update) + ";";
    }

    /**
     * Le viste con {@code CREATE OR REPLACE}; procedure, funzioni e trigger
     * non lo hanno in MySQL: si tolgono e si ricreano. Tutto nel database del
     * nodo, non in quello attivo ({@link MySqlSource}).
     */
    @Override
    public String replaceSourceSql(MetaNode node, String source) {
        if (replacesSourceByDrop(node.kind())) {
            return dropForReplace(node) + "\n" + bind(node, source, false) + ";";
        }
        return DatabasePlugin.super.replaceSourceSql(node,
                node.kind() == MetaKind.VIEW ? bind(node, source, false) + ";" : source);
    }

    @Override
    public boolean replacesSourceByDrop(MetaKind kind) {
        return kind == MetaKind.PROCEDURE || kind == MetaKind.FUNCTION || kind == MetaKind.TRIGGER;
    }

    @Override
    public Optional<SourceSwap> sourceSwap(MetaNode node, String source, SourceDefinition original) {
        if (!replacesSourceByDrop(node.kind())) {
            return Optional.empty();
        }
        String create = bind(node, source, false);
        SourceDefinition restore;
        try {
            restore = original.withText(bind(node, original.text(), true));
        } catch (ExplainedArgumentException e) {
            throw MySqlSource.refuse(MySqlText.SOURCE_NO_ORIGINAL, node.name());
        }
        return Optional.of(new SourceSwap(dropForReplace(node), create, restore));
    }

    private String dropForReplace(MetaNode node) {
        return "DROP " + DatabasePlugin.objectKeyword(node.kind()) + " IF EXISTS " + qualified(node) + ";";
    }

    private static String bind(MetaNode node, String source, boolean fromServer) {
        return MySqlSource.bind(source, node.kind(), node.name(), database(node), fromServer);
    }

    /** MySQL e MariaDB chiamano schema il database: {@code USE}. */
    @Override
    public Optional<String> setSchemaSql(String schema) {
        return Optional.of("USE " + quoteIdentifier(schema));
    }

    // ---------------------------------------------------------------------
    // Rete, strumenti e copia (blocco E)

    /** I lock di InnoDB da {@code performance_schema.data_locks} (MySQL 8). */
    @Override
    public Optional<String> locksQuery() {
        return Optional.of("SELECT l.ENGINE_TRANSACTION_ID AS transazione, t.PROCESSLIST_ID AS sessione, "
                + "t.PROCESSLIST_USER AS utente, l.OBJECT_SCHEMA AS schema_name, l.OBJECT_NAME AS tabella, "
                + "l.INDEX_NAME AS indice, l.LOCK_TYPE AS tipo, l.LOCK_MODE AS modalita, l.LOCK_STATUS AS stato, "
                + "l.LOCK_DATA AS dati FROM performance_schema.data_locks l "
                + "LEFT JOIN performance_schema.threads t ON t.THREAD_ID = l.THREAD_ID");
    }

    /** La tabella dello stato globale: {@code performance_schema} in MySQL. */
    String globalStatusTable() {
        return "performance_schema.global_status";
    }

    @Override
    public deer.client.db.monitor.ServerMonitor monitor() {
        return new MySqlMonitor(globalStatusTable(), this instanceof MySqlPlugin);
    }

    /** Sessioni non ferme, commit e rollback del motore, righe lette da InnoDB. */
    @Override
    public Optional<String> statsQuery() {
        String status = globalStatusTable();
        return Optional.of("SELECT (SELECT COUNT(*) FROM information_schema.PROCESSLIST WHERE COMMAND <> 'Sleep') "
                + "AS sessioni, (SELECT SUM(VARIABLE_VALUE) FROM " + status + " WHERE VARIABLE_NAME IN "
                + "('Handler_commit', 'Handler_rollback')) AS transazioni, (SELECT SUM(VARIABLE_VALUE) FROM "
                + status + " WHERE VARIABLE_NAME = 'Innodb_rows_read') AS letture");
    }

    /** {@code mysqldump} con transazione coerente, password in {@code MYSQL_PWD}. */
    @Override
    public Optional<deer.client.db.NativeTool> backupTool() {
        return Optional.of(new deer.client.db.NativeTool("mysqldump", List.of("--host={host}", "--port={port}",
                "--user={user}", "--single-transaction", "--routines", "--triggers", "--result-file={file}",
                "--", "{database}"), "MYSQL_PWD", MySqlText.MYSQLDUMP.text()));
    }

    /** Un file di {@code mysqldump} finisce con «Dump completed», salvo quando i commenti sono spenti. */
    @Override
    public boolean interruptedBackup(java.nio.file.Path file) throws java.io.IOException {
        return deer.client.db.DumpText.missingEnd(file, "-- MySQL dump ", "-- Dump completed")
                || deer.client.db.DumpText.missingEnd(file, "-- MariaDB dump ", "-- Dump completed");
    }

    /**
     * Il client {@code mysql} che esegue il file con {@code source}, password in {@code MYSQL_PWD}. Il client di
     * MariaDB, che può chiamarsi {@code mysql} anche lui, dopo un errore va avanti ed esce con 0 se non gli si dice
     * di fermarsi. Quello di MySQL si ferma da solo e non conosce l'opzione: con {@code loose} avvisa soltanto.
     */
    @Override
    public Optional<deer.client.db.NativeTool> restoreTool() {
        return Optional.of(new deer.client.db.NativeTool("mysql", List.of("--host={host}", "--port={port}",
                "--user={user}", "--database={database}", "--loose-abort-source-on-error",
                "--execute=source {file}"), "MYSQL_PWD", MySqlText.MYSQL.text()));
    }

    /** {@code TIME} va da -838:59:59 a 838:59:59. */
    @Override
    public boolean timeIsDuration() {
        return true;
    }

    @Override
    public String readSpecialTemporal(ResultSet rs, int column, int jdbcType) throws SQLException {
        if (jdbcType != Types.DATE && jdbcType != Types.TIMESTAMP) {
            return null;
        }
        // Il valore Java del driver può essere nullo o già normalizzato. Il suo testo conserva gli zeri.
        return serverTemporal(rs.getString(column), jdbcType);
    }

    @Override
    public String serverTemporal(String text, int jdbcType) {
        if (text == null || text.length() < 10
                || !(text.startsWith("0000-") || text.startsWith("00", 5) || text.startsWith("00", 8))) {
            return null;
        }
        boolean valid = switch (jdbcType) {
            case Types.DATE -> SERVER_DATE.matcher(text).matches();
            case Types.TIMESTAMP -> SERVER_TIMESTAMP.matcher(text).matches();
            default -> false;
        };
        return valid ? text.replace('T', ' ') : null;
    }

    /** {@code BOOLEAN} è {@code TINYINT(1)}: tiene da -128 a 127. */
    @Override
    public boolean booleanIsInteger() {
        return true;
    }

    /**
     * Senza precisione {@code DATETIME}, {@code TIMESTAMP} e {@code TIME} non tengono decimali, e il server
     * arrotonda. I driver la precisione non la scrivono né nel nome né nella scala: la dice la lunghezza.
     */
    @Override
    public int fractionDigits(deer.client.db.ColumnDef column) {
        int seconds = column.jdbcType() == java.sql.Types.TIME ? timeLength() : 19;
        return deer.client.db.ExactValues.fractionDigits(column, Math.clamp(column.size() - seconds - 1, 0, 6));
    }

    /** I caratteri che il driver conta per un {@code TIME} senza decimali. */
    int timeLength() {
        return 8;
    }

    /** Come lo standard, con {@code DATETIME(6)} per gli istanti e {@code LONGTEXT}/{@code LONGBLOB}. */
    @Override
    public String portableColumnType(int jdbcType, int size, int scale) {
        return switch (jdbcType) {
            case java.sql.Types.TIMESTAMP, java.sql.Types.TIMESTAMP_WITH_TIMEZONE -> "DATETIME(6)";
            // Senza precisione MySQL arrotonda al secondo.
            case java.sql.Types.TIME, java.sql.Types.TIME_WITH_TIMEZONE -> "TIME(6)";
            case java.sql.Types.DECIMAL, java.sql.Types.NUMERIC -> DdlWriter.decimalType(size, scale, 65, 30,
                    "DECIMAL(65,30)");
            default -> DdlWriter.portableType(jdbcType, size, scale, "LONGTEXT", "LONGBLOB");
        };
    }

    /** {@code JSON} per i documenti JSON del modello logico; gli altri tipi come lo standard. */
    @Override
    public String columnTypeOf(deer.client.db.LogicalType type) {
        return type.kind() == deer.client.db.LogicalType.Kind.JSON ? "JSON" : DatabasePlugin.super.columnTypeOf(type);
    }

    /** Le funzioni tipiche del dialetto, proposte dall'autocompletamento. */
    @Override
    public java.util.Map<String, deer.client.core.Explanation> sqlFunctions() {
        return java.util.Map.ofEntries(
                java.util.Map.entry("NOW", SqlFunctionText.CURRENT_DATE_TIME.text()),
                java.util.Map.entry("IFNULL", SqlFunctionText.VALUE_IF_NULL.text()),
                java.util.Map.entry("IF", SqlFunctionText.CONDITION.text()),
                java.util.Map.entry("GROUP_CONCAT", SqlFunctionText.CONCAT_GROUP.text()),
                java.util.Map.entry("DATE_FORMAT", SqlFunctionText.FORMAT_DATE.text()),
                java.util.Map.entry("STR_TO_DATE", SqlFunctionText.TEXT_TO_DATE.text()),
                java.util.Map.entry("DATEDIFF", SqlFunctionText.DATE_DIFFERENCE.text()),
                java.util.Map.entry("DATE_ADD", SqlFunctionText.ADD_TO_DATE.text()),
                java.util.Map.entry("JSON_EXTRACT", SqlFunctionText.JSON_VALUE.text()),
                java.util.Map.entry("CONCAT_WS", SqlFunctionText.CONCAT_SEPARATOR.text()));
    }

    /** Connector/J e il driver MariaDB: {@code connectTimeout}, in millisecondi. */
    @Override
    public java.util.Map<String, String> connectTimeoutProperties(int seconds) {
        return java.util.Map.of("connectTimeout", String.valueOf(seconds * 1000L));
    }

    /** I tipi spaziali di MySQL e MariaDB: il driver li chiama quasi sempre {@code GEOMETRY}. */
    private static final Set<String> SPATIAL_TYPES = Set.of("geometry", "point", "linestring", "polygon",
            "multipoint", "multilinestring", "multipolygon", "geometrycollection", "geomcollection");

    @Override
    public boolean isSpatialType(String typeName) {
        return typeName != null && SPATIAL_TYPES.contains(typeName.toLowerCase(Locale.ROOT));
    }

    /** {@code ST_AsText}. */
    @Override
    public String spatialAsWkt(String quotedColumn) {
        return "ST_AsText(" + quotedColumn + ")";
    }

    /** MySQL e MariaDB commentano le tabelle con {@code ALTER TABLE ... COMMENT}; le viste non hanno commenti. */
    @Override
    public java.util.Optional<String> commentSql(MetaNode node, String comment) {
        return node.kind() == MetaKind.TABLE
                ? java.util.Optional.of("ALTER TABLE " + qualified(node) + " COMMENT = " + stringLiteral(comment))
                : java.util.Optional.empty();
    }

    /**
     * MySQL e MariaDB commentano una colonna solo riscrivendone tutta la
     * definizione ({@code MODIFY COLUMN}): da una nota non si propone.
     */
    @Override
    public java.util.Optional<String> columnCommentSql(MetaNode table, String column, String comment) {
        return java.util.Optional.empty();
    }

    // ---------------------------------------------------------------------
    // Password scaduta

    /** ER_MUST_CHANGE_PASSWORD: la sessione è aperta ma accetta solo il cambio della password. */
    static final int MUST_CHANGE_PASSWORD = 1820;
    /** ER_MUST_CHANGE_PASSWORD_LOGIN: il server rifiuta l'accesso perché la password è scaduta. */
    static final int MUST_CHANGE_PASSWORD_LOGIN = 1862;

    /** I codici 1820 e 1862, gli stessi in MySQL e MariaDB. */
    @Override
    public boolean passwordExpired(String sqlState, int vendorCode, String message) {
        return vendorCode == MUST_CHANGE_PASSWORD || vendorCode == MUST_CHANGE_PASSWORD_LOGIN;
    }

    // ------------------------------------------------------------------
    // Griglia: le colonne ENUM, con i valori scritti nella definizione

    @Override
    public java.util.Map<String, List<String>> enumValues(Connection connection, MetaNode table) throws SQLException {
        String database = table.catalog() != null && !table.catalog().isEmpty() ? table.catalog()
                : table.schema() == null ? "" : table.schema();
        java.util.Map<String, List<String>> out = new java.util.LinkedHashMap<>();
        try (var ps = connection.prepareStatement("SELECT COLUMN_NAME, COLUMN_TYPE FROM information_schema.COLUMNS"
                + " WHERE TABLE_SCHEMA = COALESCE(NULLIF(?, ''), DATABASE()) AND TABLE_NAME = ?"
                + " AND DATA_TYPE = 'enum' ORDER BY ORDINAL_POSITION")) {
            ps.setString(1, database);
            ps.setString(2, table.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getString(1), parseEnum(rs.getString(2)));
                }
            }
        }
        return out;
    }

    /**
     * I valori di una definizione {@code enum('a','b')}: tra apici, con
     * l'apice raddoppiato o preceduto da una barra rovesciata dentro un valore.
     */
    static List<String> parseEnum(String definition) {
        List<String> out = new ArrayList<>();
        if (definition == null) {
            return out;
        }
        int open = definition.indexOf('(');
        int close = definition.lastIndexOf(')');
        if (open < 0 || close < open) {
            return out;
        }
        String body = definition.substring(open + 1, close);
        StringBuilder current = null;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (current == null) {
                if (c == '\'') {
                    current = new StringBuilder();
                }
            } else if (c == '\\' && i + 1 < body.length()) {
                current.append(body.charAt(++i));
            } else if (c == '\'') {
                if (i + 1 < body.length() && body.charAt(i + 1) == '\'') {
                    current.append('\'');
                    i++;
                } else {
                    out.add(current.toString());
                    current = null;
                }
            } else {
                current.append(c);
            }
        }
        return out;
    }

    @Override
    public boolean startupDmlInTransaction() {
        return true;
    }

    /** Le tabelle MyISAM e Aria non tornano indietro con il rollback. */
    @Override
    public boolean startupRollbackIsCertain() {
        return false;
    }

    /**
     * Le colonne non testuali si cercano con {@code CAST}. {@code BIT} per il server è binario e si legge come
     * numero; il driver dichiara così anche {@code TINYINT(1)}.
     */
    @Override
    public Optional<String> searchableText(deer.client.db.ColumnDef column) {
        if (DatabasePlugin.binaryType(column.jdbcType()) || isSpatialType(column.typeName())) {
            return Optional.empty();
        }
        String name = quoteIdentifier(column.name());
        if (column.jdbcType() == java.sql.Types.BIT) {
            name += " + 0";
        } else if (DatabasePlugin.textType(column.jdbcType())) {
            return Optional.of(name);
        }
        return Optional.of("CAST(" + name + " AS CHAR)");
    }

    /** MariaDB 11.4 e MySQL prima della 8.0.19 non accettano i nomi delle colonne dopo una tabella derivata. */
    @Override
    public String renamedColumnsQuery(String query, java.util.List<String> names) {
        return deer.client.db.AnalysisSql.renamedWithCte(this, query, names);
    }

    @Override
    public String lockedQuery(String select) {
        return select + "\nFOR UPDATE";
    }
    @Override
    public java.util.Optional<String> createIfMissing(deer.client.db.MetaNode node, String ddl) {
        return deer.client.db.IfMissing.clause(flavor(), ddl, java.util.Set.of("TABLE"));
    }


    @Override
    public java.util.List<deer.client.db.AdminScript> adminScripts() {
        return java.util.List.of(
                new deer.client.db.AdminScript("sessions", 1, "PROCESS", "SHOW FULL PROCESSLIST"),
                new deer.client.db.AdminScript("sizes", 1, "SELECT",
                        "SELECT table_schema, ROUND(SUM(data_length + index_length) / 1048576) AS size_mb "
                                + "FROM information_schema.tables GROUP BY table_schema ORDER BY size_mb DESC"));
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
        return java.util.Optional.of("SELECT COUNT(*), COALESCE(SUM(CAST(CONV(LEFT(MD5("
                + "JSON_ARRAY(" + cols + ")), 15), 16, 10) "
                + "AS UNSIGNED)), 0) FROM (SELECT " + cols + " FROM " + qualified(table)
                + (filter.isEmpty() ? "" : " WHERE (" + filter + "\n)") + ") deer_rows");
    }
}
