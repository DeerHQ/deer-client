package deer.client.driver.oracle;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Opzioni di memorizzazione, colonne calcolate e a incremento, indici e partizioni di Oracle, come moduli
 * con l'anteprima. Espressioni, limiti e definizioni delle colonne restano come li scrive l'utente.
 */
final class OracleStructureForms {
    private final OraclePlugin plugin;

    OracleStructureForms(OraclePlugin plugin) {
        this.plugin = plugin;
    }

    List<ObjectForm> forms(MetaNode node) {
        return switch (node.kind()) {
            case FOLDER -> node.folderOf() == MetaKind.TABLE
                    ? List.of(storageTable(node.schema()), partitionedTable(node.schema())) : List.of();
            case TABLE -> List.of(computedColumn(node), identityColumn(node), storage(node), index(node),
                    slidingWindow(node));
            case PARTITION -> List.of(split(node), merge(node), move(node), truncate(node), rename(node),
                    exchange(node));
            default -> List.of();
        };
    }

    List<ObjectCommand> commands(MetaNode node) {
        if (node.kind() == MetaKind.INDEX) {
            String name = plugin.qualified(node);
            return List.of(command(DbText.INDEX_INVISIBLE, "ALTER INDEX " + name + " INVISIBLE"),
                    command(DbText.INDEX_VISIBLE, "ALTER INDEX " + name + " VISIBLE"));
        }
        if (node.kind() == MetaKind.TABLE) {
            return List.of(command(DbText.REBUILD_UNUSABLE, rebuildUnusable(node)));
        }
        return List.of();
    }

    private static ObjectCommand command(DbText label, String sql) {
        return new ObjectCommand(label.text(), List.of(AdminStatement.of(sql)));
    }

    private String name(String schema, String name) {
        return plugin.qualified(new MetaNode(MetaKind.TABLE, name, null, schema, null, null, "", false));
    }

    private String q(String identifier) {
        return plugin.quoteIdentifier(identifier);
    }

    private String lit(String value) {
        return plugin.stringLiteral(value);
    }

    // ------------------------------------------------------------------ tabelle nuove

    ObjectForm storageTable(String schema) {
        return form(DbText.NEW_TABLE_STORAGE.text(), List.of(
                text("name", DbText.FIELD_NAME.text()),
                lines("columns", DbText.FIELD_COLUMNS.text()),
                choice("kind", DbText.FIELD_TABLE_KIND.text(), "HEAP", "TEMPORARY ON COMMIT DELETE ROWS",
                        "TEMPORARY ON COMMIT PRESERVE ROWS", "ORGANIZATION INDEX"),
                text("tablespace", DbText.FIELD_TABLESPACE.text()),
                choice("compression", DbText.FIELD_COMPRESSION.text(), "NOCOMPRESS", "ROW STORE COMPRESS BASIC",
                        "ROW STORE COMPRESS ADVANCED"),
                text("lob", DbText.FIELD_LOB_COLUMN.text()),
                text("lobTablespace", DbText.FIELD_LOB_TABLESPACE.text()),
                choice("lobCompression", DbText.FIELD_LOB_COMPRESSION.text(), "NOCOMPRESS", "COMPRESS MEDIUM",
                        "COMPRESS HIGH"),
                check("paid", DbText.FIELD_PAID_OPTION.text())),
                List.of("name", "columns"), v -> {
                    // La compressione avanzata, di righe e LOB, è un'opzione a pagamento.
                    if (!paid(v) && (v.get("compression").endsWith("ADVANCED")
                            || !v.get("lob").isEmpty() && !v.get("lobCompression").equals("NOCOMPRESS"))) {
                        return List.of();
                    }
                    boolean temporary = v.get("kind").startsWith("TEMPORARY");
                    StringBuilder sql = new StringBuilder("CREATE ").append(temporary ? "GLOBAL TEMPORARY " : "")
                            .append("TABLE ").append(name(schema, v.get("name"))).append(" (\n")
                            .append(v.get("columns")).append("\n)");
                    if (temporary) {
                        sql.append(v.get("kind").substring("TEMPORARY".length()));
                    } else if (v.get("kind").startsWith("ORGANIZATION")) {
                        sql.append('\n').append(v.get("kind"));
                    }
                    if (!v.get("tablespace").isEmpty() && !temporary) {
                        sql.append("\nTABLESPACE ").append(q(v.get("tablespace")));
                    }
                    if (!temporary && !v.get("kind").startsWith("ORGANIZATION")) {
                        sql.append('\n').append(v.get("compression"));
                    }
                    if (!v.get("lob").isEmpty()) {
                        sql.append("\nLOB (").append(q(v.get("lob"))).append(") STORE AS SECUREFILE (")
                                .append(v.get("lobTablespace").isEmpty() ? ""
                                        : "TABLESPACE " + q(v.get("lobTablespace")) + " ")
                                .append(v.get("lobCompression")).append(')');
                    }
                    return List.of(sql.toString());
                });
    }

    private static boolean paid(Map<String, String> v) {
        return "true".equals(v.get("paid"));
    }

    ObjectForm partitionedTable(String schema) {
        return form(DbText.NEW_PARTITIONED_TABLE.text(), List.of(
                text("name", DbText.FIELD_NAME.text()),
                lines("columns", DbText.FIELD_COLUMNS.text()),
                choice("method", DbText.FIELD_PARTITION_METHOD.text(), "RANGE", "LIST", "HASH"),
                text("key", DbText.FIELD_PARTITION_KEY.text()),
                choice("submethod", DbText.FIELD_SUBPARTITION_METHOD.text(), "-", "RANGE", "LIST", "HASH"),
                text("subkey", DbText.FIELD_SUBPARTITION_KEY.text()),
                lines("template", DbText.FIELD_SUBPARTITIONS.text()),
                lines("partitions", DbText.FIELD_PARTITIONS.text()),
                check("paid", DbText.FIELD_PAID_OPTION.text())),
                List.of("name", "columns", "key", "partitions"), v -> {
                    boolean sub = !v.get("submethod").equals("-");
                    if (!paid(v) || sub && (v.get("subkey").isEmpty() || v.get("template").isEmpty())) {
                        return List.of();
                    }
                    StringBuilder sql = new StringBuilder("CREATE TABLE ").append(name(schema, v.get("name")))
                            .append(" (\n").append(v.get("columns")).append("\n)\nPARTITION BY ")
                            .append(v.get("method")).append(" (").append(v.get("key")).append(')');
                    if (sub) {
                        sql.append("\nSUBPARTITION BY ").append(v.get("submethod")).append(" (")
                                .append(v.get("subkey")).append(')');
                        // Un numero basta solo per HASH; altrimenti si scrive il modello delle sottopartizioni.
                        sql.append(v.get("template").matches("\\d+") ? "\nSUBPARTITIONS " + v.get("template")
                                : "\nSUBPARTITION TEMPLATE (\n" + v.get("template") + "\n)");
                    }
                    return List.of(sql.append("\n(\n").append(v.get("partitions")).append("\n)").toString());
                });
    }

    // ------------------------------------------------------------------ colonne

    ObjectForm computedColumn(MetaNode table) {
        return form(DbText.NEW_COMPUTED_COLUMN.text(), List.of(
                text("name", DbText.FIELD_NAME.text()),
                text("type", DbText.FIELD_TYPE.text()),
                text("expression", DbText.FIELD_EXPRESSION.text())),
                List.of("name", "expression"), v -> List.of("ALTER TABLE " + plugin.qualified(table) + " ADD ("
                        + q(v.get("name")) + (v.get("type").isEmpty() ? "" : " " + v.get("type"))
                        + " GENERATED ALWAYS AS (" + v.get("expression") + ") VIRTUAL)"));
    }

    ObjectForm identityColumn(MetaNode table) {
        return form(DbText.IDENTITY_COLUMN.text(), List.of(
                text("name", DbText.FIELD_NAME.text()),
                check("existing", DbText.FIELD_EXISTING_COLUMN.text()),
                text("start", DbText.FIELD_START.text()),
                text("step", DbText.FIELD_STEP.text())),
                List.of("name", "start", "step"), v -> {
                    if (!v.get("start").matches("-?\\d+") || !v.get("step").matches("-?\\d+")) {
                        return List.of();
                    }
                    String clause = " GENERATED BY DEFAULT AS IDENTITY (START WITH " + v.get("start")
                            + " INCREMENT BY " + v.get("step") + ")";
                    return List.of("ALTER TABLE " + plugin.qualified(table)
                            + ("true".equals(v.get("existing")) ? " MODIFY (" + q(v.get("name"))
                                    : " ADD (" + q(v.get("name")) + " NUMBER") + clause + ")");
                });
    }

    // ------------------------------------------------------------------ spazio e indici

    ObjectForm storage(MetaNode table) {
        return form(DbText.TABLE_STORAGE.text(), List.of(
                text("tablespace", DbText.FIELD_TABLESPACE.text()),
                choice("compression", DbText.FIELD_COMPRESSION.text(), "-", "NOCOMPRESS",
                        "ROW STORE COMPRESS BASIC", "ROW STORE COMPRESS ADVANCED"),
                check("paid", DbText.FIELD_PAID_OPTION.text())),
                List.of(), v -> {
                    String compression = v.get("compression");
                    if (v.get("tablespace").isEmpty() && compression.equals("-")
                            || compression.endsWith("ADVANCED") && !paid(v)) {
                        return List.of();
                    }
                    return List.of("ALTER TABLE " + plugin.qualified(table) + " MOVE"
                            + (v.get("tablespace").isEmpty() ? "" : " TABLESPACE " + q(v.get("tablespace")))
                            + (compression.equals("-") ? "" : " " + compression),
                            // Lo spostamento lascia inutilizzabili gli indici: si ricostruiscono subito.
                            rebuildUnusable(table));
                }).withImpact(v -> indexImpact(table, true));
    }

    /** Gli indici che l'operazione tocca: restano inutilizzabili, o si aggiornano mentre si fa. */
    private String indexImpact(MetaNode table, boolean unusable) {
        return "SELECT owner || '.' || index_name || ' (' || CASE partitioned WHEN 'YES' THEN 'partitioned' "
                + "ELSE 'global' END || ') -> " + (unusable ? "UNUSABLE" : "UPDATE") + "' FROM all_indexes "
                + "WHERE table_owner = " + lit(table.schema()) + " AND table_name = " + lit(table.name())
                + " ORDER BY 1";
    }

    /** Le colonne e gli indici che due tabelle hanno diversi: con uno di questi lo scambio fallisce. */
    private String exchangeDifferences(MetaNode table, String other) {
        String owner = lit(table.schema());
        String columns = "SELECT column_name, data_type, data_length, data_precision, data_scale, nullable "
                + "FROM all_tab_columns WHERE owner = " + owner + " AND table_name = ";
        String indexes = "SELECT LISTAGG(column_name, ',') WITHIN GROUP (ORDER BY column_position) AS columns_ "
                + "FROM all_ind_columns WHERE table_owner = " + owner + " AND table_name = ";
        String a = lit(table.name());
        String b = lit(other);
        return "SELECT 'column only in " + "table: ' || column_name || ' ' || data_type FROM (" + columns + a
                + " MINUS " + columns + b + ")\nUNION ALL SELECT 'column only in target: ' || column_name || ' ' "
                + "|| data_type FROM (" + columns + b + " MINUS " + columns + a
                + ")\nUNION ALL SELECT 'index only in table: ' || columns_ FROM (" + indexes + a
                + " GROUP BY index_name MINUS " + indexes + b + " GROUP BY index_name)"
                + "\nUNION ALL SELECT 'index only in target: ' || columns_ FROM (" + indexes + b
                + " GROUP BY index_name MINUS " + indexes + a + " GROUP BY index_name)";
    }

    String rebuildUnusable(MetaNode table) {
        String owner = lit(table.schema());
        String name = lit(table.name());
        return "BEGIN\n"
                + "  FOR i IN (SELECT owner, index_name FROM all_indexes WHERE table_owner = " + owner
                + " AND table_name = " + name + " AND status = 'UNUSABLE') LOOP\n"
                + "    EXECUTE IMMEDIATE 'ALTER INDEX \"' || i.owner || '\".\"' || i.index_name || '\" REBUILD';\n"
                + "  END LOOP;\n"
                + "  FOR p IN (SELECT i.owner, i.index_name, p.partition_name FROM all_indexes i\n"
                + "      JOIN all_ind_partitions p ON p.index_owner = i.owner AND p.index_name = i.index_name\n"
                + "      WHERE i.table_owner = " + owner + " AND i.table_name = " + name
                + " AND p.status = 'UNUSABLE') LOOP\n"
                + "    EXECUTE IMMEDIATE 'ALTER INDEX \"' || p.owner || '\".\"' || p.index_name\n"
                + "        || '\" REBUILD PARTITION \"' || p.partition_name || '\"';\n"
                + "  END LOOP;\n"
                + "END;";
    }

    ObjectForm index(MetaNode table) {
        return form(DbText.NEW_INDEX_OPTIONS.text(), List.of(
                text("name", DbText.FIELD_NAME.text()),
                text("columns", DbText.FIELD_INDEX_COLUMNS.text()),
                choice("type", DbText.FIELD_INDEX_TYPE.text(), "NORMAL", "UNIQUE", "BITMAP"),
                check("reverse", DbText.FIELD_REVERSE.text()),
                text("compress", DbText.FIELD_PREFIX_COMPRESSION.text()),
                check("invisible", DbText.FIELD_INVISIBLE.text()),
                check("local", DbText.FIELD_LOCAL_INDEX.text()),
                choice("global", DbText.FIELD_GLOBAL_INDEX.text(), "-", "RANGE", "HASH"),
                text("globalKey", DbText.FIELD_PARTITION_KEY.text()),
                lines("globalPartitions", DbText.FIELD_PARTITIONS.text()),
                text("tablespace", DbText.FIELD_TABLESPACE.text())),
                List.of("name", "columns"), v -> {
                    String type = v.get("type").equals("NORMAL") ? "" : v.get("type") + " ";
                    boolean global = !v.getOrDefault("global", "-").equals("-");
                    // Globale e locale si escludono, e un indice bitmap può essere solo locale.
                    if (global && ("true".equals(v.get("local")) || v.get("type").equals("BITMAP")
                            || v.get("globalKey").isEmpty() || v.get("globalPartitions").isEmpty())) {
                        return List.of();
                    }
                    return List.of("CREATE " + type + "INDEX " + name(table.schema(), v.get("name")) + "\nON "
                            + plugin.qualified(table) + " (" + v.get("columns") + ")"
                            + ("true".equals(v.get("local")) ? " LOCAL" : "")
                            + (global ? "\nGLOBAL PARTITION BY " + v.get("global") + " (" + v.get("globalKey")
                                    + ") (\n" + v.get("globalPartitions") + "\n)" : "")
                            + (v.get("compress").matches("\\d+") ? " COMPRESS " + v.get("compress") : "")
                            + ("true".equals(v.get("reverse")) ? " REVERSE" : "")
                            + ("true".equals(v.get("invisible")) ? " INVISIBLE" : "")
                            + (v.get("tablespace").isEmpty() ? "" : " TABLESPACE " + q(v.get("tablespace"))));
                });
    }

    // ------------------------------------------------------------------ partizioni

    /** {@code ALTER TABLE} sulla partizione: gli indici si aggiornano, se non si chiede il contrario. */
    private ObjectForm operation(DbText title, MetaNode partition, List<ObjectForm.Field> fields,
            List<String> required, boolean indexes, java.util.function.Function<Map<String, String>, String> clause) {
        List<ObjectForm.Field> all = new ArrayList<>(fields);
        if (indexes) {
            all.add(check("leave", DbText.FIELD_LEAVE_INDEXES.text()));
        }
        return form(title.text(), all, required, v -> {
            String text = clause.apply(v);
            return text == null ? List.of() : List.of("ALTER TABLE "
                    + plugin.qualified(partition.partitionParent()) + " " + text
                    + (indexes && !"true".equals(v.get("leave")) ? " UPDATE INDEXES" : ""));
        }).withImpact(v -> !indexes ? null : indexImpact(partition.partitionParent(),
                "true".equals(v.get("leave"))));
    }

    ObjectForm split(MetaNode p) {
        return operation(DbText.SPLIT_PARTITION, p, List.of(
                choice("method", DbText.FIELD_PARTITION_METHOD.text(), "RANGE", "LIST"),
                text("value", DbText.FIELD_BOUNDARY.text()),
                text("first", DbText.FIELD_FIRST_PARTITION.text()),
                text("second", DbText.FIELD_SECOND_PARTITION.text())),
                List.of("value", "first", "second"), true,
                v -> "SPLIT PARTITION " + q(p.name()) + (v.get("method").equals("RANGE") ? " AT (" : " VALUES (")
                        + v.get("value") + ") INTO (PARTITION " + q(v.get("first")) + ", PARTITION "
                        + q(v.get("second")) + ")");
    }

    ObjectForm merge(MetaNode p) {
        return operation(DbText.MERGE_PARTITIONS, p, List.of(
                text("other", DbText.FIELD_OTHER_PARTITION.text()),
                text("into", DbText.FIELD_NAME.text())),
                List.of("other", "into"), true, v -> "MERGE PARTITIONS " + q(p.name()) + ", " + q(v.get("other"))
                        + " INTO PARTITION " + q(v.get("into")));
    }

    ObjectForm move(MetaNode p) {
        return operation(DbText.MOVE_PARTITION, p, List.of(
                text("tablespace", DbText.FIELD_TABLESPACE.text()),
                choice("compression", DbText.FIELD_COMPRESSION.text(), "-", "NOCOMPRESS",
                        "ROW STORE COMPRESS BASIC", "ROW STORE COMPRESS ADVANCED"),
                check("paid", DbText.FIELD_PAID_OPTION.text())),
                List.of(), true, v -> v.get("compression").endsWith("ADVANCED") && !paid(v) ? null
                        : "MOVE PARTITION " + q(p.name())
                                + (v.get("tablespace").isEmpty() ? "" : " TABLESPACE " + q(v.get("tablespace")))
                                + (v.get("compression").equals("-") ? "" : " " + v.get("compression")));
    }

    ObjectForm truncate(MetaNode p) {
        return operation(DbText.TRUNCATE_PARTITION, p, List.of(), List.of(), true,
                v -> "TRUNCATE PARTITION " + q(p.name()));
    }

    ObjectForm rename(MetaNode p) {
        return operation(DbText.RENAME_PARTITION, p, List.of(text("name", DbText.FIELD_NAME.text())),
                List.of("name"), false, v -> "RENAME PARTITION " + q(p.name()) + " TO " + q(v.get("name")));
    }

    ObjectForm exchange(MetaNode p) {
        return operation(DbText.EXCHANGE_PARTITION, p, List.of(text("table", DbText.FIELD_TARGET_TABLE.text())),
                List.of("table"), true, v -> "EXCHANGE PARTITION " + q(p.name()) + " WITH TABLE "
                        + name(p.tableSchema(), v.get("table")))
                .withImpact(v -> v.getOrDefault("table", "").isBlank() ? null
                        : exchangeDifferences(p.partitionParent(), v.get("table").strip()));
    }

    /**
     * Aggiunge il periodo nuovo e stacca il più vecchio in una tabella di archivio. Ogni passo guarda se è già
     * stato fatto: eseguito due volte non tocca altre righe, e un archivio che ha già righe ferma lo scambio.
     */
    ObjectForm slidingWindow(MetaNode table) {
        return form(DbText.SLIDING_WINDOW.text(), List.of(
                text("new", DbText.FIELD_NEW_PARTITION.text()),
                text("bounds", DbText.FIELD_BOUNDARY.text()),
                text("old", DbText.FIELD_OLD_PARTITION.text()),
                text("archive", DbText.FIELD_ARCHIVE_TABLE.text())),
                List.of("new", "bounds", "old", "archive"), v -> {
                    String target = plugin.qualified(table);
                    String archive = name(table.schema(), v.get("archive"));
                    String add = "ALTER TABLE " + target + " ADD PARTITION " + q(v.get("new"))
                            + " VALUES LESS THAN (" + v.get("bounds") + ")";
                    String create = "CREATE TABLE " + archive + " FOR EXCHANGE WITH TABLE " + target;
                    String swap = "ALTER TABLE " + target + " EXCHANGE PARTITION " + q(v.get("old"))
                            + " WITH TABLE " + archive;
                    String drop = "ALTER TABLE " + target + " DROP PARTITION " + q(v.get("old")) + " UPDATE INDEXES";
                    String exists = "SELECT COUNT(*) INTO n FROM all_tab_partitions WHERE table_owner = "
                            + lit(table.schema()) + " AND table_name = " + lit(table.name())
                            + " AND partition_name = ";
                    return List.of("DECLARE\n  n NUMBER;\nBEGIN\n"
                            + "  " + exists + lit(v.get("new")) + ";\n"
                            + "  IF n = 0 THEN EXECUTE IMMEDIATE " + lit(add) + "; END IF;\n"
                            + "  " + exists + lit(v.get("old")) + ";\n"
                            + "  IF n = 1 THEN\n"
                            + "    SELECT COUNT(*) INTO n FROM all_tables WHERE owner = " + lit(table.schema())
                            + " AND table_name = " + lit(v.get("archive")) + ";\n"
                            + "    IF n = 0 THEN EXECUTE IMMEDIATE " + lit(create) + "; END IF;\n"
                            + "    EXECUTE IMMEDIATE " + lit("SELECT COUNT(*) FROM " + archive + " WHERE ROWNUM = 1")
                            + " INTO n;\n"
                            + "    IF n > 0 THEN RAISE_APPLICATION_ERROR(-20001, "
                            + lit(v.get("archive") + " is not empty") + "); END IF;\n"
                            + "    EXECUTE IMMEDIATE " + lit(swap) + ";\n"
                            + "    EXECUTE IMMEDIATE " + lit(drop) + ";\n"
                            + "  END IF;\nEND;", rebuildUnusable(table));
                });
    }
}
