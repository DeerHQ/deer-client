package deer.client.driver.sqlite;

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
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.TableInfo;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** SQLite: un database è un file, senza schemi e senza credenziali. */
public final class SqlitePlugin implements DatabasePlugin {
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
     * Il driver xerial dà come dimensione di un {@code DECIMAL(p,s)} la somma
     * {@code p + s}: la precisione vera si ricava togliendo la scala.
     */
    @Override
    public java.util.Optional<deer.client.db.LogicalType> logicalTypeOf(ColumnDef column) {
        if ((column.jdbcType() == Types.DECIMAL || column.jdbcType() == Types.NUMERIC) && column.scale() > 0
                && column.size() > column.scale() && column.size() < 1_000_000) {
            return java.util.Optional.of(deer.client.db.LogicalType.decimal(column.size() - column.scale(),
                    column.scale()));
        }
        return DatabasePlugin.super.logicalTypeOf(column);
    }

    /** Il driver dà una dimensione solo se è scritta nel tipo dichiarato, qualunque sia; con la scala, è la somma. */
    @Override
    public String shownType(ColumnDef column) {
        if (column.typeName().contains("(") || column.size() <= 0 || column.size() >= 1_000_000) {
            return column.typeName();
        }
        return column.typeName() + (column.scale() > 0 && column.size() > column.scale()
                ? "(" + (column.size() - column.scale()) + "," + column.scale() + ")" : "(" + column.size() + ")");
    }

    @Override
    public boolean startupDmlInTransaction() {
        return true;
    }

    @Override
    public String id() {
        return "sqlite";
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
    public SqlFlavor flavor() {
        return SqlFlavor.SQLITE;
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
    public boolean usesSchemas() {
        return false;
    }

    @Override
    public List<ObjectFolder> extraFolders() {
        // Lo schema passato come parametro è sempre null in SQLite: la query lo ignora.
        return List.of(new ObjectFolder(MetaKind.TRIGGER, DbText.TRIGGERS.text(),
                "SELECT name, tbl_name FROM sqlite_master WHERE type = 'trigger' AND (? IS NULL OR 1 = 1) ORDER BY name"));
    }

    /** Come il predefinito, con i tipi JDBC ricavati dal tipo dichiarato: vedi {@link #declaredType}. */
    @Override
    public TableInfo tableInfo(Connection connection, MetaNode table) throws SQLException {
        return withDeclaredTypes(withReferencedKeys(connection, DatabasePlugin.super.tableInfo(connection, table)));
    }

    /**
     * Per una chiave composta scritta {@code REFERENCES t}, senza colonne, il driver ripete la prima colonna della
     * chiave di {@code t}: qui ci sono tutte, come le intende SQLite.
     */
    private static TableInfo withReferencedKeys(Connection connection, TableInfo info) throws SQLException {
        List<ForeignKeyDef> keys = new ArrayList<>();
        for (ForeignKeyDef fk : info.foreignKeys()) {
            List<String> referenced = fk.refColumns();
            if (referenced.size() > 1 && referenced.stream().distinct().count() == 1) {
                List<String> primary = new ArrayList<>();
                try (PreparedStatement ps = connection.prepareStatement(
                        "SELECT name FROM pragma_table_info(?) WHERE pk > 0 ORDER BY pk")) {
                    ps.setString(1, fk.refTable());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            primary.add(rs.getString(1));
                        }
                    }
                }
                referenced = primary.size() == referenced.size() ? primary : referenced;
            }
            keys.add(new ForeignKeyDef(fk.name(), fk.columns(), fk.refSchema(), fk.refTable(), referenced,
                    fk.onUpdate(), fk.onDelete()));
        }
        return new TableInfo(info.table(), info.columns(), info.primaryKey(), keys, info.indexes(), info.comment());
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
                .map(SqlitePlugin::withDeclaredTypes).toList();
    }

    /**
     * Gli indici del driver con il testo di {@code sqlite_master}, che ha
     * condizione, ordine e collazioni. Un indice nato da un vincolo non ha
     * testo: è ordinario se confronta i byte e va in ordine crescente.
     */
    @Override
    public List<IndexDef> indexes(Connection connection, MetaNode table) throws SQLException {
        List<IndexDef> out = new ArrayList<>();
        try (PreparedStatement text = connection.prepareStatement(
                        "SELECT sql FROM sqlite_master WHERE type = 'index' AND name = ?");
                PreparedStatement parts = connection.prepareStatement(
                        "SELECT COUNT(*) FROM pragma_index_xinfo(?) WHERE key = 1 AND (\"desc\" = 1 OR coll <> 'BINARY')")) {
            for (IndexDef i : JdbcMetadata.indexes(connection.getMetaData(), table)) {
                String sql = first(text, i.name());
                IndexDetail detail = sql != null
                        ? IndexDetail.parse(id(), flavor(), sql, i.columns().size(), "")
                        : "0".equals(first(parts, i.name())) ? new IndexDetail(id(), "", "", "") : null;
                out.add(new IndexDef(i.name(), i.unique(), i.columns(), detail));
            }
        }
        return out;
    }

    private static String first(PreparedStatement ps, String name) throws SQLException {
        ps.setString(1, name);
        try (ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private static TableInfo withDeclaredTypes(TableInfo info) {
        List<ColumnDef> columns = info.columns().stream().map(c -> new ColumnDef(c.name(), c.typeName(),
                declaredType(c.typeName(), c.jdbcType()), c.size(), c.scale(), c.nullable(), c.defaultValue(),
                c.autoIncrement(), c.comment(), c.ordinal(), c.generated(), c.generation())).toList();
        return new TableInfo(info.table(), columns, info.primaryKey(), info.foreignKeys(), info.indexes(),
                info.comment());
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

    private static boolean integer(java.math.BigDecimal value) {
        java.math.BigDecimal v = value.stripTrailingZeros();
        return v.scale() <= 0 && v.precision() - v.scale() <= 19 && v.toBigInteger().bitLength() < Long.SIZE;
    }

    private static boolean real(java.math.BigDecimal value) {
        double d = value.doubleValue();
        return Double.isFinite(d) && java.math.BigDecimal.valueOf(d).compareTo(value) == 0;
    }

    /** SQLite tiene date e ore come testo: i valori si controllano e restano stringhe ISO. */
    @Override
    public boolean storesTemporalAsText() {
        return true;
    }

    /**
     * Come il predefinito, più la chiave primaria {@code INTEGER} di una sola
     * colonna: è il {@code rowid}, che SQLite assegna anche senza
     * {@code AUTOINCREMENT}. Con {@code INT} non succede.
     */
    @Override
    public boolean filledByDatabase(TableInfo table, ColumnDef column) {
        return DatabasePlugin.super.filledByDatabase(table, column)
                || table.primaryKey().equals(List.of(column.name())) && column.typeName().equalsIgnoreCase("INTEGER");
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
     * Le righe da {@code sqlite_stat1}, che esiste solo dopo {@code ANALYZE}:
     * il primo numero della statistica è il numero di righe della tabella.
     */
    @Override
    public java.util.OptionalLong estimateTableRows(Connection connection, MetaNode table) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT stat FROM sqlite_stat1 WHERE tbl = ? COLLATE NOCASE")) {
            ps.setString(1, table.name());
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
            return DdlWriter.unavailable(node);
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

    /** SQLite non ha {@code COMMENT ON}: i commenti si tolgono. */
    @Override
    public String createTableSql(TableInfo table) {
        return DdlWriter.createTable(DdlWriter.withoutComments(table), this);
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
    public String mergeSql(MetaNode table, List<String> columns, List<String> key, List<String> values) {
        return onConflictUpsertSql(table, columns, key, values);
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
     * i booleani 1 e 0.
     */
    @Override
    public String valueLiteral(Object value, int jdbcType) {
        if (value instanceof Boolean b) {
            return b ? "1" : "0";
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

    /** {@code UPPER} converte da sé un numero in testo: una colonna vale com'è, salvo i binari. */
    @Override
    public java.util.Optional<String> searchableText(ColumnDef column) {
        return DatabasePlugin.binaryType(column.jdbcType()) ? java.util.Optional.empty()
                : java.util.Optional.of(quoteIdentifier(column.name()));
    }

    /** SQLite non accetta i nomi delle colonne dopo una tabella derivata. */
    @Override
    public String renamedColumnsQuery(String query, java.util.List<String> names) {
        return deer.client.db.AnalysisSql.renamedWithCte(this, query, names);
    }
}
