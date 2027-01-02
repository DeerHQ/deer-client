package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Tabelle ledger: elenco, creazione, storia, digest e verifica. */
final class SqlServerLedger {
    private SqlServerLedger() {}

    static ToolArea area() {
        return new ToolArea("ledger", LEDGER.text(), List.of(
                view("ledger.tables", LEDGER_TABLES, LEDGER_HELP, "SELECT SCHEMA_NAME(t.schema_id) AS SCHEMA_NAME, "
                        + "t.name AS TABLE_NAME, t.ledger_type_desc AS LEDGER_TYPE, "
                        + "OBJECT_NAME(t.ledger_view_id) AS LEDGER_VIEW, OBJECT_NAME(t.history_table_id) AS HISTORY_TABLE "
                        + "FROM sys.tables t WHERE t.ledger_type IN (2, 3) ORDER BY 1, 2")));
    }

    static List<InstanceAction> actions(SqlServerPlugin plugin) {
        return List.of(
                change("ledger.updatable", LEDGER_NEW_UPDATABLE, LEDGER_CREATE_NOTE, false, null, (r, v) -> List.of(
                        create(plugin, v, "SYSTEM_VERSIONING = ON, LEDGER = ON")), SCHEMA, TABLE, LEDGER_COLUMNS),
                change("ledger.append", LEDGER_NEW_APPEND, LEDGER_CREATE_NOTE, false, null, (r, v) -> List.of(
                        create(plugin, v, "LEDGER = ON (APPEND_ONLY = ON)")), SCHEMA, TABLE, LEDGER_COLUMNS),
                query("ledger.history", LEDGER_HISTORY, true, (r, v) -> "SELECT v.*, x.commit_time, x.principal_name\n"
                        + "FROM " + plugin.quoteIdentifier(r.get("SCHEMA_NAME")) + "."
                        + plugin.quoteIdentifier(r.get("LEDGER_VIEW")) + " v\nJOIN sys.database_ledger_transactions x "
                        + "ON x.transaction_id = v.ledger_transaction_id\nORDER BY v.ledger_transaction_id;"),
                query("ledger.digest", LEDGER_DIGEST, false, (r, v) ->
                        "EXEC sys.sp_generate_database_ledger_digest;"),
                query("ledger.verify", LEDGER_VERIFY, false, (r, v) -> "EXEC sys.sp_verify_database_ledger N'"
                        + v.get(0).replace("'", "''") + "';", LEDGER_DIGEST_TEXT));
    }

    private static String create(SqlServerPlugin plugin, List<String> values, String options) {
        return "CREATE TABLE " + plugin.quoteIdentifier(values.get(0)) + "." + plugin.quoteIdentifier(values.get(1))
                + " (" + values.get(2) + ") WITH (" + options + ");";
    }
}
