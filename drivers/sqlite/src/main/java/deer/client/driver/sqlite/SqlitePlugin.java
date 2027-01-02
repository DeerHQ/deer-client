package deer.client.driver.sqlite;

import deer.client.db.ControlCharacters;
import deer.client.db.DbText;
import deer.client.db.SqlFunctionText;
import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.ExplainedSQLException;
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
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.TableInfo;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.sqlite.Collation;

/** SQLite: un database è un file, senza schemi e senza credenziali. */
public final class SqlitePlugin implements DatabasePlugin {
    private static final String ID = "sqlite";
    private static final String DATA_COMPARE_COLLATION = "deer_client_compare";

    /** {@code TEXT} per i testi senza limite e i documenti JSON del modello logico. */
    @Override
    public String columnTypeOf(deer.client.db.LogicalType type) {
        return switch (type.kind()) {
            case JSON -> "TEXT";
            case TEXT -> type.length() > 0 ? "VARCHAR(" + type.length() + ")" : "TEXT";
            default -> DatabasePlugin.super.columnTypeOf(type);
        };
    }

    /**
     * Con {@code DECIMAL(10,2)} il driver dà come dimensione la somma, 12: qui torna la precisione dichiarata, che
     * documentazione, confronto e script scrivono così com'è.
     */
    @Override
    public ColumnDef driverColumn(ColumnDef c) {
        if (c.scale() <= 0 || c.size() <= c.scale() || c.size() >= 1_000_000) {
            return c;
        }
        return new ColumnDef(c.name(), c.typeName(), c.jdbcType(), c.size() - c.scale(), c.scale(), c.nullable(),
                c.defaultValue(), c.autoIncrement(), c.comment(), c.ordinal(), c.generated(), c.generation());
    }

    /** Il driver dà una dimensione solo se è scritta nel tipo dichiarato, qualunque sia. */
    @Override
    public String shownType(ColumnDef column) {
        if (column.typeName().contains("(") || column.size() <= 0 || column.size() >= 1_000_000) {
            return column.typeName();
        }
        return column.typeName() + "(" + column.size() + (column.scale() > 0 ? "," + column.scale() : "") + ")";
    }

    @Override
    public boolean startupDmlInTransaction() {
        return true;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "SQLite";
    }

    @Override
    public int defaultPort() {
        return 0;
    }

    @Override
    public boolean fileBased() {
        return true;
    }

    @Override
    public deer.client.sql.IdentifierCase identifierCase() {
        return deer.client.sql.IdentifierCase.PRESERVED;
    }

    /** Una tabella temporanea nasconde quella vera solo in questa sessione: il salvataggio andrebbe in quella. */
    @Override
    public java.util.Optional<deer.client.db.TableOrigin> locateTable(java.sql.Connection connection,
            deer.client.sql.SingleTableSelect source, java.util.function.Consumer<java.sql.Statement> running)
            throws java.sql.SQLException {
        if ("temp".equalsIgnoreCase(source.schema())) {
            return java.util.Optional.empty();
        }
        if (source.schema() == null) {
            try (java.sql.PreparedStatement ps = connection.prepareStatement(
                    "SELECT 1 FROM sqlite_temp_master WHERE name = ? COLLATE NOCASE")) {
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
        return SqlFlavor.SQLITE;
    }

    @Override
    public String distinctTextExpression(String quotedColumn) {
        return quotedColumn + " COLLATE BINARY";
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Bundled("org.sqlite.JDBC");
    }

    @Override
    public String jdbcUrl(ConnectionProfile profile) {
        if (!profile.customUrl().isEmpty()) {
            return profile.customUrl();
        }
        if (profile.database().isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NO_DATABASE_FILE, "SQLite"));
        }
        if (profile.database().equals(":memory:")) {
            // Con un nome per profilo le connessioni in più (navigatore, attività) vedono lo stesso
            // database: con «:memory:» da solo ognuna ne avrebbe uno suo, vuoto.
            return "jdbc:sqlite:file:deer-" + profile.id().replaceAll("[^A-Za-z0-9-]", "")
                    + "?mode=memory&cache=shared";
        }
        return "jdbc:sqlite:" + Path.of(profile.database()).toAbsolutePath();
    }

    @Override
    public java.util.Properties connectionProperties(ConnectionProfile profile, char[] password) {
        java.util.Properties props = DatabasePlugin.super.connectionProperties(profile, null);
        props.remove("user");
        if (profile.readOnly()) {
            // SQLite accetta la sola lettura solo all'apertura del file.
            props.setProperty("open_mode", "1");
        }
        return props;
    }

    @Override
    public void onConnect(Connection connection, ConnectionProfile profile) throws SQLException {
        // Il driver apre anche un file di testo: accedere al catalogo fa verificare il file a SQLite.
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT 1 FROM main.sqlite_schema LIMIT 1");
        }
        Collation.create(connection, DATA_COMPARE_COLLATION, new Collation() {
            @Override
            protected int xCompare(String left, String right) {
                return left.compareTo(right);
            }
        });
    }

    /** L'ordine del testo nel merge del client, anche se la colonna usa NOCASE o il file è in UTF-16. */
    @Override
    public String dataCompareOrderKey(String column) {
        return quoteIdentifier(column) + " COLLATE " + DATA_COMPARE_COLLATION;
    }

    @Override
    public boolean usesSchemas() {
        return false;
    }

    /**
     * Una chiave primaria può contenere NULL e ripetersi. Una colonna INTEGER che è un alias di rowid
     * fa eccezione anche se il catalogo la dice nullable: non ha un indice di origine «pk».
     */
    @Override
    public boolean keysetNonNull(Connection connection, MetaNode table, List<ColumnDef> key) throws SQLException {
        if (key.stream().noneMatch(ColumnDef::nullable)) {
            return true;
        }
        if (key.size() != 1 || !key.getFirst().typeName().equalsIgnoreCase("INTEGER")) {
            return false;
        }
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT 1 FROM pragma_index_list(?, ?) WHERE origin = 'pk'")) {
            ps.setString(1, table.name());
            String schema = table.schema();
            ps.setString(2, schema == null || schema.isEmpty() ? null : schema);
            try (ResultSet rs = ps.executeQuery()) {
                return !rs.next();
            }
        }
    }

    @Override
    public List<ObjectFolder> extraFolders() {
        // Lo schema passato come parametro è sempre null in SQLite: la query lo ignora.
        return List.of(new ObjectFolder(MetaKind.TRIGGER, DbText.TRIGGERS.text(),
                "SELECT name, tbl_name FROM sqlite_master WHERE type = 'trigger' AND (? IS NULL OR 1 = 1) ORDER BY name"));
    }

    /**
     * Come il predefinito, con i tipi JDBC ricavati dal tipo dichiarato ({@link #declaredType}) e le chiavi esterne
     * lette da {@link SqliteCatalog}, uguali a quelle dello schema intero. Il
     * valore della chiave è automatico quando SQLite la usa come rowid.
     */
    @Override
    public TableInfo tableInfo(Connection connection, MetaNode table) throws SQLException {
        TableInfo info = JdbcMetadata.tableInfo(connection, table, indexes(connection, table),
                SqliteCatalog.foreignKeys(connection, table));
        info = new TableInfo(info.table(), info.columns().stream().map(this::driverColumn).toList(),
                info.primaryKey(), info.foreignKeys(), info.indexes(), info.comment(), info.binaryTextOrder(),
                info.primaryKeyName());
        String rowid = SqliteCatalog.rowidAlias(connection, table);
        return withDeclaredTypes(info, c -> c.name().equals(rowid));
    }

    /**
     * Come il predefinito, con i tipi JDBC ricavati dal tipo dichiarato. Le
     * colonne e le chiavi di tutte le tabelle si leggono con tre query
     * ({@link SqliteCatalog}): il driver, una tabella alla volta, impiega
     * circa 3 ms per tabella, e con una sola chiamata a {@code getColumns}
     * oltre qualche centinaio di colonne fallisce («too many terms in compound
     * SELECT»).
     */
    @Override
    public List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            java.util.function.Consumer<List<MetaNode>> onNames) throws SQLException {
        List<MetaNode> tables = JdbcMetadata.tablesAndViews(connection.getMetaData(), catalog, schema);
        onNames.accept(java.util.Collections.unmodifiableList(tables));
        SqliteCatalog c = SqliteCatalog.read(connection, tables, schema);
        return JdbcMetadata.assemble(tables, c.columns, c.primaryKeys, c.foreignKeys).stream()
                .map(t -> withDeclaredTypes(t, ColumnDef::autoIncrement)).toList();
    }

    @Override
    public List<TableInfo> schemaModelForAnalysis(Connection connection, String catalog, String schema)
            throws SQLException {
        List<TableInfo> tables = schemaModel(connection, catalog, schema);
        Map<String, List<IndexDef>> indexes = SqliteCatalog.indexes(connection,
                tables.stream().map(t -> t.table().name()).collect(Collectors.toSet()));
        return tables.stream().map(t -> new TableInfo(t.table(), t.columns(), t.primaryKey(), t.foreignKeys(),
                indexes.getOrDefault(t.table().name(), List.of()), t.comment(), t.binaryTextOrder(),
                t.primaryKeyName())).toList();
    }

    /**
     * Gli indici del driver con il testo di {@code sqlite_master}, che ha
     * condizione, ordine e collazioni. Un indice nato da un vincolo non ha
     * testo: è ordinario se confronta i byte e va in ordine crescente.
     */
    @Override
    public List<IndexDef> indexes(Connection connection, MetaNode table) throws SQLException {
        refreshSchema(connection);
        List<IndexDef> out = new ArrayList<>();
        try (PreparedStatement text = connection.prepareStatement(
                        "SELECT sql FROM sqlite_master WHERE type = 'index' AND name = ?");
                PreparedStatement parts = connection.prepareStatement(
                        "SELECT COUNT(*) FROM pragma_index_xinfo(?) WHERE key = 1 AND (\"desc\" = 1 OR coll <> 'BINARY')")) {
            for (IndexDef i : JdbcMetadata.indexes(connection.getMetaData(), table)) {
                String sql = first(text, i.name());
                boolean plainConstraint = sql == null && "0".equals(first(parts, i.name()));
                IndexDetail detail = indexDetail(sql, i.columns().size(), plainConstraint);
                out.add(new IndexDef(i.name(), i.unique(), i.columns(), detail, sql == null));
            }
        }
        return out;
    }

    static IndexDetail indexDetail(String sql, int columnCount, boolean plainConstraint) {
        if (sql != null) {
            return IndexDetail.parse(ID, SqlFlavor.SQLITE, sql, columnCount, "");
        }
        return plainConstraint ? new IndexDetail(ID, "", "", "") : null;
    }

    /**
     * Fa rileggere lo schema a una connessione che lo ha in memoria da prima di una modifica fatta altrove.
     * {@code PRAGMA index_list}, a cui chiede gli indici il driver, risponde da quella copia senza controllarla: di
     * una tabella appena rinominata dava un elenco vuoto. Una query sul file la controlla.
     */
    private static void refreshSchema(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.executeQuery("SELECT 1 FROM sqlite_master LIMIT 1").close();
        }
    }

    private static String first(PreparedStatement ps, String name) throws SQLException {
        ps.setString(1, name);
        try (ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private static TableInfo withDeclaredTypes(TableInfo info, Predicate<ColumnDef> automatic) {
        List<ColumnDef> columns = info.columns().stream().map(c -> new ColumnDef(c.name(), c.typeName(),
                declaredType(c.typeName(), c.jdbcType()), c.size(), c.scale(), c.nullable(), c.defaultValue(),
                automatic.test(c), c.comment(), c.ordinal(), c.generated(), c.generation())).toList();
        return new TableInfo(info.table(), columns, info.primaryKey(), info.foreignKeys(), info.indexes(),
                info.comment(), info.binaryTextOrder(), info.primaryKeyName());
    }

    /**
     * Il tipo JDBC di una colonna dal suo tipo dichiarato. Il driver xerial
     * descrive {@code DATE}, {@code DATETIME} e {@code BLOB} come
     * {@code VARCHAR}, {@code BOOLEAN} come {@code INTEGER}, {@code NUMERIC}
     * come {@code FLOAT}: per l'editor dati serve il tipo che l'utente ha
     * dichiarato, per convertire bene ciò che scrive.
     */
    static int declaredType(String typeName, int jdbcType) {
        String t = typeName == null ? "" : typeName.toUpperCase(Locale.ROOT);
        if (t.contains("INT")) {
            return jdbcType;
        }
        if (t.contains("BOOL")) {
            return Types.BOOLEAN;
        }
        if (t.startsWith("DATETIME") || t.contains("TIMESTAMP")) {
            return Types.TIMESTAMP;
        }
        if (t.startsWith("DATE")) {
            return Types.DATE;
        }
        if (t.startsWith("TIME")) {
            return Types.TIME;
        }
        if (t.contains("BLOB") || t.contains("BINARY")) {
            return Types.BLOB;
        }
        if (t.startsWith("NUMERIC") || t.startsWith("DECIMAL")) {
            return Types.NUMERIC;
        }
        if (t.startsWith("REAL") || t.startsWith("DOUBLE") || t.startsWith("FLOAT")) {
            return Types.DOUBLE;
        }
        return jdbcType;
    }

    /**
     * Un numero è un intero a 64 bit o un {@code REAL}, qualunque sia il tipo dichiarato. Un booleano è un
     * intero; date e ore sono testo.
     */
    @Override
    public boolean keepsValue(ColumnDef column, Object value) {
        return switch (value) {
            case java.math.BigDecimal d -> integer(d) || real(d);
            case java.math.BigInteger i -> i.bitLength() < Long.SIZE;
            case null, default -> true;
        };
    }

    /** Un importo intero va al driver come intero: il testo con il punto può perdere cifre. */
    @Override
    public Number importDecimal(java.math.BigDecimal value, ColumnDef column) {
        return switch (column.jdbcType()) {
            case Types.NUMERIC, Types.DECIMAL, Types.INTEGER, Types.BIGINT, Types.SMALLINT, Types.TINYINT ->
                    integer(value) ? Long.valueOf(value.longValueExact()) : value;
            default -> value;
        };
    }

    private static boolean integer(java.math.BigDecimal value) {
        java.math.BigDecimal v = value.stripTrailingZeros();
        return v.scale() <= 0 && (long) v.precision() - v.scale() <= 19 && v.toBigInteger().bitLength() < Long.SIZE;
    }

    private static boolean real(java.math.BigDecimal value) {
        double d = value.doubleValue();
        return Double.isFinite(d) && java.math.BigDecimal.valueOf(d).compareTo(value) == 0;
    }

    /** Un {@code NaN} passato come parametro diventa {@code NULL}. */
    @Override
    public boolean storesNaN() {
        return false;
    }

    /** Una colonna, con o senza tipo dichiarato, tiene valori di tipi diversi. */
    @Override
    public boolean typesValues() {
        return true;
    }

    /** SQLite tiene date e ore come testo: i valori si controllano e restano stringhe ISO. */
    @Override
    public boolean storesTemporalAsText() {
        return true;
    }

    /** Basta la chiave {@code INTEGER} di una tabella nuova: il numero lo dà il {@code rowid}. */
    @Override
    public boolean writesAutoIncrement(ColumnDef current, ColumnDef wanted, boolean onlyKey) {
        return current == null && wanted.autoIncrement() && onlyKey && wanted.typeName().equalsIgnoreCase("INTEGER");
    }

    /** SQLite non ha la parola chiave {@code DEFAULT} tra i valori. */
    @Override
    public boolean acceptsDefaultInValues() {
        return false;
    }

    @Override
    public boolean acceptsDefaultInUpdate() {
        return false;
    }

    /** {@code EXPLAIN QUERY PLAN}: SQLite non misura l'esecuzione, {@code analyze} si ignora. */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        String s = sql.strip();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).strip();
        }
        return List.of("EXPLAIN QUERY PLAN " + s);
    }

    /** Pagine del file per la dimensione di pagina. */
    @Override
    public java.util.Optional<String> databaseSizeQuery() {
        return java.util.Optional.of("SELECT page_count * page_size FROM pragma_page_count(), pragma_page_size()");
    }

    /**
     * La statistica della tabella ha {@code idx} nullo o, per {@code WITHOUT ROWID},
     * uguale al nome della tabella. Anche un indice completo conta tutte le righe.
     */
    @Override
    public java.util.OptionalLong estimateTableRows(Connection connection, MetaNode table) throws SQLException {
        String schema = table.schema() == null || table.schema().isEmpty() ? "main" : table.schema();
        String sql = """
                SELECT stat FROM %s.sqlite_stat1
                WHERE tbl = ? COLLATE NOCASE
                  AND (idx IS NULL OR idx = tbl OR idx IN (
                      SELECT name FROM pragma_index_list(?, ?) WHERE partial = 0))
                ORDER BY idx IS NOT NULL
                """.formatted(quoteIdentifier(schema));
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, table.name());
            ps.setString(2, table.name());
            ps.setString(3, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String stat = rs.getString(1);
                    if (stat != null && !stat.isBlank()) {
                        try {
                            return java.util.OptionalLong.of(Long.parseLong(stat.strip().split("\\s+")[0]));
                        } catch (NumberFormatException e) {
                            // Una statistica scritta a mano: si prova la riga successiva.
                        }
                    }
                }
            }
        } catch (SQLException e) {
            // Senza ANALYZE la tabella delle statistiche non c'è: nessuna stima.
            return java.util.OptionalLong.empty();
        }
        return java.util.OptionalLong.empty();
    }

    /**
     * Il driver xerial con setAutoCommit(false) eseguirebbe un secondo BEGIN, che fallisce.
     * Un savepoint dentro il BEGIN già riuscito lo porta invece in commit manuale senza
     * cambiare il tipo di blocco scelto dall'utente. Rilasciarlo lascia aperta la transazione.
     */
    @Override
    public void adoptTransaction(Connection connection) throws SQLException {
        connection.releaseSavepoint(connection.setSavepoint());
    }

    /**
     * SQLite annulla tutta la transazione se ferma una scrittura, o se finiscono
     * il disco o la memoria; il driver non lo dice e non espone
     * {@code sqlite3_get_autocommit}. Lo dice {@code BEGIN}: con una transazione
     * viva è rifiutato senza toccarla, altrimenti apre quella che il driver crede
     * di avere.
     */
    @Override
    public boolean reopenClosedTransaction(Connection connection) throws SQLException {
        if (connection.getAutoCommit()) {
            return false;
        }
        try (java.sql.Statement st = connection.createStatement()) {
            st.execute("BEGIN");
            return true;
        } catch (SQLException e) {
            if (e.getMessage() != null && e.getMessage().contains("within a transaction")) {
                return false;
            }
            throw e;
        }
    }

    /** In SQLite anche {@code CREATE} e {@code DROP} si annullano con il rollback. */
    @Override
    public boolean transactionalDdl() {
        return true;
    }

    /**
     * Il testo originale da {@code sqlite_master}: per una tabella anche i suoi
     * indici e trigger, nell'ordine in cui sono stati creati.
     */
    @Override
    public String ddl(Connection connection, MetaNode node) throws SQLException {
        List<String> parts = new ArrayList<>();
        switch (node.kind()) {
            case TABLE, SYSTEM_TABLE -> {
                parts.addAll(master(connection, "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?",
                        node.name()));
                parts.addAll(master(connection, "SELECT sql FROM sqlite_master WHERE type IN ('index', 'trigger') "
                        + "AND tbl_name = ? AND sql IS NOT NULL ORDER BY CASE type WHEN 'index' THEN 0 ELSE 1 END, rowid",
                        node.name()));
            }
            case VIEW -> parts.addAll(master(connection,
                    "SELECT sql FROM sqlite_master WHERE type = 'view' AND name = ?", node.name()));
            case INDEX -> parts.addAll(master(connection,
                    "SELECT sql FROM sqlite_master WHERE type = 'index' AND name = ?", node.name()));
            case TRIGGER -> parts.addAll(master(connection,
                    "SELECT sql FROM sqlite_master WHERE type = 'trigger' AND name = ?", node.name()));
            default -> {
                // Nessun altro oggetto ha un testo in sqlite_master.
            }
        }
        if (parts.isEmpty()) {
            // Una vista o un trigger esistente ha sempre il suo CREATE in sqlite_master.
            return switch (node.kind()) {
                case VIEW, TRIGGER -> DdlWriter.missingObject(node);
                default -> DdlWriter.unavailable(node);
            };
        }
        return String.join("\n\n", parts.stream().map(p -> p.strip() + ";").toList()) + "\n";
    }

    private static List<String> master(Connection connection, String sql, String name) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, name);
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

    @Override
    public List<String> commonTypes() {
        return List.of("INTEGER", "REAL", "TEXT", "BLOB", "NUMERIC", "BOOLEAN", "DATE", "DATETIME",
                "VARCHAR(255)", "DECIMAL(10,2)");
    }

    /** Toglie i commenti e ricrea i vincoli {@code UNIQUE} dai loro indici interni. */
    @Override
    public String createTableSql(TableInfo table) {
        return DdlWriter.createTable(DdlWriter.withoutComments(table), this,
                index -> index.name().toLowerCase(Locale.ROOT).startsWith("sqlite_autoindex_"));
    }

    /**
     * {@code ADD COLUMN}, che in SQLite non accetta una colonna
     * {@code NOT NULL} senza valore predefinito: in quel caso un commento.
     */
    @Override
    public String addColumnSql(MetaNode table, ColumnDef column) {
        if (!column.nullable() && (column.defaultValue() == null || column.defaultValue().isBlank())) {
            return rebuild(table, Explanation.of(SqliteNote.ADD_REQUIRED_COLUMN, column.name()));
        }
        return DatabasePlugin.super.addColumnSql(table, column);
    }

    /** SQLite non cambia il tipo di una colonna: un commento che suggerisce di ricostruire la tabella. */
    @Override
    public String alterColumnTypeSql(MetaNode table, ColumnDef column) {
        return rebuild(table, Explanation.of(SqliteNote.CHANGE_TYPE, column.name(),
                DdlWriter.typeOf(column)));
    }

    /** SQLite non cambia la nullabilità di una colonna: un commento. */
    @Override
    public String setNullableSql(MetaNode table, ColumnDef column) {
        return rebuild(table, Explanation.of(column.nullable() ? SqliteNote.MAKE_OPTIONAL
                : SqliteNote.MAKE_REQUIRED, column.name()));
    }

    /** SQLite non cambia il valore predefinito di una colonna: un commento. */
    @Override
    public String setDefaultSql(MetaNode table, ColumnDef column) {
        return rebuild(table, Explanation.of(SqliteNote.CHANGE_DEFAULT, column.name()));
    }

    /** SQLite non aggiunge una chiave primaria a una tabella esistente: un commento. */
    @Override
    public String addPrimaryKeySql(MetaNode table, List<String> columns) {
        return rebuild(table, Explanation.of(SqliteNote.ADD_PRIMARY_KEY, String.join(", ", columns)));
    }

    /** SQLite non toglie la chiave primaria: un commento. */
    @Override
    public String dropPrimaryKeySql(MetaNode table, String constraintName) {
        return rebuild(table, Explanation.of(SqliteNote.DROP_PRIMARY_KEY));
    }

    /** Una chiave esterna resta nel suo file: {@code REFERENCES main.t} è un errore di sintassi. */
    @Override
    public boolean qualifiesReferences() {
        return false;
    }

    @Override
    public boolean altersForeignKeys() {
        return false;
    }

    /** Il + unario toglie l'affinità della colonna figlia, così valgono affinità e collazione di quella puntata. */
    @Override
    public String foreignKeyComparison(String parentColumn, String childColumn) {
        return parentColumn + " = +" + childColumn;
    }

    /** Con le chiavi esterne attive, SQLite elimina le righe della tabella prima di rimuoverla. */
    @Override
    public boolean dropTableAppliesDeleteActions() {
        return true;
    }

    /** SQLite accetta {@code NULL} in una chiave primaria, se la colonna non è {@code NOT NULL}. */
    @Override
    public boolean nullablePrimaryKeys() {
        return true;
    }

    /** Con le formule delle colonne calcolate ({@link SqliteFormulas}). */
    @Override
    public List<TableInfo> comparableTables(Connection connection, List<TableInfo> tables) throws SQLException {
        return SqliteFormulas.read(connection, tables);
    }

    /** SQLite non cambia una formula: chi modifica la tabella vede la colonna come la dà il driver. */
    @Override
    public List<TableInfo> editableTables(Connection connection, List<TableInfo> tables) {
        return tables;
    }

    /** SQLite cerca la tabella puntata solo quando si scrivono le righe. */
    @Override
    public boolean referencesMissingTables() {
        return true;
    }

    /** SQLite non aggiunge chiavi esterne a una tabella esistente: un commento. */
    @Override
    public String addForeignKeySql(MetaNode table, deer.client.db.ForeignKeyDef foreignKey) {
        return rebuild(table, Explanation.of(SqliteNote.ADD_FOREIGN_KEY,
                String.join(", ", foreignKey.columns()), foreignKey.refTable()));
    }

    /** SQLite non toglie chiavi esterne: un commento. */
    @Override
    public String dropForeignKeySql(MetaNode table, deer.client.db.ForeignKeyDef foreignKey) {
        return rebuild(table, Explanation.of(SqliteNote.DROP_FOREIGN_KEY,
                String.join(", ", foreignKey.columns()), foreignKey.refTable()));
    }

    /** Il commento per ciò che {@code ALTER TABLE} di SQLite non sa fare. */
    private String rebuild(MetaNode table, Explanation what) {
        return DdlWriter.unsupported(SqliteNote.REBUILD, what, qualified(table), quoteIdentifier(table.name()));
    }

    // ---------------------------------------------------------------------
    // Editor degli oggetti e azioni del navigator

    /** I trigger da {@code sqlite_master}: il testo è il {@code CREATE TRIGGER} intero. */
    @Override
    public java.util.Optional<String> triggersQuery() {
        // Lo schema, primo parametro, è sempre null in SQLite: la query lo ignora.
        return java.util.Optional.of("SELECT name, '', '', sql FROM sqlite_master WHERE type = 'trigger' "
                + "AND (? IS NULL OR 1 = 1) AND tbl_name = ? ORDER BY name");
    }

    /** SQLite non ha {@code DROP ... CASCADE}. */
    @Override
    public boolean supportsDropCascade() {
        return false;
    }

    /** SQLite non ha {@code TRUNCATE}: {@code DELETE FROM} senza condizioni. */
    @Override
    public String truncateSql(MetaNode table) {
        return "DELETE FROM " + qualified(table) + ";";
    }

    /** SQLite rinomina solo tabelle e colonne. */
    @Override
    public String renameSql(MetaNode node, String newName) {
        return switch (node.kind()) {
            case TABLE, COLUMN -> DatabasePlugin.super.renameSql(node, newName);
            default -> DdlWriter.unsupported(SqliteNote.NO_RENAME, node.qualifiedName());
        };
    }

    /** SQLite non ha schemi da creare: un commento. */
    @Override
    public String createSchemaSql(String name) {
        return DdlWriter.unsupported(SqliteNote.NO_SCHEMAS);
    }

    @Override
    public boolean supportsSequences() {
        return false;
    }

    /** SQLite non ha sequenze: un commento. */
    @Override
    public String createSequenceSql(String schema, String name, long start, long increment) {
        return DdlWriter.unsupported(SqliteNote.NO_SEQUENCES);
    }

    /** {@code INSERT ... ON CONFLICT DO UPDATE}, da SQLite 3.24. */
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

    /** SQLite non ha {@code CREATE OR REPLACE}: toglie l'oggetto e lo ricrea. */
    @Override
    public String replaceSourceSql(MetaNode node, String source) {
        String keyword = DatabasePlugin.objectKeyword(node.kind());
        if (keyword.isEmpty()) {
            return source.strip();
        }
        return "DROP " + keyword + " IF EXISTS " + qualified(node) + ";\n" + DatabasePlugin.stripTerminator(source)
                + ";";
    }

    @Override
    public boolean replacesSourceByDrop(MetaKind kind) {
        return kind == MetaKind.VIEW;
    }

    @Override
    public SourceDefinition definitionOf(Connection connection, MetaNode node) throws SQLException {
        if (node.kind() != MetaKind.VIEW) {
            return DatabasePlugin.super.definitionOf(connection, node);
        }
        if (node.schema() != null && !node.schema().isEmpty() && !node.schema().equalsIgnoreCase("main")) {
            throw new ExplainedSQLException(Explanation.of(SqliteNote.SOURCE_MISSING_VIEW, node.qualifiedName()));
        }
        // Anche un trigger temporaneo di questa sessione sparisce quando si toglie la vista permanente.
        if (!master(connection, "SELECT sql FROM sqlite_temp_master WHERE type = 'trigger' AND tbl_name = ? COLLATE NOCASE",
                node.name()).isEmpty()) {
            throw new ExplainedSQLException(Explanation.of(SqliteNote.SOURCE_TEMP_TRIGGER, node.name()));
        }
        List<String> sql = master(connection, "SELECT sql FROM main.sqlite_master WHERE tbl_name = ? COLLATE NOCASE "
                + "AND type IN ('view', 'trigger') ORDER BY CASE type WHEN 'view' THEN 0 ELSE 1 END, rowid", node.name());
        if (sql.isEmpty()) {
            throw new ExplainedSQLException(Explanation.of(SqliteNote.SOURCE_MISSING_VIEW, node.name()));
        }
        return new SourceDefinition(sql.getFirst() + ";", sql.subList(1, sql.size()), List.of(), List.of());
    }

    @Override
    public Optional<SourceSwap> sourceSwap(MetaNode node, String source, SourceDefinition original) {
        if (!replacesSourceByDrop(node.kind())) {
            return Optional.empty();
        }
        var statements = new SqlScriptSplitter(flavor()).split(source == null ? "" : source);
        String create = statements.size() == 1 ? statements.getFirst().text() : "";
        List<String> header = new SqlLexer(flavor()).tokenize(create).stream().filter(Token::significant).limit(2)
                .map(t -> t.text().toUpperCase(Locale.ROOT)).toList();
        if (!header.equals(List.of("CREATE", "VIEW"))) {
            throw new ExplainedArgumentException(Explanation.of(SqliteNote.SOURCE_EXPECTED_VIEW, node.name()));
        }
        String drop = "DROP VIEW main." + quoteIdentifier(node.name());
        return Optional.of(new SourceSwap(drop, create, original.complete(), original, node));
    }

    /** Le funzioni tipiche del dialetto, proposte dall'autocompletamento. */
    @Override
    public java.util.Map<String, deer.client.core.Explanation> sqlFunctions() {
        return java.util.Map.ofEntries(
                java.util.Map.entry("IFNULL", SqlFunctionText.VALUE_IF_NULL.text()),
                java.util.Map.entry("GROUP_CONCAT", SqlFunctionText.CONCAT_GROUP.text()),
                java.util.Map.entry("STRFTIME", SqlFunctionText.FORMAT_DATE.text()),
                java.util.Map.entry("DATE", SqlFunctionText.DATE.text()),
                java.util.Map.entry("DATETIME", SqlFunctionText.DATE_TIME.text()),
                java.util.Map.entry("JULIANDAY", SqlFunctionText.JULIAN_DAY.text()),
                java.util.Map.entry("PRINTF", SqlFunctionText.FORMAT.text()),
                java.util.Map.entry("INSTR", SqlFunctionText.POSITION_IN_TEXT.text()),
                java.util.Map.entry("JSON_EXTRACT", SqlFunctionText.JSON_VALUE.text()),
                java.util.Map.entry("TYPEOF", SqlFunctionText.VALUE_TYPE.text()));
    }

    /**
     * {@code FLOOR} c'è solo se SQLite è compilato con le funzioni
     * matematiche: per un numero non negativo {@code CAST(... AS INTEGER)},
     * che tronca, dà lo stesso risultato ovunque.
     */
    @Override
    public String histogramBucket(String expression) {
        return "CAST(" + expression + " AS INTEGER)";
    }

    /** SQLite non ha escape: {@code 'AB' || char(13) || 'CD'}. */
    @Override
    public String controlLiteral(String text) {
        return ControlCharacters.joined(ControlCharacters.pieces(text, this::stringLiteral, "char(%d)"::formatted),
                " || ");
    }

    /**
     * SQLite non ha letterali di data né booleani: date e ore sono testo ISO,
     * i booleani 1 e 0. Un infinito si scrive come un numero oltre il massimo: {@code 'Infinity'} sarebbe un testo.
     */
    @Override
    public String valueLiteral(Object value, int jdbcType) {
        if (value instanceof Boolean b) {
            return b ? "1" : "0";
        }
        if (value instanceof Double d && d.isInfinite()) {
            return d > 0 ? "9e999" : "-9e999";
        }
        String temporal = DatabasePlugin.temporalText(value);
        return temporal != null ? stringLiteral(temporal) : DatabasePlugin.super.valueLiteral(value, jdbcType);
    }

    /** SQLite non ha commenti sugli oggetti. */
    @Override
    public java.util.Optional<String> commentSql(MetaNode node, String comment) {
        return java.util.Optional.empty();
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione scritta da altri

    @Override
    public java.util.List<String> urlPrefixes() {
        return java.util.List.of("jdbc:sqlite:");
    }

    /**
     * Lo schema degli URL ({@code sqlite://}, {@code sqlite3://}) e gli id di
     * DBeaver ({@code sqlite_jdbc}) e di DataGrip ({@code sqlite.xerial}).
     */
    @Override
    public java.util.List<String> knownNames() {
        return java.util.List.of("sqlite", "sqlite3", "sqlite_jdbc", "sqlite.xerial");
    }

    @Override
    public java.util.List<String> fileExtensions() {
        return java.util.List.of("db", "sqlite", "sqlite3", "db3");
    }

    /** La manutenzione: VACUUM, ANALYZE, REINDEX e i controlli di integrità. */
    @Override
    public deer.client.db.admin.AdminDialect admin() {
        return new SqliteAdmin(this);
    }

    @Override
    public boolean isImplicitName(String name) {
        String s = name.toLowerCase(java.util.Locale.ROOT);
        return s.equals("rowid") || s.equals("oid") || s.equals("_rowid_") || s.startsWith("sqlite_")
                || s.startsWith("pragma_");
    }

    /**
     * sqlite-jdbc 3.55.0.0 legge una riga alla volta con
     * {@code sqlite3_step} a ogni {@code next()} ({@code JDBC3ResultSet}): il
     * risultato non sta mai tutto in memoria e non c'è rete. Il fetch size non
     * cambia la lettura. Un risultato lasciato a metà tiene aperta una lettura
     * sul file finché la sessione non lo chiude.
     */
    static final deer.client.db.FetchStrategy FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.ALWAYS;
        }

        @Override
        public String toString() {
            return "FetchStrategy SQLite";
        }
    };

    /**
     * Le righe per viaggio della strategia predefinita: il driver non le usa.
     */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return FETCH;
    }

    /** Il catalogo legge le colonne senza il {@code UNION ALL} per colonna di {@code getColumns}. */
    @Override
    public Map<String, List<ColumnDef>> dataSearchColumns(DatabaseMetaData metadata, String catalog, String schema,
            List<MetaNode> tables) throws SQLException {
        return SqliteCatalog.readTableColumns(metadata.getConnection(), tables);
    }

    /** {@code UPPER} converte da sé un numero in testo: una colonna vale com'è, salvo i binari. */
    @Override
    public java.util.Optional<String> searchableText(ColumnDef column) {
        // Il catalogo riporta BLOB come VARCHAR, come fa sqlite-jdbc.
        return DatabasePlugin.binaryType(declaredType(column.typeName(), column.jdbcType()))
                ? java.util.Optional.empty()
                : java.util.Optional.of(quoteIdentifier(column.name()));
    }

    /** Il tipo dichiarato è un consiglio, tranne nelle tabelle {@code STRICT}. */
    @Override
    public boolean columnTypesBind() {
        return false;
    }

    /** SQLite non accetta i nomi delle colonne dopo una tabella derivata. */
    @Override
    public String renamedColumnsQuery(String query, java.util.List<String> names) {
        return deer.client.db.AnalysisSql.renamedWithCte(this, query, names);
    }

    /**
     * Con {@code OR FAIL}, {@code ON CONFLICT FAIL} o {@code RAISE(FAIL)} le righe scritte prima dell'errore
     * restano: {@code total_changes()} le conta. Lo tiene il driver in memoria, senza eseguire SQL.
     */
    @Override
    public java.util.OptionalLong changeCount(Connection connection) throws SQLException {
        return connection.isWrapperFor(org.sqlite.SQLiteConnection.class)
                ? java.util.OptionalLong.of(connection.unwrap(org.sqlite.SQLiteConnection.class).getDatabase()
                        .total_changes())
                : java.util.OptionalLong.empty();
    }

    @Override
    public long statementUpdateCount(Statement statement, String sql) throws SQLException {
        var cursor = new SqlLexer(flavor()).cursor(sql, 0);
        while (cursor.next()) {
            TokenType type = cursor.type();
            if (type == TokenType.WHITESPACE || type == TokenType.COMMENT || type == TokenType.SEMICOLON) {
                continue;
            }
            String verb = sql.substring(cursor.start(), cursor.end()).toUpperCase(Locale.ROOT);
            return switch (verb) {
                // Queste istruzioni lasciano nel driver il conteggio dell'ultima modifica di righe.
                case "CREATE", "ALTER", "DROP" -> 0;
                default -> DatabasePlugin.super.statementUpdateCount(statement, sql);
            };
        }
        return DatabasePlugin.super.statementUpdateCount(statement, sql);
    }

    @Override
    public java.util.Optional<String> lockTimeoutStatement(int seconds) {
        return java.util.Optional.of("PRAGMA busy_timeout = " + seconds * 1000);
    }

    @Override
    public String catalogStamp(java.sql.Connection connection, String catalog, String schema)
            throws java.sql.SQLException {
        // Conta solo il database principale: gli altri collegati si rileggono sempre.
        if (schema != null || catalog != null && !"main".equalsIgnoreCase(catalog)) {
            return "";
        }
        try (var statement = connection.createStatement();
                var rows = statement.executeQuery("pragma schema_version")) {
            return rows.next() ? rows.getString(1) : "";
        }
    }
    @Override
    public java.util.Optional<String> createIfMissing(deer.client.db.MetaNode node, String ddl) {
        return deer.client.db.IfMissing.clause(flavor(), ddl, java.util.Set.of("TABLE", "VIEW", "INDEX", "TRIGGER"));
    }

}
