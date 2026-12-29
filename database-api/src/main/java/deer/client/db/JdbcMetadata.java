package deer.client.db;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.TreeMap;

/**
 * Lettura delle informazioni strutturate di tabelle con
 * {@link DatabaseMetaData}, valida per ogni driver JDBC. I plugin la usano
 * come implementazione predefinita e ne riusano i pezzi quando il loro
 * catalogo offre una strada più rapida.
 *
 * <p>I nomi di schema e tabella passati al driver sono modelli: {@code _} vale
 * qualunque carattere. Per questo ogni riga letta si confronta con i nomi
 * esatti ({@link JdbcNames}).
 */
public final class JdbcMetadata {
    private JdbcMetadata() {}

    /** Colonne, chiave primaria, chiavi esterne, indici e commento di una tabella. */
    public static TableInfo tableInfo(Connection connection, MetaNode table) throws SQLException {
        return tableInfo(connection, table, indexes(connection.getMetaData(), table));
    }

    /** Come {@link #tableInfo(Connection, MetaNode)}, con gli indici già letti dal plugin a modo suo. */
    public static TableInfo tableInfo(Connection connection, MetaNode table, List<IndexDef> indexes)
            throws SQLException {
        return tableInfo(connection, table, indexes, foreignKeys(connection.getMetaData(), table));
    }

    /** Come {@link #tableInfo(Connection, MetaNode)}, con gli indici e le chiavi esterne già letti dal plugin. */
    public static TableInfo tableInfo(Connection connection, MetaNode table, List<IndexDef> indexes,
            List<ForeignKeyDef> foreignKeys) throws SQLException {
        DatabaseMetaData md = connection.getMetaData();
        String comment = "";
        JdbcNames owner = JdbcNames.of(md, table.catalog(), table.schema());
        try (ResultSet rs = md.getTables(table.catalog(), JdbcNames.pattern(table.schema()),
                JdbcNames.pattern(table.name()), null)) {
            while (rs.next()) {
                if (owner.matches(rs, "TABLE_CAT", "TABLE_SCHEM")
                        && table.name().equals(rs.getString("TABLE_NAME"))) {
                    comment = nullToEmpty(rs.getString("REMARKS"));
                    break;
                }
            }
        }
        Map<String, String> primaryKeyNames = new LinkedHashMap<>();
        return new TableInfo(table, columns(md, table), primaryKey(md, table, primaryKeyNames), foreignKeys, indexes,
                comment, false, primaryKeyNames.get(table.name()));
    }

    /** Le colonne di una tabella, in ordine di posizione. */
    public static List<ColumnDef> columns(DatabaseMetaData md, MetaNode table) throws SQLException {
        try (ResultSet rs = md.getColumns(table.catalog(), JdbcNames.pattern(table.schema()),
                JdbcNames.pattern(table.name()), "%")) {
            return columnsByTable(rs, JdbcNames.of(md, table.catalog(), table.schema()))
                    .getOrDefault(table.name(), List.of());
        }
    }

    /** Le colonne di ogni tabella e vista di uno schema, per tabella e in ordine di posizione. */
    public static Map<String, List<ColumnDef>> columnsOfSchema(DatabaseMetaData md, String catalog, String schema)
            throws SQLException {
        try (ResultSet rs = md.getColumns(catalog, JdbcNames.pattern(schema), "%", "%")) {
            return columnsByTable(rs, JdbcNames.of(md, catalog, schema));
        }
    }

    /**
     * Le colonne di un risultato di {@link DatabaseMetaData#getColumns}, divise
     * per tabella e ordinate per posizione.
     *
     * @param owner di chi devono essere le righe: quelle di un altro schema si saltano
     */
    static Map<String, List<ColumnDef>> columnsByTable(ResultSet rs, JdbcNames owner) throws SQLException {
        Map<String, List<ColumnDef>> out = new LinkedHashMap<>();
        while (rs.next()) {
            if (!owner.matches(rs, "TABLE_CAT", "TABLE_SCHEM")) {
                continue;
            }
            String table = rs.getString("TABLE_NAME");
            int size = rs.getInt("COLUMN_SIZE");
            int scale = rs.getInt("DECIMAL_DIGITS");
            boolean nullable = rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls;
            String def = rs.getString("COLUMN_DEF");
            String auto = optionalString(rs, "IS_AUTOINCREMENT");
            int ordinal = rs.getInt("ORDINAL_POSITION");
            // Lo standard dice YES; qualche driver dà il bit del catalogo.
            String generated = optionalString(rs, "IS_GENERATEDCOLUMN");
            out.computeIfAbsent(table, t -> new ArrayList<>()).add(new ColumnDef(rs.getString("COLUMN_NAME"),
                    rs.getString("TYPE_NAME"), rs.getInt("DATA_TYPE"), size, scale, nullable,
                    def == null ? null : def.strip(), "YES".equalsIgnoreCase(auto), rs.getString("REMARKS"),
                    ordinal, "YES".equalsIgnoreCase(generated) || "1".equals(generated)));
        }
        for (List<ColumnDef> list : out.values()) {
            list.sort((a, b) -> Integer.compare(a.ordinal(), b.ordinal()));
        }
        return out;
    }

    /** Le colonne della chiave primaria in ordine, vuota se la tabella non ne ha. */
    public static List<String> primaryKey(DatabaseMetaData md, MetaNode table) throws SQLException {
        return primaryKey(md, table, null);
    }

    private static List<String> primaryKey(DatabaseMetaData md, MetaNode table, Map<String, String> names)
            throws SQLException {
        try (ResultSet rs = md.getPrimaryKeys(table.catalog(), table.schema(), table.name())) {
            return primaryKeysByTable(rs, JdbcNames.of(md, table.catalog(), table.schema()), names)
                    .getOrDefault(table.name(), List.of());
        }
    }

    /** Le chiavi primarie di una query del catalogo già limitata a uno schema, per tabella. */
    public static Map<String, List<String>> primaryKeysByTable(ResultSet rs) throws SQLException {
        return primaryKeysByTable(rs, null, null);
    }

    /** Come sopra, con i nomi dei vincoli letti da {@code PK_NAME}. */
    public static Map<String, List<String>> primaryKeysByTable(ResultSet rs, Map<String, String> names)
            throws SQLException {
        return primaryKeysByTable(rs, null, names);
    }

    /** Le chiavi primarie di un risultato di {@link DatabaseMetaData#getPrimaryKeys}, per tabella. */
    private static Map<String, List<String>> primaryKeysByTable(ResultSet rs, JdbcNames owner,
            Map<String, String> names) throws SQLException {
        Map<String, TreeMap<Integer, String>> seq = new LinkedHashMap<>();
        while (rs.next()) {
            if (owner != null && !owner.matches(rs, "TABLE_CAT", "TABLE_SCHEM")) {
                continue;
            }
            String table = rs.getString("TABLE_NAME");
            seq.computeIfAbsent(table, t -> new TreeMap<>())
                    .put(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME"));
            if (names != null && !names.containsKey(table)) {
                String name = optionalString(rs, "PK_NAME");
                if (name != null && !name.isEmpty()) {
                    names.put(table, name);
                }
            }
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        seq.forEach((t, m) -> out.put(t, List.copyOf(m.values())));
        return out;
    }

    /** Le chiavi esterne di una tabella. */
    public static List<ForeignKeyDef> foreignKeys(DatabaseMetaData md, MetaNode table) throws SQLException {
        try (ResultSet rs = md.getImportedKeys(table.catalog(), table.schema(), table.name())) {
            return foreignKeysByTable(rs, JdbcNames.of(md, table.catalog(), table.schema()))
                    .getOrDefault(table.name(), List.of());
        }
    }

    /** Le chiavi esterne di una query del catalogo già limitata a uno schema, per tabella. */
    public static Map<String, List<ForeignKeyDef>> foreignKeysByTable(ResultSet rs) throws SQLException {
        return foreignKeysByTable(rs, null);
    }

    /**
     * Le chiavi esterne di un risultato di {@link DatabaseMetaData#getImportedKeys},
     * per tabella. Le colonne di una chiave composta si raggruppano per nome
     * del vincolo e si ordinano per {@code KEY_SEQ}; se il nome manca, una
     * chiave nuova comincia a ogni {@code KEY_SEQ} uguale a 1.
     */
    private static Map<String, List<ForeignKeyDef>> foreignKeysByTable(ResultSet rs, JdbcNames owner)
            throws SQLException {
        record Part(int seq, String column, String refColumn) {}
        final class Group {
            final String table;
            final String name;
            final String refSchema;
            final String refTable;
            final String onUpdate;
            final String onDelete;
            final List<Part> parts = new ArrayList<>();

            Group(String table, String name, String refSchema, String refTable, String onUpdate, String onDelete) {
                this.table = table;
                this.name = name;
                this.refSchema = refSchema;
                this.refTable = refTable;
                this.onUpdate = onUpdate;
                this.onDelete = onDelete;
            }
        }
        Map<String, Group> named = new LinkedHashMap<>();
        List<Group> groups = new ArrayList<>();
        Group lastUnnamed = null;
        while (rs.next()) {
            if (owner != null && !owner.matches(rs, "FKTABLE_CAT", "FKTABLE_SCHEM")) {
                continue;
            }
            String table = rs.getString("FKTABLE_NAME");
            String name = nullToEmpty(rs.getString("FK_NAME"));
            int seq = rs.getInt("KEY_SEQ");
            String refSchema = rs.getString("PKTABLE_SCHEM");
            if (refSchema == null && owner != null) {
                refSchema = otherCatalog(rs);
            }
            String refTable = rs.getString("PKTABLE_NAME");
            Part part = new Part(seq, rs.getString("FKCOLUMN_NAME"), rs.getString("PKCOLUMN_NAME"));
            String onUpdate = rule(rs.getInt("UPDATE_RULE"), rs.wasNull());
            String onDelete = rule(rs.getInt("DELETE_RULE"), rs.wasNull());
            Group g;
            if (!name.isEmpty()) {
                String key = table + "\u0000" + name;
                g = named.get(key);
                if (g == null) {
                    g = new Group(table, name, refSchema, refTable, onUpdate, onDelete);
                    named.put(key, g);
                    groups.add(g);
                }
            } else {
                boolean same = lastUnnamed != null && seq > 1 && lastUnnamed.table.equals(table)
                        && Objects.equals(lastUnnamed.refTable, refTable);
                if (same) {
                    g = lastUnnamed;
                } else {
                    g = new Group(table, "", refSchema, refTable, onUpdate, onDelete);
                    groups.add(g);
                    lastUnnamed = g;
                }
            }
            g.parts.add(part);
        }
        Map<String, List<ForeignKeyDef>> out = new LinkedHashMap<>();
        for (Group g : groups) {
            g.parts.sort((a, b) -> Integer.compare(a.seq(), b.seq()));
            out.computeIfAbsent(g.table, t -> new ArrayList<>()).add(new ForeignKeyDef(g.name,
                    g.parts.stream().map(Part::column).toList(), g.refSchema, g.refTable,
                    g.parts.stream().map(Part::refColumn).toList(), g.onUpdate, g.onDelete));
        }
        return out;
    }

    /** Il catalogo puntato, se il motore non ha schemi e non è quello della tabella che punta; altrimenti {@code null}. */
    private static String otherCatalog(ResultSet rs) throws SQLException {
        String to = rs.getString("PKTABLE_CAT");
        String from = rs.getString("FKTABLE_CAT");
        boolean other = to != null && !to.isEmpty() && from != null && !to.equalsIgnoreCase(from);
        return other && rs.getString("FKTABLE_SCHEM") == null ? to : null;
    }

    /**
     * Gli indici di una tabella, senza le statistiche. JDBC dice colonne e
     * condizione, non l'ordine, le collazioni o le colonne incluse: il resto
     * di un indice qui resta sconosciuto ({@link IndexDef#detail}).
     */
    public static List<IndexDef> indexes(DatabaseMetaData md, MetaNode table) throws SQLException {
        Map<String, TreeMap<Integer, String>> columns = new LinkedHashMap<>();
        Map<String, Boolean> unique = new LinkedHashMap<>();
        Map<String, IndexDetail> details = new LinkedHashMap<>();
        JdbcNames owner = JdbcNames.of(md, table.catalog(), table.schema());
        try (ResultSet rs = md.getIndexInfo(table.catalog(), table.schema(), table.name(), false, true)) {
            while (rs.next()) {
                if (!owner.matches(rs, "TABLE_CAT", "TABLE_SCHEM")) {
                    continue;
                }
                String name = rs.getString("INDEX_NAME");
                if (name == null || rs.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic
                        || !table.name().equals(rs.getString("TABLE_NAME"))) {
                    continue;
                }
                unique.putIfAbsent(name, !rs.getBoolean("NON_UNIQUE"));
                String column = rs.getString("COLUMN_NAME");
                columns.computeIfAbsent(name, n -> new TreeMap<>()).put(rs.getInt("ORDINAL_POSITION"),
                        column == null ? "?" : column);
                String filter = filter(rs);
                if (!filter.isEmpty()) {
                    details.put(name, new IndexDetail("", "", "", filter));
                }
            }
        } catch (java.sql.SQLFeatureNotSupportedException e) {
            // Il driver di un motore senza indici (un motore di sole query) rifiuta la domanda:
            // la tabella non ne ha.
            return List.of();
        }
        List<IndexDef> out = new ArrayList<>();
        columns.forEach((name, cols) -> out.add(new IndexDef(name, unique.get(name), List.copyOf(cols.values()),
                details.get(name))));
        return out;
    }

    /** La condizione di un indice parziale; vuota se non c'è o se il driver non ha quella colonna. */
    private static String filter(ResultSet rs) {
        try {
            return nullToEmpty(rs.getString("FILTER_CONDITION")).strip();
        } catch (SQLException e) {
            return "";
        }
    }

    /**
     * Le tabelle di uno schema, senza indici, per il diagramma ER. Le colonne
     * si leggono con una sola chiamata per lo schema. Con {@code bulkKeys} vero
     * anche chiavi primarie ed esterne si leggono con una sola chiamata,
     * passando {@code null} come tabella: lo fanno solo i driver che lo
     * permettono. Altrimenti si legge una tabella alla volta, come vuole la
     * specifica JDBC.
     */
    public static List<TableInfo> schemaModel(Connection connection, String catalog, String schema, boolean bulkKeys)
            throws SQLException {
        return tablesOnly(schemaModelWithViews(connection, catalog, schema, bulkKeys, names -> {}));
    }

    /**
     * Come {@link #schemaModel(Connection, String, String, boolean)}, con dopo
     * le tabelle anche le viste, senza chiavi. Il driver le dà già nelle stesse
     * letture: qui non si buttano. {@code onNames} riceve tabelle e viste
     * appena la prima lettura è finita, prima di colonne e chiavi.
     */
    public static List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            boolean bulkKeys, Consumer<List<MetaNode>> onNames) throws SQLException {
        DatabaseMetaData md = connection.getMetaData();
        List<MetaNode> tables = tablesAndViews(md, catalog, schema);
        onNames.accept(Collections.unmodifiableList(tables));
        Map<String, List<ColumnDef>> columns = columnsOfSchema(md, catalog, schema);
        SchemaKeys keys;
        if (bulkKeys) {
            keys = keysOfSchema(md, catalog, schema);
        } else {
            keys = keysByTable(md, tables);
        }
        return assemble(tables, columns, keys);
    }

    /** Le chiavi primarie ed esterne di uno schema, per nome di tabella. */
    public record SchemaKeys(Map<String, List<String>> primaryKeys, Map<String, List<ForeignKeyDef>> foreignKeys,
            Map<String, String> primaryKeyNames) {
        public SchemaKeys(Map<String, List<String>> primaryKeys, Map<String, List<ForeignKeyDef>> foreignKeys) {
            this(primaryKeys, foreignKeys, Map.of());
        }
    }

    /** Chi legge le chiavi di uno schema intero con le query del catalogo del suo motore. */
    @FunctionalInterface
    public interface SchemaKeysReader {
        /**
         * Le chiavi di tutte le tabelle dello schema.
         *
         * @return le chiavi, o {@code null} se per questo catalogo e schema la
         *     lettura in blocco non si può fare
         * @throws SQLException se il catalogo rifiuta la query: chi chiama
         *     ripiega sulla lettura per tabella
         */
        SchemaKeys read(Connection connection, String catalog, String schema) throws SQLException;
    }

    /** Chi legge le colonne di uno schema intero con una query del catalogo del suo motore. */
    @FunctionalInterface
    public interface SchemaColumnsReader {
        /**
         * Le colonne di ogni tabella dello schema, in ordine, uguali a quelle di {@link #columnsByTable}.
         *
         * @return le colonne, o {@code null} se le deve leggere il driver
         * @throws SQLException se il catalogo rifiuta la query: chi chiama ripiega sul driver
         */
        Map<String, List<ColumnDef>> read(Connection connection, String catalog, String schema) throws SQLException;
    }

    /**
     * Le tabelle di uno schema, senza indici, con le chiavi lette in blocco
     * da {@code bulkKeys}: per i motori il cui driver vuole una tabella alla
     * volta ma il cui catalogo si interroga per schema. Se la lettura in
     * blocco non si può fare o fallisce (un server vecchio, un utente che non
     * vede il catalogo), le chiavi si leggono una tabella alla volta come in
     * {@link #schemaModel(Connection, String, String, boolean)}: il risultato
     * deve essere lo stesso.
     */
    public static List<TableInfo> schemaModel(Connection connection, String catalog, String schema,
            SchemaKeysReader bulkKeys) throws SQLException {
        return tablesOnly(schemaModelWithViews(connection, catalog, schema, bulkKeys, names -> {}));
    }

    /**
     * Come {@link #schemaModel(Connection, String, String, SchemaKeysReader)}, con dopo le tabelle anche le viste, e
     * con i nomi appena letti a {@code onNames}.
     */
    public static List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            SchemaKeysReader bulkKeys, Consumer<List<MetaNode>> onNames) throws SQLException {
        return schemaModelWithViews(connection, catalog, schema, (c, cat, sch) -> null, bulkKeys, onNames);
    }

    /** Come sopra, con le colonne da {@code bulkColumns}: per i motori il cui {@code getColumns} è lento. */
    public static List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            SchemaColumnsReader bulkColumns, SchemaKeysReader bulkKeys, Consumer<List<MetaNode>> onNames)
            throws SQLException {
        DatabaseMetaData md = connection.getMetaData();
        List<MetaNode> tables = tablesAndViews(md, catalog, schema);
        onNames.accept(Collections.unmodifiableList(tables));
        Map<String, List<ColumnDef>> columns;
        try {
            columns = bulkColumns.read(connection, catalog, schema);
        } catch (SQLException e) {
            columns = null;
        }
        if (columns == null) {
            columns = columnsOfSchema(md, catalog, schema);
        }
        SchemaKeys keys;
        try {
            keys = bulkKeys.read(connection, catalog, schema);
        } catch (SQLException e) {
            keys = null;
        }
        if (keys == null) {
            keys = keysByTable(md, tables);
        }
        return assemble(tables, columns, keys);
    }

    /** Le chiavi di uno schema con due chiamate JDBC in tutto, per i driver che accettano una tabella {@code null}. */
    public static SchemaKeys keysOfSchema(DatabaseMetaData md, String catalog, String schema) throws SQLException {
        Map<String, List<String>> pks;
        Map<String, List<ForeignKeyDef>> fks;
        Map<String, String> names = new LinkedHashMap<>();
        JdbcNames owner = JdbcNames.of(md, catalog, schema);
        try (ResultSet rs = md.getPrimaryKeys(catalog, schema, null)) {
            pks = primaryKeysByTable(rs, owner, names);
        }
        try (ResultSet rs = md.getImportedKeys(catalog, schema, null)) {
            fks = foreignKeysByTable(rs, owner);
        }
        return new SchemaKeys(pks, fks, names);
    }

    /** Le chiavi di ogni tabella con due chiamate JDBC a testa, come vuole la specifica; le viste non ne hanno. */
    public static SchemaKeys keysByTable(DatabaseMetaData md, List<MetaNode> tables) throws SQLException {
        Map<String, List<String>> pks = new LinkedHashMap<>();
        Map<String, List<ForeignKeyDef>> fks = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        for (MetaNode t : tables) {
            if (t.kind() != MetaKind.TABLE) {
                continue;
            }
            pks.put(t.name(), primaryKey(md, t, names));
            fks.put(t.name(), foreignKeys(md, t));
        }
        return new SchemaKeys(pks, fks, names);
    }

    /**
     * Le chiavi di uno schema con due query del catalogo. Le query danno le
     * stesse colonne dei risultati JDBC, con gli stessi nomi, così le righe si
     * leggono allo stesso modo:
     *
     * <ul>
     *   <li>chiavi primarie: {@code TABLE_NAME}, {@code COLUMN_NAME}, {@code KEY_SEQ} e, se si sa,
     *       {@code PK_NAME};</li>
     *   <li>chiavi esterne: {@code FKTABLE_NAME}, {@code FK_NAME}, {@code KEY_SEQ},
     *       {@code PKTABLE_SCHEM}, {@code PKTABLE_NAME}, {@code FKCOLUMN_NAME},
     *       {@code PKCOLUMN_NAME}, {@code UPDATE_RULE} e {@code DELETE_RULE} con i
     *       numeri di {@link DatabaseMetaData}, nell'ordine in cui il driver
     *       le dà per una tabella.</li>
     * </ul>
     *
     * @param parameters i valori dei segnaposto, gli stessi per le due query
     */
    public static SchemaKeys keysFromQueries(Connection connection, String primaryKeysSql, String foreignKeysSql,
            String... parameters) throws SQLException {
        Map<String, List<String>> pks;
        Map<String, List<ForeignKeyDef>> fks;
        Map<String, String> names = new LinkedHashMap<>();
        try (java.sql.PreparedStatement ps = connection.prepareStatement(primaryKeysSql)) {
            for (int i = 0; i < parameters.length; i++) {
                ps.setString(i + 1, parameters[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                pks = primaryKeysByTable(rs, names);
            }
        }
        try (java.sql.PreparedStatement ps = connection.prepareStatement(foreignKeysSql)) {
            for (int i = 0; i < parameters.length; i++) {
                ps.setString(i + 1, parameters[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                fks = foreignKeysByTable(rs);
            }
        }
        return new SchemaKeys(pks, fks, names);
    }

    /**
     * Le tabelle vere di uno schema: niente viste, niente tabelle di sistema.
     * Il dettaglio del nodo è il commento della tabella.
     */
    public static List<MetaNode> tables(DatabaseMetaData md, String catalog, String schema) throws SQLException {
        return tablesAndViews(md, catalog, schema).stream().filter(t -> t.kind() == MetaKind.TABLE).toList();
    }

    /**
     * Le tabelle di {@link #tables}, e dopo le viste e le viste materializzate,
     * senza quelle di sistema: tutto ciò che una query può leggere per nome.
     */
    public static List<MetaNode> tablesAndViews(DatabaseMetaData md, String catalog, String schema)
            throws SQLException {
        return tablesAndViews(md, catalog, schema, "%");
    }

    /**
     * Il nodo di una tabella o vista di cui si sa solo il nome, con il tipo che
     * ha in {@link #tablesAndViews}; lo stesso nodo se il catalogo non la trova.
     */
    public static MetaNode withCatalogKind(DatabaseMetaData md, MetaNode table) throws SQLException {
        for (MetaNode t : tablesAndViews(md, table.catalog(), table.schema(), JdbcNames.pattern(table.name()))) {
            if (t.name().equals(table.name())) {
                return new MetaNode(t.kind(), table.name(), table.catalog(), table.schema(), table.table(),
                        table.folderOf(), table.detail(), table.leaf());
            }
        }
        return table;
    }

    private static List<MetaNode> tablesAndViews(DatabaseMetaData md, String catalog, String schema, String pattern)
            throws SQLException {
        List<MetaNode> out = new ArrayList<>();
        List<MetaNode> views = new ArrayList<>();
        Set<String> names = new HashSet<>();
        JdbcNames owner = JdbcNames.of(md, catalog, schema);
        try (ResultSet rs = md.getTables(catalog, JdbcNames.pattern(schema), pattern, null)) {
            while (rs.next()) {
                if (!owner.matches(rs, "TABLE_CAT", "TABLE_SCHEM")) {
                    continue;
                }
                String type = nullToEmpty(rs.getString("TABLE_TYPE")).toUpperCase(Locale.ROOT);
                if (type.contains("SYSTEM")) {
                    continue;
                }
                String name = rs.getString("TABLE_NAME");
                if (type.contains("TABLE")) {
                    names.add(name);
                    out.add(new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null,
                            nullToEmpty(rs.getString("REMARKS")), false));
                } else if (type.contains("VIEW")) {
                    views.add(new MetaNode(type.contains("MATERIALIZED") ? MetaKind.MATERIALIZED_VIEW : MetaKind.VIEW,
                            name, catalog, schema, null, null, nullToEmpty(rs.getString("REMARKS")), false));
                }
            }
        }
        // Una vista materializzata può comparire anche come la tabella che la contiene.
        for (MetaNode v : views) {
            if (names.add(v.name())) {
                out.add(v);
            }
        }
        return out;
    }

    /** Un modello senza le viste; la stessa lista se non ne ha. */
    public static List<TableInfo> tablesOnly(List<TableInfo> model) {
        return model.stream().allMatch(t -> t.table().kind() == MetaKind.TABLE) ? model
                : model.stream().filter(t -> t.table().kind() == MetaKind.TABLE).toList();
    }

    /** Mette insieme le parti lette per schema, una {@link TableInfo} senza indici per tabella. */
    public static List<TableInfo> assemble(List<MetaNode> tables, Map<String, List<ColumnDef>> columns,
            Map<String, List<String>> primaryKeys, Map<String, List<ForeignKeyDef>> foreignKeys) {
        return assemble(tables, columns, new SchemaKeys(primaryKeys, foreignKeys));
    }

    private static List<TableInfo> assemble(List<MetaNode> tables, Map<String, List<ColumnDef>> columns,
            SchemaKeys keys) {
        List<TableInfo> out = new ArrayList<>(tables.size());
        for (MetaNode t : tables) {
            out.add(new TableInfo(t, columns.getOrDefault(t.name(), List.of()),
                    keys.primaryKeys().getOrDefault(t.name(), List.of()),
                    keys.foreignKeys().getOrDefault(t.name(), List.of()), List.of(), t.detail(), false,
                    keys.primaryKeyNames().get(t.name())));
        }
        return Collections.unmodifiableList(out);
    }

    /** La regola di una chiave esterna come si scrive in SQL. */
    public static String rule(int jdbcRule, boolean missing) {
        if (missing) {
            return "NO ACTION";
        }
        return switch (jdbcRule) {
            case DatabaseMetaData.importedKeyCascade -> "CASCADE";
            case DatabaseMetaData.importedKeySetNull -> "SET NULL";
            case DatabaseMetaData.importedKeySetDefault -> "SET DEFAULT";
            case DatabaseMetaData.importedKeyRestrict -> "RESTRICT";
            default -> "NO ACTION";
        };
    }

    private static String optionalString(ResultSet rs, String column) {
        try {
            return rs.getString(column);
        } catch (SQLException e) {
            // Colonna JDBC 4 che alcuni driver non hanno.
            return null;
        }
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
