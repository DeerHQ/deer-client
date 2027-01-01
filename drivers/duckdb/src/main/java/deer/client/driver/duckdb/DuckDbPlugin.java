package deer.client.driver.duckdb;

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
import deer.client.db.DriverSource;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.IndexDetail;
import deer.client.db.JdbcMetadata;
import deer.client.db.LogicalType;
import deer.client.db.MavenArtifact;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.TableInfo;
import deer.client.db.TableLimit;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;

/**
 * DuckDB, database analitico su file. Il driver JDBC è sotto licenza MIT ma
 * contiene le librerie native di tutte le piattaforme (circa 80 MB): per non
 * appesantire il pacchetto si scarica da Maven Central quando serve, come
 * quello Oracle, con la verifica SHA-256.
 *
 * <p>Ogni file aperto è un catalogo, accanto a {@code system} e {@code temp},
 * che si nascondono; gli schemi stanno dentro i cataloghi ({@code main} è il
 * predefinito). {@code :memory:} apre un database in memoria condiviso dalle
 * connessioni della sessione.
 *
 * <p>{@code ALTER TABLE} di DuckDB non aggiunge né toglie chiavi esterne e
 * non toglie vincoli, e rifiuta di cambiare una tabella da cui dipende un
 * indice: per questi casi gli script contengono un commento che suggerisce di
 * ricostruire la tabella.
 */
public final class DuckDbPlugin implements DatabasePlugin {
    /** Proprietà JDBC del driver DuckDB per aprire il file in sola lettura. */
    static final String READ_ONLY_PROPERTY = "duckdb.read_only";

    static final MavenArtifact DUCKDB = new MavenArtifact("org.duckdb", "duckdb_jdbc", "2.0.1.0",
            "3f55cea5cac918c8b4f0519be019f2323fffbdc482dfcd5f73f54189ba9ad5ce", 81_315_067L, "MIT License",
            "https://github.com/duckdb/duckdb/blob/main/LICENSE");

    /**
     * Le piattaforme di cui il jar di DuckDB contiene la libreria nativa, con
     * il nome che le dà il jar. macOS su Intel non c'è più dalla versione 2.
     */
    private static final java.util.Set<String> NATIVE_PLATFORMS = java.util.Set.of(
            "linux_amd64", "linux_arm64", "macos_arm64", "windows_amd64");

    /**
     * Il nome della piattaforma come lo scrive il jar di DuckDB.
     *
     * @param osName il valore di {@code os.name}
     * @param osArch il valore di {@code os.arch}
     */
    static String platform(String osName, String osArch) {
        String os = osName.toLowerCase(java.util.Locale.ROOT);
        String system = os.startsWith("mac") ? "macos" : os.startsWith("windows") ? "windows" : "linux";
        String arch = switch (osArch.toLowerCase(java.util.Locale.ROOT)) {
            case "x86_64", "amd64" -> "amd64";
            case "aarch64", "arm64" -> "arm64";
            default -> osArch;
        };
        return system + "_" + arch;
    }

    /** Vero se il jar di DuckDB ha la libreria nativa per la piattaforma. */
    static boolean nativeAvailable(String osName, String osArch) {
        return NATIVE_PLATFORMS.contains(platform(osName, osArch));
    }

    @Override
    public java.util.Optional<String> unavailableHere() {
        return unavailableReason().map(Explanation::message);
    }

    @Override
    public java.util.Optional<Explanation> unavailableReason() {
        String os = System.getProperty("os.name", "");
        String arch = System.getProperty("os.arch", "");
        if (nativeAvailable(os, arch)) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(Explanation.of(DuckDbProblem.NO_NATIVE_LIBRARY, DUCKDB.version(),
                platform(os, arch)));
    }

    /** DuckDB non conosce CLOB: i testi lunghi sono VARCHAR, i binari BLOB. */
    @Override
    public String portableColumnType(int jdbcType, int size, int scale) {
        return deer.client.db.DdlWriter.portableType(jdbcType, size, scale, "VARCHAR", "BLOB");
    }

    /** Nel modello DuckDB ha UUID e JSON nativi, e la lunghezza di VARCHAR è solo sintassi. */
    @Override
    public String columnTypeOf(LogicalType type) {
        return switch (type.kind()) {
            case UUID -> "UUID";
            case JSON -> "JSON";
            case TEXT -> "VARCHAR";
            default -> DatabasePlugin.super.columnTypeOf(type);
        };
    }

    @Override
    public Optional<Explanation> modelTypeLimit(LogicalType type, String table, String column) {
        return type.kind() == LogicalType.Kind.TEXT && type.length() > 0
                ? Optional.of(Explanation.of(DuckDbNote.TEXT_LENGTH_IGNORED, table, column, type.length()))
                : Optional.empty();
    }

    /** CSV, Parquet e JSON come tabelle, l'appender e la scrittura Parquet: {@link DuckDbFileEngine}. */
    @Override
    public Optional<deer.client.db.DataFileEngine> dataFileEngine() {
        return Optional.of(new DuckDbFileEngine(this));
    }

    /** Come DuckDB comincia il rifiuto di un'istruzione in una transazione già fallita; il driver non dà uno stato SQL. */
    private static final String IN_FAILED_TRANSACTION = "Current transaction is aborted";

    /**
     * In DuckDB un errore qualunque, anche di sintassi, fa fallire la
     * transazione, e un {@code COMMIT} la annulla senza dirlo. Il driver non
     * espone lo stato: lo dice il rifiuto di una lettura che non cambia niente.
     */
    @Override
    public boolean transactionFailed(Connection connection) throws SQLException {
        if (connection.getAutoCommit()) {
            return false;
        }
        try {
            transactionId(connection);
            return false;
        } catch (SQLException e) {
            if (refusedInFailedTransaction(e)) {
                return true;
            }
            throw e;
        }
    }

    @Override
    public boolean refusedInFailedTransaction(SQLException error) {
        return error.getMessage() != null && error.getMessage().contains(IN_FAILED_TRANSACTION);
    }

    /**
     * Dopo un {@code COMMIT} o un {@code ROLLBACK} scritto a mano il driver
     * crede aperta una transazione che non c'è più, e ogni modifica dopo si
     * confermerebbe da sola. Senza transazione ogni istruzione ha un numero
     * suo; un {@code BEGIN} di prova invece farebbe fallire quella viva.
     */
    @Override
    public boolean reopenClosedTransaction(Connection connection) throws SQLException {
        if (connection.getAutoCommit()) {
            return false;
        }
        try {
            if (transactionId(connection) == transactionId(connection)) {
                return false;
            }
        } catch (SQLException e) {
            if (refusedInFailedTransaction(e)) {
                // Fallita ma ancora aperta: la chiude l'utente.
                return false;
            }
            throw e;
        }
        try (java.sql.Statement st = connection.createStatement()) {
            st.execute("BEGIN");
        }
        return true;
    }

    private static long transactionId(Connection connection) throws SQLException {
        try (java.sql.Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT txid_current()")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Override
    public boolean startupDmlInTransaction() {
        return true;
    }

    @Override
    public String id() {
        return "duckdb";
    }

    @Override
    public String displayName() {
        return "DuckDB";
    }

    /** In ordine crescente i {@code NULL} vengono in fondo. */
    @Override
    public boolean ascendingNullsLast() {
        return true;
    }

    @Override
    public int defaultPort() {
        return 0;
    }

    @Override
    public boolean fileBased() {
        return true;
    }

    /** DuckDB ha le stringhe {@code $$...$$} e i cast {@code ::} di PostgreSQL. */
    @Override
    public deer.client.sql.IdentifierCase identifierCase() {
        return deer.client.sql.IdentifierCase.PRESERVED;
    }

    /** Una tabella temporanea nasconde quella vera solo in questa sessione: il salvataggio andrebbe in quella. */
    @Override
    public java.util.Optional<deer.client.db.TableOrigin> locateTable(java.sql.Connection connection,
            deer.client.sql.SingleTableSelect source, java.util.function.Consumer<java.sql.Statement> running)
            throws java.sql.SQLException {
        if (source.schema() == null) {
            try (java.sql.PreparedStatement ps = connection.prepareStatement(
                    "SELECT 1 FROM duckdb_tables() WHERE temporary AND lower(table_name) = lower(?)")) {
                ps.setString(1, source.table());
                running.accept(ps);
                try (java.sql.ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return java.util.Optional.empty();
                    }
                }
            }
        }
        return DatabasePlugin.super.locateTable(connection, source, running);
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
        return new DriverSource.Download(DUCKDB, "org.duckdb.DuckDBDriver");
    }

    @Override
    public String jdbcUrl(ConnectionProfile profile) {
        if (!profile.customUrl().isEmpty()) {
            return profile.customUrl();
        }
        String database = profile.database();
        if (database.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NO_DATABASE_FILE, "DuckDB"));
        }
        if (database.equals(":memory:")) {
            return "jdbc:duckdb::memory:deer-" + profile.id().replaceAll("[^A-Za-z0-9-]", "");
        }
        return "jdbc:duckdb:" + Path.of(database).toAbsolutePath();
    }

    /** Niente utente né password; la sola lettura si chiede all'apertura del file. */
    @Override
    public Properties connectionProperties(ConnectionProfile profile, char[] password) {
        Properties props = DatabasePlugin.super.connectionProperties(profile, null);
        props.remove("user");
        if (profile.readOnly()) {
            props.setProperty(READ_ONLY_PROPERTY, "true");
        }
        return props;
    }

    @Override
    public boolean usesCatalogs() {
        return true;
    }

    /** Gli schemi interni e i cataloghi {@code system} e {@code temp}. */
    @Override
    public boolean isSystemSchema(String schema) {
        String s = schema.toLowerCase(Locale.ROOT);
        return s.equals("information_schema") || s.equals("pg_catalog") || s.equals("system") || s.equals("temp");
    }

    /** Con il catalogo, se il nodo lo ha: {@code "file"."schema"."tabella"}. */
    @Override
    public String qualified(MetaNode node) {
        String name = DatabasePlugin.super.qualified(node);
        return node.catalog() == null || node.catalog().isEmpty() ? name : quoteIdentifier(node.catalog()) + "." + name;
    }

    /** Le funzioni di {@link DatabaseMetaData#getFunctions} sono quelle interne: le macro sono in una cartella. */
    @Override
    public boolean listsMetadataFunctions() {
        return false;
    }

    @Override
    public List<ObjectFolder> extraFolders() {
        return List.of(
                new ObjectFolder(MetaKind.SEQUENCE, DbText.SEQUENCES.text(),
                        "SELECT sequence_name, '' FROM duckdb_sequences() WHERE schema_name = ? "
                                + "AND database_name = current_database() ORDER BY 1"),
                new ObjectFolder(MetaKind.FUNCTION, DbText.MACROS.text(),
                        "SELECT function_name, function_type FROM duckdb_functions() WHERE schema_name = ? "
                                + "AND database_name = current_database() AND NOT internal "
                                + "AND function_type IN ('macro', 'table_macro') ORDER BY 1"));
    }

    /** {@code EXPLAIN}; con {@code analyze}, {@code EXPLAIN ANALYZE}, che esegue l'istruzione. */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        return List.of((analyze ? "EXPLAIN ANALYZE " : "EXPLAIN ") + DatabasePlugin.stripTerminator(sql));
    }

    /** {@code duckdb_tables().estimated_size}. */
    @Override
    public java.util.OptionalLong estimateTableRows(Connection connection, MetaNode table) throws SQLException {
        String schema = table.schema() == null || table.schema().isEmpty() ? null : table.schema();
        try (PreparedStatement ps = connection.prepareStatement("SELECT estimated_size FROM duckdb_tables() "
                + "WHERE database_name = current_database() AND schema_name = COALESCE(?, current_schema()) "
                + "AND table_name = ?")) {
            ps.setString(1, schema);
            ps.setString(2, table.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    long n = rs.getLong(1);
                    return rs.wasNull() ? java.util.OptionalLong.empty() : java.util.OptionalLong.of(n);
                }
            }
        }
        return java.util.OptionalLong.empty();
    }

    /** In DuckDB anche {@code CREATE} e {@code DROP} si annullano con il rollback. */
    @Override
    public boolean transactionalDdl() {
        return true;
    }

    /** Gli indici da {@code duckdb_indexes()}, con il testo di ciascuno: il driver non dice le colonne. */
    @Override
    public List<IndexDef> indexes(Connection connection, MetaNode table) throws SQLException {
        List<IndexDef> indexes = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT index_name, is_unique, "
                + "array_to_string(expressions, chr(31)), sql FROM duckdb_indexes() WHERE " + owner()
                + " AND table_name = ? ORDER BY index_name")) {
            bindOwner(ps, table).setString(3, table.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String expressions = rs.getString(3);
                    List<String> columns = expressions == null ? List.of()
                            : List.of(expressions.split("\u001f")).stream().map(DuckDbPlugin::unquote).toList();
                    indexes.add(new IndexDef(rs.getString(1), rs.getBoolean(2), columns,
                            IndexDetail.parse(id(), flavor(), rs.getString(4), columns.size(), "art")));
                }
            }
        }
        return indexes;
    }

    /**
     * Colonne e chiavi da {@link DatabaseMetaData}; indici e commento da
     * {@code duckdb_indexes()} e {@code duckdb_tables()}, perché il driver
     * non dice le colonne degli indici.
     */
    @Override
    public TableInfo tableInfo(Connection connection, MetaNode table) throws SQLException {
        DatabaseMetaData md = connection.getMetaData();
        List<IndexDef> indexes = indexes(connection, table);
        String comment = "";
        try (PreparedStatement ps = connection.prepareStatement("SELECT comment FROM duckdb_tables() WHERE " + owner()
                + " AND table_name = ?")) {
            bindOwner(ps, table).setString(3, table.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getString(1) != null) {
                    comment = rs.getString(1);
                }
            }
        }
        return withGenerated(connection, List.of(new TableInfo(table, JdbcMetadata.columns(md, table),
                JdbcMetadata.primaryKey(md, table), JdbcMetadata.foreignKeys(md, table), indexes, comment)))
                .getFirst();
    }

    /**
     * Le tabelle, tutte dello stesso schema, con le colonne calcolate segnate come tali: il driver ne dà la formula
     * come valore predefinito e lascia vuoto {@code IS_GENERATEDCOLUMN}, quindi un {@code INSERT} le nominerebbe
     *. La formula resta in {@link ColumnDef#defaultValue()}, come negli altri motori.
     */
    private static List<TableInfo> withGenerated(Connection connection, List<TableInfo> tables) throws SQLException {
        List<TableInfo> suspects = tables.stream()
                .filter(t -> t.columns().stream().anyMatch(c -> c.defaultValue() != null)).toList();
        if (suspects.isEmpty()) {
            return tables;
        }
        java.util.Set<List<String>> generated = new java.util.HashSet<>();
        // «*»: una versione senza is_generated risponde lo stesso, invece di rifiutare la query.
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM duckdb_columns() WHERE " + owner()
                + " AND column_default IS NOT NULL" + (suspects.size() == 1 ? " AND table_name = ?" : ""))) {
            bindOwner(ps, suspects.getFirst().table());
            if (suspects.size() == 1) {
                ps.setString(3, suspects.getFirst().table().name());
            }
            try (ResultSet rs = ps.executeQuery()) {
                boolean known = false;
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    known |= rs.getMetaData().getColumnLabel(i).equals("is_generated");
                }
                while (known && rs.next()) {
                    if (rs.getBoolean("is_generated")) {
                        generated.add(List.of(rs.getString("table_name"), rs.getString("column_name")));
                    }
                }
            }
        }
        return generated.isEmpty() ? tables : tables.stream().map(t -> new TableInfo(t.table(), t.columns().stream()
                .map(c -> !generated.contains(List.of(t.table().name(), c.name())) ? c : new ColumnDef(c.name(),
                        c.typeName(), c.jdbcType(), c.size(), c.scale(), c.nullable(), c.defaultValue(),
                        c.autoIncrement(), c.comment(), c.ordinal(), true)).toList(), t.primaryKey(),
                t.foreignKeys(), t.indexes(), t.comment(), t.binaryTextOrder(), t.primaryKeyName())).toList();
    }

    /** Una colonna calcolata si scrive con la sua formula: in un {@code DEFAULT} DuckDB non accetta altre colonne. */
    @Override
    public String columnDefinition(ColumnDef column) {
        return column.generated() && column.defaultValue() != null
                ? quoteIdentifier(column.name()) + " " + DdlWriter.typeOf(column) + " GENERATED ALWAYS AS ("
                        + column.defaultValue().strip() + ")"
                : DatabasePlugin.super.columnDefinition(column);
    }

    /**
     * Le chiavi primarie di uno schema da {@code duckdb_constraints()}, come
     * le legge il driver per una tabella, ma senza la tabella: la posizione è
     * quella della colonna nella lista del vincolo.
     */
    static final String PRIMARY_KEYS_SQL = "SELECT table_name AS \"TABLE_NAME\","
            + " unnest(constraint_column_names) AS \"COLUMN_NAME\","
            + " unnest(range(1, len(constraint_column_names) + 1)) AS \"KEY_SEQ\""
            + " FROM duckdb_constraints() WHERE constraint_type = 'PRIMARY KEY'"
            + " AND database_name = ? AND schema_name = ? ORDER BY table_name";

    /**
     * Colonne e chiavi esterne con una chiamata JDBC per schema, perché il
     * driver accetta una tabella {@code null}. Le chiavi primarie no: con la
     * tabella {@code null} il driver scrive {@code table_name = NULL} e non
     * trova niente (provato con duckdb_jdbc 2.0.1.0), e il modello restava
     * senza chiavi primarie. Si leggono con una query su
     * {@code duckdb_constraints()}.
     */
    @Override
    public List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            java.util.function.Consumer<List<MetaNode>> onNames) throws SQLException {
        List<TableInfo> read = JdbcMetadata.schemaModelWithViews(connection, catalog, schema, (c, cat, sch) -> {
            String database = cat != null && !cat.isEmpty() ? cat : c.getCatalog();
            if (database == null || sch == null || sch.isEmpty()) {
                return null;
            }
            java.util.Map<String, List<String>> pks;
            try (PreparedStatement ps = c.prepareStatement(PRIMARY_KEYS_SQL)) {
                ps.setString(1, database);
                ps.setString(2, sch);
                try (ResultSet rs = ps.executeQuery()) {
                    pks = JdbcMetadata.primaryKeysByTable(rs);
                }
            }
            try (ResultSet rs = c.getMetaData().getImportedKeys(cat, sch, null)) {
                return new JdbcMetadata.SchemaKeys(pks, JdbcMetadata.foreignKeysByTable(rs));
            }
        }, onNames);
        return withGenerated(connection, read);
    }

    /**
     * Il DDL dalle funzioni di catalogo di DuckDB: {@code duckdb_tables()}
     * (con gli indici della tabella), {@code duckdb_views()},
     * {@code duckdb_indexes()}, {@code duckdb_sequences()} e le macro da
     * {@code duckdb_functions()}.
     */
    @Override
    public String ddl(Connection connection, MetaNode node) throws SQLException {
        List<String> parts = new ArrayList<>();
        switch (node.kind()) {
            case TABLE, SYSTEM_TABLE -> {
                parts.addAll(catalogSql(connection, "SELECT sql FROM duckdb_tables() WHERE " + owner()
                        + " AND table_name = ?", node));
                if (!parts.isEmpty()) {
                    parts.addAll(catalogSql(connection, "SELECT sql FROM duckdb_indexes() WHERE " + owner()
                            + " AND table_name = ? AND sql IS NOT NULL ORDER BY index_name", node));
                    parts.addAll(comments(connection, node));
                }
            }
            case VIEW -> parts.addAll(catalogSql(connection, "SELECT sql FROM duckdb_views() WHERE " + owner()
                    + " AND view_name = ?", node));
            case INDEX -> parts.addAll(catalogSql(connection, "SELECT sql FROM duckdb_indexes() WHERE " + owner()
                    + " AND index_name = ?", node));
            case SEQUENCE -> parts.addAll(catalogSql(connection, "SELECT sql FROM duckdb_sequences() WHERE " + owner()
                    + " AND sequence_name = ?", node));
            case FUNCTION -> parts.addAll(DuckDbSource.macros(connection, this, node, owner()));
            default -> {
                // Gli altri oggetti non hanno un testo nel catalogo.
            }
        }
        if (parts.isEmpty()) {
            return DdlWriter.unavailable(node);
        }
        return String.join("\n\n", parts.stream().map(String::strip).toList()) + "\n";
    }

    /** I {@code COMMENT ON} della tabella, delle sue colonne e dei suoi indici, che {@code sql} non riporta. */
    private List<String> comments(Connection connection, MetaNode table) throws SQLException {
        List<String> out = new ArrayList<>();
        // «sql» nomina lo schema solo se non è main: chi riesegue lo script in un altro schema ritrova tutto lì.
        String schema = table.schema() == null || table.schema().equals("main") ? ""
                : quoteIdentifier(table.schema()) + ".";
        String name = schema + quoteIdentifier(table.name());
        try (PreparedStatement ps = connection.prepareStatement("SELECT 0, 0, table_name, comment FROM duckdb_tables() "
                + "WHERE " + owner() + " AND table_name = ? AND comment IS NOT NULL "
                + "UNION ALL SELECT 1, column_index, column_name, comment FROM duckdb_columns() "
                + "WHERE " + owner() + " AND table_name = ? AND comment IS NOT NULL "
                + "UNION ALL SELECT 2, 0, index_name, comment FROM duckdb_indexes() "
                + "WHERE " + owner() + " AND table_name = ? AND comment IS NOT NULL AND sql IS NOT NULL "
                + "ORDER BY 1, 2, 3")) {
            for (int i = 0; i < 3; i++) {
                ps.setString(3 * i + 1, table.catalog());
                ps.setString(3 * i + 2, table.schema());
                ps.setString(3 * i + 3, table.name());
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String part = quoteIdentifier(rs.getString(3));
                    String object = switch (rs.getInt(1)) {
                        case 0 -> "TABLE " + name;
                        case 1 -> "COLUMN " + name + "." + part;
                        default -> "INDEX " + schema + part;
                    };
                    out.add("COMMENT ON " + object + " IS " + DdlWriter.literal(rs.getString(4)) + ";");
                }
            }
        }
        return out;
    }

    /** Una vista o una macro si sostituisce nel suo schema, non in quello attivo, e solo con il suo nome. */
    @Override
    public String replaceSourceSql(MetaNode node, String source) {
        return DatabasePlugin.super.replaceSourceSql(node, node.kind() == MetaKind.VIEW
                || node.kind() == MetaKind.FUNCTION ? DuckDbSource.bind(this, node, source) : source);
    }

    private static String owner() {
        return "database_name = coalesce(?, current_database()) AND schema_name = coalesce(?, current_schema())";
    }

    private static PreparedStatement bindOwner(PreparedStatement ps, MetaNode node) throws SQLException {
        ps.setString(1, node.catalog());
        ps.setString(2, node.schema());
        return ps;
    }

    private static List<String> catalogSql(Connection connection, String sql, MetaNode node) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            bindOwner(ps, node).setString(3, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (rs.getString(1) != null) {
                        out.add(rs.getString(1));
                    }
                }
            }
        }
        return out;
    }

    /** Un'espressione d'indice che è solo un nome tra virgolette diventa il nome. */
    static String unquote(String expression) {
        String e = expression.strip();
        if (e.length() >= 2 && e.startsWith("\"") && e.endsWith("\"")) {
            return e.substring(1, e.length() - 1).replace("\"\"", "\"");
        }
        return e;
    }

    @Override
    public List<String> commonTypes() {
        return List.of("INTEGER", "BIGINT", "SMALLINT", "TINYINT", "HUGEINT", "DECIMAL(18,3)", "DOUBLE", "FLOAT",
                "BOOLEAN", "VARCHAR", "DATE", "TIME", "TIMESTAMP", "TIMESTAMPTZ", "INTERVAL", "UUID", "BLOB", "JSON",
                "VARCHAR[]");
    }

    /** Le azioni di una chiave esterna che DuckDB accetta. */
    private static final java.util.Set<String> KEY_RULES = java.util.Set.of("NO ACTION", "RESTRICT");

    /** DuckDB rifiuta {@code CASCADE}, {@code SET NULL} e {@code SET DEFAULT}, anche in un {@code CREATE TABLE}. */
    @Override
    public List<Explanation> rejectedIn(TableInfo table) {
        List<Explanation> out = new ArrayList<>();
        for (ForeignKeyDef fk : table.foreignKeys()) {
            if (!KEY_RULES.contains(fk.onDelete())) {
                out.add(TableLimit.foreignKeyRule(table.table(), fk, "ON DELETE " + fk.onDelete()));
            }
            if (!KEY_RULES.contains(fk.onUpdate())) {
                out.add(TableLimit.foreignKeyRule(table.table(), fk, "ON UPDATE " + fk.onUpdate()));
            }
        }
        return List.copyOf(out);
    }

    /** Ciò che DuckDB rifiuta è scritto sopra la tabella: chi copia lo script lo legge prima di eseguirlo. */
    @Override
    public String createTableSql(TableInfo table) {
        StringBuilder out = new StringBuilder();
        rejectedIn(table).forEach(x -> out.append(DdlWriter.unsupported(x)).append('\n'));
        return out.append(DatabasePlugin.super.createTableSql(table)).toString();
    }

    @Override
    public boolean altersForeignKeys() {
        return false;
    }

    /** DuckDB non aggiunge chiavi esterne con {@code ALTER TABLE}: un commento. */
    @Override
    public String addForeignKeySql(MetaNode table, ForeignKeyDef foreignKey) {
        return rebuild(table, Explanation.of(DuckDbNote.ADD_FOREIGN_KEY,
                String.join(", ", foreignKey.columns()), foreignKey.refTable()));
    }

    /** DuckDB non toglie chiavi esterne con {@code ALTER TABLE}: un commento. */
    @Override
    public String dropForeignKeySql(MetaNode table, ForeignKeyDef foreignKey) {
        return rebuild(table, Explanation.of(DuckDbNote.DROP_FOREIGN_KEY,
                String.join(", ", foreignKey.columns()), foreignKey.refTable()));
    }

    /** DuckDB non toglie la chiave primaria con {@code ALTER TABLE}: un commento. */
    @Override
    public String dropPrimaryKeySql(MetaNode table, String constraintName) {
        return rebuild(table, Explanation.of(DuckDbNote.DROP_PRIMARY_KEY));
    }

    private String rebuild(MetaNode table, Explanation what) {
        return DdlWriter.unsupported(DuckDbNote.REBUILD, what, qualified(table), quoteIdentifier(table.name()));
    }

    // ---------------------------------------------------------------------
    // Editor degli oggetti e azioni del navigator

    /** DuckDB non ha trigger. */
    @Override
    public Optional<String> triggersQuery() {
        return Optional.empty();
    }

    /** {@code INSERT ... ON CONFLICT DO UPDATE}. */
    @Override
    public boolean mergeRequiresUniqueKey() {
        return true;
    }

    @Override
    public String mergeSql(MetaNode table, List<String> columns, List<String> key, List<String> values) {
        return onConflictUpsertSql(table, columns, key, values);
    }

    /** DuckDB accetta con {@code USE} sia un database collegato sia uno schema. */
    @Override
    public Optional<String> setSchemaSql(String schema) {
        return Optional.of("USE " + quoteIdentifier(schema));
    }

    /** Le funzioni tipiche del dialetto, proposte dall'autocompletamento. */
    @Override
    public java.util.Map<String, deer.client.core.Explanation> sqlFunctions() {
        return java.util.Map.ofEntries(
                java.util.Map.entry("NOW", SqlFunctionText.CURRENT_DATE_TIME.text()),
                java.util.Map.entry("STRING_AGG", SqlFunctionText.CONCAT_GROUP.text()),
                java.util.Map.entry("LIST", SqlFunctionText.LIST_OF_GROUP.text()),
                java.util.Map.entry("DATE_TRUNC", SqlFunctionText.TRUNCATE_DATE.text()),
                java.util.Map.entry("STRFTIME", SqlFunctionText.FORMAT_DATE.text()),
                java.util.Map.entry("EPOCH", SqlFunctionText.EPOCH_SECONDS.text()),
                java.util.Map.entry("REGEXP_MATCHES", SqlFunctionText.REGEX_MATCH.text()),
                java.util.Map.entry("UNNEST", SqlFunctionText.EXPAND_LIST.text()),
                java.util.Map.entry("READ_CSV_AUTO", SqlFunctionText.READ_CSV.text()),
                java.util.Map.entry("READ_PARQUET", SqlFunctionText.READ_PARQUET.text()));
    }

    /**
     * {@code GEOMETRY}, il tipo dell'estensione {@code spatial}: c'è solo se
     * l'estensione è caricata, e allora c'è anche {@code ST_AsText}.
     */
    @Override
    public boolean isSpatialType(String typeName) {
        return typeName != null && typeName.equalsIgnoreCase("GEOMETRY");
    }

    /** {@code E'…\x0D…'}, come PostgreSQL. */
    @Override
    public String controlLiteral(String text) {
        return "E" + ControlCharacters.escaped(stringLiteral(text.replace("\\", "\\\\")), "\\x%02X"::formatted);
    }

    /** {@code TIMESTAMP '…'} e {@code TIME '…'} non tengono lo scostamento: con il fuso si scrivono per intero. */
    @Override
    public String valueLiteral(Object value, int jdbcType) {
        String special = value instanceof java.time.temporal.Temporal t ? DuckDbTemporal.text(t) : null;
        if (special != null) {
            return (value instanceof java.time.LocalDate ? "DATE '" : value instanceof java.time.LocalDateTime
                    ? "TIMESTAMP '" : "TIMESTAMP WITH TIME ZONE '") + special + "'";
        }
        String zoned = DatabasePlugin.zonedLiteral(value);
        return zoned != null ? zoned : DatabasePlugin.super.valueLiteral(value, jdbcType);
    }

    /** Nelle ore vicine a un cambio d'ora il driver sbaglia lo scostamento. */
    @Override
    public java.time.OffsetDateTime exactInstant(java.sql.ResultSet rs, int column, java.time.OffsetDateTime value)
            throws SQLException {
        return DuckDbTemporal.exactInstant(rs, column, value);
    }

    @Override
    public String serverTemporal(java.time.temporal.Temporal value) {
        return DuckDbTemporal.text(value);
    }

    @Override
    public String serverTemporal(String text, int jdbcType) {
        return DuckDbTemporal.accepted(text, jdbcType);
    }

    @Override
    public boolean readsAsText(Object value) {
        return DuckDbTypes.readsAsText(value);
    }

    @Override
    public Object readObject(ResultSet row, int column) throws SQLException {
        Object value = row.getObject(column);
        if (value instanceof String) {
            var metadata = row.getMetaData();
            if ("ENUM".equals(metadata.getColumnTypeName(column))) {
                return DuckDbEnumText.read(row, column, metadata.getClass());
            }
        }
        return value;
    }

    @Override
    public String serverText(Object value, deer.client.db.ColumnDef column) {
        return DuckDbTypes.serverText(value, column);
    }

    /** {@code ST_AsText} dell'estensione {@code spatial}. */
    @Override
    public String spatialAsWkt(String quotedColumn) {
        return "ST_AsText(" + quotedColumn + ")";
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione scritta da altri

    @Override
    public List<String> urlPrefixes() {
        return List.of("jdbc:duckdb:");
    }

    /** Lo schema {@code duckdb} (anche id di DataGrip) e l'id di DBeaver ({@code duckdb_jdbc}). */
    @Override
    public List<String> knownNames() {
        return List.of("duckdb", "duckdb_jdbc");
    }

    @Override
    public List<String> fileExtensions() {
        return List.of("duckdb", "ddb");
    }

    /** La manutenzione: CHECKPOINT e ANALYZE. */
    @Override
    public deer.client.db.admin.AdminDialect admin() {
        return new DuckDbAdmin(this);
    }

    /**
     * duckdb_jdbc 2.0.1.0 calcola tutto il risultato in memoria nativa prima
     * della prima riga, salvo con la proprietà {@code jdbc_stream_results=true}
     * ({@code DuckDBDriver}). Il plugin non la accende: con lo streaming il driver
     * rifiuta ogni altra istruzione sulla stessa connessione finché il
     * risultato aperto non è letto tutto o chiuso («connection has an open
     * result», provato con 2.0.1.0), e la sessione fa altre istruzioni sulla
     * connessione dell'editor mentre un risultato è a metà (le pagine per
     * chiave della scheda Dati). Senza streaming la memoria è nativa, fuori
     * dall'heap: il limite di memoria della griglia non la vede.
     */
    static final deer.client.db.FetchStrategy FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.NEVER;
        }

        @Override
        public String toString() {
            return "FetchStrategy DuckDB";
        }
    };

    /**
     * Le righe per viaggio della strategia predefinita: il driver le ignora
     * ({@code DuckDBPreparedStatement.setFetchSize} non fa niente).
     */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return FETCH;
    }

    /** Le colonne non testuali si cercano come testo con {@code CAST}. */
    @Override
    public Optional<String> searchableText(deer.client.db.ColumnDef column) {
        if (DatabasePlugin.binaryType(column.jdbcType()) || isSpatialType(column.typeName())) {
            return Optional.empty();
        }
        String name = quoteIdentifier(column.name());
        return Optional.of(DatabasePlugin.textType(column.jdbcType()) ? name : "CAST(" + name + " AS VARCHAR)");
    }

    /** Non c'è {@code ALTER SEQUENCE ... RESTART}. */
    @Override
    public boolean supportsSequenceRestart() {
        return false;
    }
}
