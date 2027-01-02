package deer.client.driver.oracle;

import static deer.client.driver.oracle.OracleRedefText.*;

import deer.client.core.ExplainedArgumentException;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.InstanceAction.Field;
import deer.client.db.admin.InstanceViews;
import deer.client.db.admin.ServerPanel;
import deer.client.db.admin.ServerView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Ridefinizione in linea con DBMS_REDEFINITION. La tabella provvisoria ha il suffisso {@link #SUFFIX}: così un
 * lavoro interrotto si riconosce anche alla connessione successiva.
 */
final class OracleRedefinition {
    static final String PREFIX = "ora.redef.";
    static final String SUFFIX = "_DCR";

    private static final String SCHEMA = "SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')";

    private OracleRedefinition() {}

    static ServerPanel panel() {
        return new ServerPanel("redefinition", PANEL.text(), List.of(
                view("tables", TABLES, "SELECT t.owner, t.table_name, t.tablespace_name, t.partitioned, "
                        + "t.compression, t.num_rows, (SELECT COUNT(*) FROM all_constraints c WHERE c.owner = t.owner "
                        + "AND c.table_name = t.table_name AND c.constraint_type = 'P') AS has_pk, "
                        + "(SELECT COUNT(*) FROM all_tab_columns c WHERE c.owner = t.owner AND c.table_name = "
                        + "t.table_name AND c.data_type IN ('LONG', 'LONG RAW', 'BFILE')) AS unsupported, "
                        + "(SELECT banner FROM v$version WHERE ROWNUM = 1) AS edition FROM all_tables t "
                        + "WHERE t.owner = " + SCHEMA + " AND t.temporary = 'N' AND t.secondary = 'N' "
                        + "AND t.table_name NOT LIKE '%\\_DCR' ESCAPE '\\' ORDER BY t.table_name"),
                view("jobs", JOBS, "SELECT t.owner, b.table_name, t.table_name AS interim, (SELECT COUNT(*) FROM "
                        + "dba_redefinition_errors e WHERE e.base_table_owner = b.owner AND e.base_table_name = "
                        + "b.table_name) AS errors FROM all_tables t JOIN all_tables b ON b.owner = t.owner "
                        + "AND b.table_name || '" + SUFFIX + "' = t.table_name ORDER BY 1, 2"),
                view("errors", ERRORS, "SELECT base_table_owner, base_table_name, object_type, object_name, "
                        + "ddl_txt FROM dba_redefinition_errors ORDER BY 1, 2, 3, 4")));
    }

    private static ServerView view(String id, OracleRedefText title, String sql) {
        return new ServerView(PREFIX + id, title.text(), sql, PERMISSION.text());
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        if (viewId.equals(PREFIX + "tables")) {
            return List.of(new InstanceAction("redef.start", START.text(), START_NOTE.text(), true,
                    List.of(field(TABLESPACE), field(COLUMNS), field(PARTITIONS), field(COMPRESS)), null, row -> {
                        if (!row.getOrDefault("UNSUPPORTED", "0").equals("0")) {
                            return Optional.of(UNSUPPORTED.text());
                        }
                        return row.getOrDefault("EDITION", "").contains("Standard") ? Optional.of(STANDARD.text())
                                : Optional.empty();
                    }, (row, v) -> start(plugin, row, v)));
        }
        if (viewId.equals(PREFIX + "jobs")) {
            return List.of(
                    job("sync", SYNC, SYNC_NOTE, false,
                            row -> List.of(call("SYNC_INTERIM_TABLE", names(plugin, row)))),
                    job("finish", FINISH, FINISH_NOTE, true, row -> finish(plugin, row)),
                    new InstanceAction("redef.force", FINISH_ANYWAY.text(), FINISH_NOTE.text(), true, List.of(),
                            "TABLE_NAME", null, (row, v) -> finish(plugin, row)),
                    new InstanceAction("redef.abort", ABORT.text(), ABORT_NOTE.text(), true, List.of(), null, null,
                            (row, v) -> List.of(call("ABORT_REDEF_TABLE", names(plugin, row)), drop(plugin, row))));
        }
        return List.of();
    }

    private static Field field(OracleRedefText label) {
        return new Field(label.text(), false);
    }

    private interface Statements {
        List<AdminStatement> apply(Map<String, String> row);
    }

    private static InstanceAction job(String id, OracleRedefText label, OracleRedefText note, boolean noErrors,
            Statements statements) {
        return new InstanceAction("redef." + id, label.text(), note.text(), true, List.of(), null,
                row -> noErrors && InstanceViews.number(row.get("ERRORS")) > 0 ? Optional.of(HAS_ERRORS.text())
                        : Optional.empty(),
                (row, v) -> statements.apply(row));
    }

    private static String names(OraclePlugin plugin, Map<String, String> row) {
        return "uname => " + plugin.stringLiteral(plugin.quoteIdentifier(row.get("OWNER"))) + ", orig_table => "
                + plugin.stringLiteral(plugin.quoteIdentifier(row.get("TABLE_NAME"))) + ", int_table => "
                + plugin.stringLiteral(plugin.quoteIdentifier(row.get("TABLE_NAME") + SUFFIX));
    }

    private static AdminStatement call(String procedure, String arguments) {
        return AdminStatement.of("BEGIN\n  DBMS_REDEFINITION." + procedure + "(" + arguments + ");\nEND;");
    }

    private static AdminStatement drop(OraclePlugin plugin, Map<String, String> row) {
        return AdminStatement.of("DROP TABLE " + plugin.quoteIdentifier(row.get("OWNER")) + "."
                + plugin.quoteIdentifier(row.get("TABLE_NAME") + SUFFIX) + " CASCADE CONSTRAINTS PURGE;");
    }

    private static List<AdminStatement> finish(OraclePlugin plugin, Map<String, String> row) {
        return List.of(call("FINISH_REDEF_TABLE", names(plugin, row)), drop(plugin, row));
    }

    private static String clean(String value) {
        if (value.contains(";") || value.contains("\"") || value.contains("\n")) {
            throw new ExplainedArgumentException(BAD_NAME.text());
        }
        return value.strip();
    }

    /** Controllo dei requisiti, tabella provvisoria vuota, copia dei dati e degli oggetti dipendenti. */
    static List<AdminStatement> start(OraclePlugin plugin, Map<String, String> row, List<String> values) {
        String tablespace = clean(values.get(0));
        String columns = clean(values.get(1));
        String partitions = clean(values.get(2));
        String compress = clean(values.get(3));
        boolean rowid = row.getOrDefault("HAS_PK", "0").equals("0");
        String owner = plugin.stringLiteral(plugin.quoteIdentifier(row.get("OWNER")));
        String table = plugin.stringLiteral(plugin.quoteIdentifier(row.get("TABLE_NAME")));
        String flag = rowid ? "DBMS_REDEFINITION.CONS_USE_ROWID" : "DBMS_REDEFINITION.CONS_USE_PK";
        List<AdminStatement> out = new ArrayList<>();
        out.add(call("CAN_REDEF_TABLE", "uname => " + owner + ", tname => " + table + ", options_flag => " + flag));
        String schema = plugin.quoteIdentifier(row.get("OWNER")) + ".";
        out.add(AdminStatement.of("CREATE TABLE " + schema + plugin.quoteIdentifier(row.get("TABLE_NAME") + SUFFIX)
                + (tablespace.isEmpty() ? "" : " TABLESPACE " + plugin.quoteIdentifier(tablespace))
                + (compress.isEmpty() ? "" : " " + compress) + (partitions.isEmpty() ? "" : " " + partitions)
                + " AS SELECT " + (columns.isEmpty() ? "*" : columns) + " FROM " + schema
                + plugin.quoteIdentifier(row.get("TABLE_NAME")) + " WHERE 1 = 0;"));
        out.add(call("START_REDEF_TABLE", names(plugin, row)
                + (columns.isEmpty() ? "" : ", col_mapping => " + plugin.stringLiteral(columns))
                + ", options_flag => " + flag));
        out.add(AdminStatement.of("DECLARE\n  errors PLS_INTEGER;\nBEGIN\n  DBMS_REDEFINITION.COPY_TABLE_DEPENDENTS("
                + names(plugin, row) + ", copy_indexes => DBMS_REDEFINITION.CONS_ORIG_PARAMS, copy_triggers => TRUE, "
                + "copy_constraints => TRUE, copy_privileges => TRUE, ignore_errors => TRUE, num_errors => errors);"
                + "\nEND;"));
        out.add(comments(plugin, row));
        return out;
    }

    /** I commenti non passano con gli oggetti dipendenti: si copiano sulla tabella provvisoria. */
    private static AdminStatement comments(OraclePlugin plugin, Map<String, String> row) {
        String owner = plugin.stringLiteral(row.get("OWNER"));
        String table = plugin.stringLiteral(row.get("TABLE_NAME"));
        String target = plugin.stringLiteral(plugin.quoteIdentifier(row.get("OWNER")) + "."
                + plugin.quoteIdentifier(row.get("TABLE_NAME") + SUFFIX));
        return AdminStatement.of("BEGIN\n"
                + "  FOR t IN (SELECT comments FROM all_tab_comments WHERE owner = " + owner + " AND table_name = "
                + table + " AND comments IS NOT NULL) LOOP\n"
                + "    EXECUTE IMMEDIATE 'COMMENT ON TABLE ' || " + target
                + " || ' IS ''' || REPLACE(t.comments, '''', '''''') || '''';\n  END LOOP;\n"
                + "  FOR c IN (SELECT column_name, comments FROM all_col_comments m WHERE owner = " + owner
                + " AND table_name = " + table + " AND comments IS NOT NULL AND EXISTS (SELECT 1 "
                + "FROM all_tab_columns x WHERE x.owner = m.owner AND x.table_name = " + table + " || '" + SUFFIX
                + "' AND x.column_name = m.column_name)) LOOP\n"
                + "    EXECUTE IMMEDIATE 'COMMENT ON COLUMN ' || " + target + " || '.\"' || c.column_name "
                + "|| '\" IS ''' || REPLACE(c.comments, '''', '''''') || '''';\n  END LOOP;\nEND;");
    }
}
