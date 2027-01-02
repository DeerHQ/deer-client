package deer.client.driver.sqlserver;

import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.DdlWriter;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Il {@code CREATE TABLE} di una tabella di SQL Server. Il driver dà il tipo senza {@code (max)},
 * senza la precisione delle ore, senza la formula di una colonna calcolata e senza i due numeri di
 * {@code IDENTITY}: qui si leggono dalle viste {@code sys}. Ciò che non si sa scrivere sta in un commento.
 */
final class SqlServerTables {
    private SqlServerTables() {}

    /**
     * Il tipo di una colonna con la dimensione, solo dove SQL Server la accetta. Una scala 0 di un'ora
     * vuol dire «non detta»: il DDL di una tabella che c'è la legge da {@code sys.columns}.
     */
    static String typeOf(ColumnDef c) {
        String type = c.typeName();
        int hole = type.indexOf("()");
        // Una quadra c'è solo nei tipi scritti qui sotto, già interi: un nome tra quadre può contenere «()».
        if (type.contains("[") || hole < 0 && type.contains("(")) {
            return type;
        }
        int space = type.indexOf(' ');
        int end = hole >= 0 ? hole : space < 0 ? type.length() : space;
        String size = switch (type.substring(0, end).toLowerCase(Locale.ROOT)) {
            case "char", "binary", "nchar" -> c.size() <= 0 ? "" : "(" + c.size() + ")";
            case "varchar", "varbinary" -> length(c.size(), 8000);
            case "nvarchar" -> length(c.size(), 4000);
            case "decimal", "numeric" -> c.size() <= 0 || c.size() > 38 ? ""
                    : "(" + c.size() + (c.scale() > 0 ? "," + c.scale() : "") + ")";
            case "time", "datetime2", "datetimeoffset" -> c.scale() <= 0 || c.scale() >= 7 ? ""
                    : "(" + c.scale() + ")";
            default -> "";
        };
        return type.substring(0, end) + size + type.substring(hole >= 0 ? hole + 2 : end);
    }

    private static String length(int size, int limit) {
        return size <= 0 ? "" : size > limit ? "(max)" : "(" + size + ")";
    }

    /** La definizione di una colonna: nome, tipo o formula, {@code DEFAULT} e {@code NOT NULL}. */
    static String definition(ColumnDef c, DatabasePlugin plugin) {
        if (c.generated() && !c.generation().isEmpty()) {
            return plugin.quoteIdentifier(c.name()) + " " + c.generation();
        }
        return DdlWriter.columnDefinition(new ColumnDef(c.name(), typeOf(c), c.jdbcType(), 0, 0, c.nullable(),
                c.defaultValue(), c.autoIncrement(), c.comment(), c.ordinal()), plugin);
    }

    /** Il DDL della tabella, con le colonne come le descrive {@code sys.columns}. */
    static String ddl(SqlServerPlugin plugin, Connection connection, MetaNode table) throws SQLException {
        String database = table.catalog() == null || table.catalog().isEmpty() ? ""
                : plugin.quoteIdentifier(table.catalog()) + ".";
        String object = database + (table.schema() == null || table.schema().isEmpty()
                ? database.isEmpty() ? "" : "." : plugin.quoteIdentifier(table.schema()) + ".")
                + plugin.quoteIdentifier(table.name());
        TableInfo info = plugin.tableInfo(connection, table);
        List<String> left = new ArrayList<>();
        Map<String, Written> written = columns(plugin, connection, database + "sys", object, left);
        SqlServerSpecialIndexes.Extra extra = SqlServerSpecialIndexes.read(plugin, connection, table,
                database + "sys", object);
        List<ColumnDef> all = info.columns().stream().map(c -> {
            Written w = written.get(c.name());
            return w == null ? c : new ColumnDef(c.name(), w.typeFor(c), c.jdbcType(), 0, 0, c.nullable(),
                    w.formula().isEmpty() ? c.defaultValue() : null, c.autoIncrement(), c.comment(), c.ordinal(),
                    !w.formula().isEmpty(), w.formula());
        }).toList();
        List<ColumnDef> columns = all;
        List<String> checks = new ArrayList<>();
        tableProperties(connection, database + "sys", object, left, checks);
        SqlServerMemoryDdl.Parts memory = SqlServerMemoryDdl.read(plugin, connection, database + "sys", object);
        if (memory != null) {
            left.remove("MEMORY_OPTIMIZED");
            String body = SqlServerMemoryDdl.close(plugin.createTableSql(new TableInfo(info.table(), columns,
                    List.of(), info.foreignKeys(), List.of(), info.comment()),
                    java.util.stream.Stream.concat(memory.lines().stream(), checks.stream()).toList()), memory.with());
            return left.isEmpty() ? body : DdlWriter.notRebuilt(table, left) + body;
        }
        Map<String, String> keys = keys(plugin, connection, database + "sys", object);
        String ledger = SqlServerLedger.clause(connection, database + "sys", object);
        if (ledger != null) {
            columns = columns.stream().filter(c -> !SqlServerLedger.ledgerColumn(c.name())).toList();
            left.removeIf(x -> x.equals("SYSTEM_VERSIONING") || x.contains("ledger_") && x.endsWith("GENERATED ALWAYS"));
        }
        List<String> constraints = new ArrayList<>(keys.values());
        constraints.addAll(checks);
        String versioning = ledger == null ? temporal(plugin, connection, database + "sys", object, constraints) : null;
        if (versioning != null) {
            left.remove("SYSTEM_VERSIONING");
        }
        String create = plugin.createTableSql(new TableInfo(info.table(), columns,
                keys.isEmpty() ? info.primaryKey() : List.of(), info.foreignKeys(),
                info.indexes().stream().filter(i -> !keys.containsKey(i.name()) && !extra.names().contains(i.name()))
                        .toList(), info.comment()),
                constraints);
        if (ledger != null || versioning != null) {
            create = SqlServerMemoryDdl.close(create, "WITH (" + (ledger != null ? ledger : versioning) + ")");
        }
        String script = extra.before() + (left.isEmpty() ? create : DdlWriter.notRebuilt(table, left) + create);
        return extra.after().isEmpty() ? script : script.stripTrailing() + "\n" + extra.after();
    }

    /**
     * Come si scrive una colonna.
     *
     * @param type il tipo intero, con {@code COLLATE} e {@code IDENTITY}
     * @param formula {@code AS (…)} di una colonna calcolata, vuota per le altre
     * @param constraint {@code CONSTRAINT nome} del valore predefinito, vuoto se il nome l'ha scelto il server
     */
    private record Written(String type, String formula, String constraint) {
        /** Il tipo seguito dal nome del vincolo {@code DEFAULT}, che nella definizione viene subito dopo. */
        String typeFor(ColumnDef c) {
            return constraint.isEmpty() || c.defaultValue() == null || c.defaultValue().isBlank() ? type
                    : type + " " + constraint;
        }
    }

    /**
     * La chiave primaria e i vincoli {@code UNIQUE}, per nome: con {@code CLUSTERED} o {@code NONCLUSTERED} e la
     * direzione delle colonne, che cambiano l'ordine delle righe e i piani. Un nome dato dal server non
     * si scrive, così il DDL si riesegue accanto alla tabella d'origine. Un vincolo {@code UNIQUE} non è un indice
     * univoco: si toglie con {@code DROP CONSTRAINT}.
     */
    private static Map<String, String> keys(SqlServerPlugin plugin, Connection connection, String sys, String object)
            throws SQLException {
        String sql = "SELECT k.name, k.type, k.is_system_named, i.type, i.ignore_dup_key, c.name, "
                + "ic.is_descending_key FROM " + sys + ".key_constraints k "
                + "JOIN " + sys + ".indexes i ON i.object_id = k.parent_object_id AND i.index_id = k.unique_index_id "
                + "JOIN " + sys + ".index_columns ic ON ic.object_id = i.object_id AND ic.index_id = i.index_id "
                + "AND ic.key_ordinal > 0 "
                + "JOIN " + sys + ".columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id "
                + "WHERE k.parent_object_id = OBJECT_ID(?) ORDER BY k.type, k.name, ic.key_ordinal";
        Map<String, String> heads = new LinkedHashMap<>();
        Map<String, String> tails = new HashMap<>();
        Map<String, List<String>> columns = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, object);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    heads.put(name, (rs.getBoolean(3) ? "" : "CONSTRAINT " + plugin.quoteIdentifier(name) + " ")
                            + (rs.getString(2).strip().equals("PK") ? "PRIMARY KEY " : "UNIQUE ")
                            + (rs.getInt(4) == 1 ? "CLUSTERED" : "NONCLUSTERED"));
                    tails.put(name, rs.getBoolean(5) ? " WITH (IGNORE_DUP_KEY = ON)" : "");
                    columns.computeIfAbsent(name, n -> new ArrayList<>())
                            .add(plugin.quoteIdentifier(rs.getString(6)) + (rs.getBoolean(7) ? " DESC" : ""));
                }
            }
        }
        heads.replaceAll((name, head) -> head + " (" + String.join(", ", columns.get(name)) + ")" + tails.get(name));
        return heads;
    }

    private static Map<String, Written> columns(SqlServerPlugin plugin, Connection connection, String sys,
            String object, List<String> left) throws SQLException {
        // c.*: le colonne della vista cambiano con la versione, e un nome che non c'è farebbe fallire tutto.
        String sql = "SELECT c.*, t.name AS type_name, t.is_user_defined AS own_type, ts.name AS type_schema, "
                + "CAST(i.seed_value AS varchar(40)) AS seed, CAST(i.increment_value AS varchar(40)) AS step, "
                + "p.definition AS formula, p.is_persisted AS persisted, "
                + "CASE WHEN d.is_system_named = 0 THEN d.name END AS default_name, "
                + "x.name AS xsc_name, xs.name AS xsc_schema, "
                + "CASE WHEN c.collation_name <> CAST(DATABASEPROPERTYEX(COALESCE(PARSENAME(?, 3), DB_NAME()), "
                + "'Collation') AS nvarchar(128)) THEN c.collation_name END AS own_collation "
                + "FROM " + sys + ".columns c JOIN " + sys + ".types t ON t.user_type_id = c.user_type_id "
                + "JOIN " + sys + ".schemas ts ON ts.schema_id = t.schema_id "
                + "LEFT JOIN " + sys + ".identity_columns i ON i.object_id = c.object_id AND i.column_id = c.column_id "
                + "LEFT JOIN " + sys + ".computed_columns p ON p.object_id = c.object_id AND p.column_id = c.column_id "
                + "LEFT JOIN " + sys + ".default_constraints d ON d.parent_object_id = c.object_id "
                + "AND d.parent_column_id = c.column_id "
                + "LEFT JOIN " + sys + ".xml_schema_collections x ON x.xml_collection_id = c.xml_collection_id "
                + "AND c.xml_collection_id > 0 "
                + "LEFT JOIN " + sys + ".schemas xs ON xs.schema_id = x.schema_id "
                + "WHERE c.object_id = OBJECT_ID(?) ORDER BY c.column_id";
        Map<String, Written> out = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, object);
            ps.setString(2, object);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString("name");
                    String formula = rs.getString("formula");
                    String defaultName = rs.getString("default_name");
                    boolean persisted = rs.getBoolean("persisted");
                    if (rs.getBoolean("is_computed") && formula == null) {
                        // Senza il permesso di vedere la definizione la formula non c'è.
                        left.add(plugin.quoteIdentifier(name) + " AS (…)");
                    }
                    out.put(name, new Written(type(plugin, rs), formula == null ? "" : "AS " + formula
                            + (persisted ? " PERSISTED" + (rs.getBoolean("is_nullable") ? "" : " NOT NULL") : ""),
                            defaultName == null ? "" : "CONSTRAINT " + plugin.quoteIdentifier(defaultName)));
                    left.addAll(columnProperties(plugin.quoteIdentifier(name), rs));
                }
            }
        }
        return out;
    }

    private static String type(SqlServerPlugin plugin, ResultSet rs) throws SQLException {
        String type = rs.getString("type_name");
        int length = rs.getInt("max_length");
        String text;
        if (rs.getBoolean("own_type")) {
            text = plugin.quoteIdentifier(rs.getString("type_schema")) + "." + plugin.quoteIdentifier(type);
        } else {
            text = switch (type) {
                case "varchar", "char", "varbinary", "binary" -> type + (length < 0 ? "(max)" : "(" + length + ")");
                case "nvarchar", "nchar" -> type + (length < 0 ? "(max)" : "(" + length / 2 + ")");
                case "decimal", "numeric" -> type + "(" + rs.getInt("precision") + "," + rs.getInt("scale") + ")";
                case "time", "datetime2", "datetimeoffset" -> type + "(" + rs.getInt("scale") + ")";
                case "vector" -> type + "(" + rs.getInt("vector_dimensions") + ")";
                case "xml" -> rs.getString("xsc_name") == null ? type
                        : type + "(" + (rs.getBoolean("is_xml_document") ? "DOCUMENT " : "CONTENT ")
                                + plugin.quoteIdentifier(rs.getString("xsc_schema")) + "."
                                + plugin.quoteIdentifier(rs.getString("xsc_name")) + ")";
                default -> type;
            };
            String collation = rs.getString("own_collation");
            text += collation == null ? "" : " COLLATE " + collation;
        }
        if (rs.getBoolean("is_identity")) {
            text += " IDENTITY(" + rs.getString("seed") + "," + rs.getString("step") + ")";
        }
        int generated = flag(rs, "generated_always_type") ? rs.getInt("generated_always_type") : 0;
        if (generated == 1 || generated == 2) {
            text += " GENERATED ALWAYS AS ROW " + (generated == 1 ? "START" : "END")
                    + (flag(rs, "is_hidden") ? " HIDDEN" : "");
        }
        return text + (rs.getBoolean("is_sparse") ? " SPARSE" : "") + (rs.getBoolean("is_rowguidcol") ? " ROWGUIDCOL" : "");
    }

    private static List<String> columnProperties(String column, ResultSet rs) throws SQLException {
        List<String> out = new ArrayList<>();
        if (flag(rs, "is_masked")) {
            out.add(column + " MASKED");
        }
        if (flag(rs, "encryption_type")) {
            out.add(column + " ENCRYPTED");
        }
        if (flag(rs, "generated_always_type") && rs.getInt("generated_always_type") > 2) {
            out.add(column + " GENERATED ALWAYS");
        }
        if (flag(rs, "is_column_set")) {
            out.add(column + " COLUMN_SET");
        }
        if (flag(rs, "is_filestream")) {
            out.add(column + " FILESTREAM");
        }
        return out;
    }

    /**
     * La riga {@code PERIOD} e l'opzione di una tabella con la storia delle righe; {@code null} per le altre. La
     * tabella di storia ha il suo script: se c'è già, SQL Server la riusa.
     */
    private static String temporal(SqlServerPlugin plugin, Connection connection, String sys, String object,
            List<String> constraints) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM " + sys
                + ".tables WHERE object_id = OBJECT_ID(?)")) {
            ps.setString(1, object);
            try (ResultSet rs = ps.executeQuery()) {
                // Prima del 2016 la colonna non c'è.
                if (!rs.next() || !flag(rs, "temporal_type") || rs.getInt("temporal_type") != 2) {
                    return null;
                }
            }
        }
        String sql = "SELECT a.name, b.name, s.name, h.name FROM " + sys + ".tables t "
                + "JOIN " + sys + ".periods p ON p.object_id = t.object_id "
                + "JOIN " + sys + ".columns a ON a.object_id = t.object_id AND a.column_id = p.start_column_id "
                + "JOIN " + sys + ".columns b ON b.object_id = t.object_id AND b.column_id = p.end_column_id "
                + "JOIN " + sys + ".tables h ON h.object_id = t.history_table_id "
                + "JOIN " + sys + ".schemas s ON s.schema_id = h.schema_id WHERE t.object_id = OBJECT_ID(?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, object);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                constraints.add("PERIOD FOR SYSTEM_TIME (" + plugin.quoteIdentifier(rs.getString(1)) + ", "
                        + plugin.quoteIdentifier(rs.getString(2)) + ")");
                return "SYSTEM_VERSIONING = ON (HISTORY_TABLE = " + plugin.quoteIdentifier(rs.getString(3)) + "."
                        + plugin.quoteIdentifier(rs.getString(4)) + ")";
            }
        }
    }

    /** I vincoli {@code CHECK} (attivi da scrivere, spenti in commento) e le opzioni della tabella. */
    private static void tableProperties(Connection connection, String sys, String object, List<String> left,
            List<String> checks) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT name, definition, is_disabled, "
                + "is_system_named FROM " + sys + ".check_constraints WHERE parent_object_id = OBJECT_ID(?) "
                + "ORDER BY name")) {
            ps.setString(1, object);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String definition = rs.getString(2);
                    if (definition == null || rs.getBoolean(3)) {
                        left.add("CHECK " + rs.getString(1)
                                + (definition == null ? "" : " " + definition.replaceAll("\\s+", " ")));
                    } else {
                        checks.add((rs.getBoolean(4) ? "" : "CONSTRAINT [" + rs.getString(1).replace("]", "]]") + "] ")
                                + "CHECK " + definition);
                    }
                }
            }
        }
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM " + sys
                + ".tables WHERE object_id = OBJECT_ID(?)")) {
            ps.setString(1, object);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    if (flag(rs, "temporal_type")) {
                        left.add("SYSTEM_VERSIONING");
                    }
                    if (flag(rs, "is_memory_optimized")) {
                        left.add("MEMORY_OPTIMIZED");
                    }
                }
            }
        }
    }

    /** Vero se la colonna della vista c'è, in questa versione di SQL Server, e non è zero né nulla. */
    static boolean flag(ResultSet rs, String column) throws SQLException {
        for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
            if (rs.getMetaData().getColumnLabel(i).equalsIgnoreCase(column)) {
                return rs.getInt(i) != 0;
            }
        }
        return false;
    }
}
