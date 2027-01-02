package deer.client.driver.sqlserver;

import static deer.client.db.admin.FormFields.check;
import static deer.client.db.admin.FormFields.choice;
import static deer.client.db.admin.FormFields.form;
import static deer.client.db.admin.FormFields.lines;
import static deer.client.db.admin.FormFields.text;

import deer.client.db.DbText;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ObjectCommand;
import deer.client.db.admin.ObjectForm;
import java.util.List;

/**
 * Gruppi di file, colonne calcolate e identity, indici e partizioni T-SQL, come moduli con l'anteprima.
 * Espressioni, valori di confine e definizioni delle colonne restano come li scrive l'utente.
 */
final class SqlServerStructureForms {
    private final SqlServerPlugin plugin;

    SqlServerStructureForms(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    List<ObjectForm> forms(MetaNode node) {
        return switch (node.kind()) {
            case FOLDER -> node.folderOf() == MetaKind.TABLE ? List.of(newTable(node.schema()))
                    : node.folderOf() == MetaKind.PARTITION_FUNCTION ? List.of(newFunction())
                    : node.folderOf() == MetaKind.PARTITION_SCHEME ? List.of(newScheme()) : List.of();
            case TABLE -> List.of(computedColumn(node), identityColumn(node), index(node), slidingWindow(node));
            case PARTITION_FUNCTION -> List.of(split(node), merge(node));
            case PARTITION -> List.of(switchOut(node));
            default -> List.of();
        };
    }

    List<ObjectCommand> commands(MetaNode node) {
        return switch (node.kind()) {
            case PARTITION_FUNCTION -> List.of(command(DbText.DROP_PARTITION_FUNCTION,
                    "DROP PARTITION FUNCTION " + q(node.name())));
            case PARTITION_SCHEME -> List.of(command(DbText.DROP_PARTITION_SCHEME,
                    "DROP PARTITION SCHEME " + q(node.name())));
            case PARTITION -> List.of(
                    command(DbText.TRUNCATE_PARTITION, "TRUNCATE TABLE " + table(node) + " WITH (PARTITIONS ("
                            + number(node) + "))"),
                    command(DbText.REBUILD_PARTITION, "ALTER INDEX ALL ON " + table(node) + " REBUILD PARTITION = "
                            + number(node)));
            case TABLE -> List.of(command(DbText.REBUILD_UNUSABLE, rebuildDisabled(node)));
            default -> List.of();
        };
    }

    private static ObjectCommand command(DbText label, String sql) {
        return new ObjectCommand(label.text(), List.of(AdminStatement.of(sql)));
    }

    private String q(String identifier) {
        return plugin.quoteIdentifier(identifier);
    }

    private String lit(String value) {
        return plugin.stringLiteral(value);
    }

    private String name(String schema, String name) {
        return plugin.qualified(new MetaNode(MetaKind.TABLE, name, null, schema, null, null, "", false));
    }

    private String table(MetaNode partition) {
        return plugin.qualified(partition.partitionParent());
    }

    /** Il numero di una partizione, che il navigator chiama {@code p3}. */
    private static String number(MetaNode partition) {
        return String.valueOf(Integer.parseInt(partition.name().substring(1)));
    }

    private String rebuildDisabled(MetaNode table) {
        return "DECLARE @sql nvarchar(max) = N'';\n"
                + "SELECT @sql += N'ALTER INDEX ' + QUOTENAME(name) + N' ON ' + "
                + lit(plugin.qualified(table)) + " + N' REBUILD;'\n"
                + "FROM sys.indexes WHERE object_id = OBJECT_ID(" + lit(plugin.qualified(table))
                + ") AND is_disabled = 1;\nEXEC sys.sp_executesql @sql;";
    }

    ObjectForm newTable(String schema) {
        return form(DbText.NEW_TABLE_STORAGE.text(), List.of(
                text("name", DbText.FIELD_NAME.text()),
                lines("columns", DbText.FIELD_COLUMNS.text()),
                text("filegroup", DbText.FIELD_FILEGROUP.text()),
                text("lob", DbText.FIELD_LOB_FILEGROUP.text()),
                text("scheme", DbText.FIELD_PARTITION_SCHEME.text()),
                text("key", DbText.FIELD_PARTITION_KEY.text())),
                List.of("name", "columns"), v -> {
                    // Una tabella sta su un gruppo di file oppure su uno schema di partizione.
                    if (v.get("scheme").isEmpty() != v.get("key").isEmpty()) {
                        return List.of();
                    }
                    String on = !v.get("scheme").isEmpty() ? "\nON " + q(v.get("scheme")) + " (" + q(v.get("key")) + ")"
                            : v.get("filegroup").isEmpty() ? "" : "\nON " + q(v.get("filegroup"));
                    return List.of("CREATE TABLE " + name(schema, v.get("name")) + " (\n" + v.get("columns") + "\n)"
                            + on + (v.get("lob").isEmpty() ? "" : "\nTEXTIMAGE_ON " + q(v.get("lob"))));
                });
    }

    ObjectForm newFunction() {
        return form(DbText.NEW_PARTITION_FUNCTION.text(), List.of(
                text("name", DbText.FIELD_NAME.text()),
                text("type", DbText.FIELD_KEY_TYPE.text()),
                choice("range", DbText.FIELD_RANGE_SIDE.text(), "RIGHT", "LEFT"),
                text("values", DbText.FIELD_BOUNDARY.text())),
                List.of("name", "type", "values"), v -> List.of("CREATE PARTITION FUNCTION " + q(v.get("name"))
                        + " (" + v.get("type") + ")\nAS RANGE " + v.get("range") + " FOR VALUES (" + v.get("values")
                        + ")"));
    }

    ObjectForm newScheme() {
        return form(DbText.NEW_PARTITION_SCHEME.text(), List.of(
                text("name", DbText.FIELD_NAME.text()),
                text("function", DbText.FIELD_PARTITION_FUNCTION.text()),
                text("filegroups", DbText.FIELD_FILEGROUPS.text())),
                List.of("name", "function"), v -> List.of("CREATE PARTITION SCHEME " + q(v.get("name"))
                        + "\nAS PARTITION " + q(v.get("function")) + (v.get("filegroups").isEmpty()
                                ? " ALL TO ([PRIMARY])" : " TO (" + v.get("filegroups") + ")")));
    }

    ObjectForm split(MetaNode function) {
        return form(DbText.SPLIT_PARTITION.text(), List.of(
                text("value", DbText.FIELD_BOUNDARY.text()),
                text("scheme", DbText.FIELD_PARTITION_SCHEME.text()),
                text("filegroup", DbText.FIELD_FILEGROUP.text())),
                List.of("value", "scheme", "filegroup"), v -> List.of(
                        "ALTER PARTITION SCHEME " + q(v.get("scheme")) + " NEXT USED " + q(v.get("filegroup")),
                        "ALTER PARTITION FUNCTION " + q(function.name()) + "() SPLIT RANGE (" + v.get("value")
                                + ")"));
    }

    ObjectForm merge(MetaNode function) {
        return form(DbText.MERGE_PARTITIONS.text(), List.of(text("value", DbText.FIELD_BOUNDARY.text())),
                List.of("value"), v -> List.of("ALTER PARTITION FUNCTION " + q(function.name()) + "() MERGE RANGE ("
                        + v.get("value") + ")"));
    }

    ObjectForm switchOut(MetaNode partition) {
        return form(DbText.EXCHANGE_PARTITION.text(), List.of(text("table", DbText.FIELD_TARGET_TABLE.text())),
                List.of("table"), v -> List.of("ALTER TABLE " + table(partition) + " SWITCH PARTITION "
                        + number(partition) + " TO " + name(partition.tableSchema(), v.get("table")))).withImpact(v -> v.getOrDefault("table", "").isBlank() ? null
                : switchDifferences(partition.partitionParent(), v.get("table").strip()));
    }

    /** Le colonne che le due tabelle hanno diverse e gli indici non allineati: lo scambio fallirebbe. */
    private String switchDifferences(MetaNode table, String other) {
        String a = "OBJECT_ID(" + plugin.stringLiteral(plugin.qualified(table)) + ")";
        String b = "OBJECT_ID(" + plugin.stringLiteral(plugin.quoteIdentifier(table.tableSchema() == null
                ? table.schema() : table.tableSchema()) + "." + plugin.quoteIdentifier(other)) + ")";
        String columns = "SELECT name, TYPE_NAME(user_type_id) AS type, max_length, precision, scale, is_nullable "
                + "FROM sys.columns WHERE object_id = ";
        return "SELECT 'column only in table: ' + d.name + ' ' + d.type FROM (" + columns + a + " EXCEPT " + columns
                + b + ") d\nUNION ALL SELECT 'column only in target: ' + d.name + ' ' + d.type FROM (" + columns + b
                + " EXCEPT " + columns + a + ") d\nUNION ALL SELECT 'index not in target: ' + name "
                + "FROM sys.indexes WHERE object_id = " + a + " AND type > 0 AND name NOT IN (SELECT name FROM "
                + "sys.indexes WHERE object_id = " + b + " AND name IS NOT NULL)";
    }

    ObjectForm computedColumn(MetaNode table) {
        return form(DbText.NEW_COMPUTED_COLUMN.text(), List.of(
                text("name", DbText.FIELD_NAME.text()),
                text("expression", DbText.FIELD_EXPRESSION.text()),
                check("persisted", DbText.FIELD_PERSISTED.text())),
                List.of("name", "expression"), v -> List.of("ALTER TABLE " + plugin.qualified(table) + " ADD "
                        + q(v.get("name")) + " AS (" + v.get("expression") + ")"
                        + ("true".equals(v.get("persisted")) ? " PERSISTED" : "")));
    }

    ObjectForm identityColumn(MetaNode table) {
        return form(DbText.IDENTITY_COLUMN.text(), List.of(
                text("name", DbText.FIELD_NAME.text()),
                choice("type", DbText.FIELD_KEY_TYPE.text(), "int", "bigint", "smallint"),
                text("start", DbText.FIELD_START.text()),
                text("step", DbText.FIELD_STEP.text())),
                List.of("name", "start", "step"), v -> v.get("start").matches("-?\\d+")
                        && v.get("step").matches("-?\\d+")
                        ? List.of("ALTER TABLE " + plugin.qualified(table) + " ADD " + q(v.get("name")) + " "
                                + v.get("type") + " IDENTITY(" + v.get("start") + ", " + v.get("step") + ")")
                        : List.of());
    }

    ObjectForm index(MetaNode table) {
        return form(DbText.NEW_INDEX_OPTIONS.text(), List.of(
                text("name", DbText.FIELD_NAME.text()),
                text("columns", DbText.FIELD_INDEX_COLUMNS.text()),
                choice("type", DbText.FIELD_INDEX_TYPE.text(), "NONCLUSTERED", "UNIQUE NONCLUSTERED", "CLUSTERED",
                        "UNIQUE CLUSTERED"),
                text("include", DbText.FIELD_INCLUDE.text()),
                text("where", DbText.FIELD_FILTER.text()),
                text("filegroup", DbText.FIELD_FILEGROUP.text())),
                List.of("name", "columns"), v -> List.of("CREATE " + v.get("type") + " INDEX " + q(v.get("name"))
                        + "\nON " + plugin.qualified(table) + " (" + v.get("columns") + ")"
                        + (v.get("include").isEmpty() ? "" : "\nINCLUDE (" + v.get("include") + ")")
                        + (v.get("where").isEmpty() ? "" : "\nWHERE " + v.get("where"))
                        + (v.get("filegroup").isEmpty() ? "" : "\nON " + q(v.get("filegroup")))));
    }

    /**
     * Aggiunge il confine nuovo e stacca il periodo sotto il confine più vecchio in una tabella di archivio,
     * poi toglie quel confine. Ogni passo guarda se il confine c'è: la seconda volta non fa nulla.
     */
    ObjectForm slidingWindow(MetaNode table) {
        return form(DbText.SLIDING_WINDOW.text(), List.of(
                text("function", DbText.FIELD_PARTITION_FUNCTION.text()),
                text("scheme", DbText.FIELD_PARTITION_SCHEME.text()),
                text("filegroup", DbText.FIELD_FILEGROUP.text()),
                text("new", DbText.FIELD_NEW_BOUNDARY.text()),
                text("old", DbText.FIELD_OLD_BOUNDARY.text()),
                text("archive", DbText.FIELD_ARCHIVE_TABLE.text())),
                List.of("function", "scheme", "filegroup", "new", "old", "archive"), v -> {
                    String f = q(v.get("function"));
                    String boundary = "EXISTS (SELECT 1 FROM sys.partition_range_values r JOIN "
                            + "sys.partition_functions f ON f.function_id = r.function_id WHERE f.name = "
                            + lit(v.get("function")) + " AND CONVERT(nvarchar(100), r.value, 126) = %s)";
                    return List.of("SET XACT_ABORT ON;\nBEGIN TRANSACTION;\n"
                            + "IF NOT " + boundary.formatted(lit(v.get("new"))) + "\nBEGIN\n"
                            + "  ALTER PARTITION SCHEME " + q(v.get("scheme")) + " NEXT USED " + q(v.get("filegroup"))
                            + ";\n  ALTER PARTITION FUNCTION " + f + "() SPLIT RANGE (" + lit(v.get("new"))
                            + ");\nEND;\n"
                            + "IF " + boundary.formatted(lit(v.get("old"))) + "\nBEGIN\n"
                            + "  DECLARE @p int = $PARTITION." + f + "(" + lit(v.get("old")) + ")\n"
                            + "    - (SELECT CAST(boundary_value_on_right AS int) FROM sys.partition_functions "
                            + "WHERE name = " + lit(v.get("function")) + ");\n"
                            + "  ALTER TABLE " + plugin.qualified(table) + " SWITCH PARTITION @p TO "
                            + name(table.schema(), v.get("archive")) + ";\n"
                            + "  ALTER PARTITION FUNCTION " + f + "() MERGE RANGE (" + lit(v.get("old"))
                            + ");\nEND;\nCOMMIT;");
                });
    }
}
