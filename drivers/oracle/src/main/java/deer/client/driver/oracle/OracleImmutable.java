package deer.client.driver.oracle;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Tabelle immutabili e a catena di blocchi: regole di conservazione, creazione e verifica. */
final class OracleImmutable {
    private OracleImmutable() {}

    static ToolArea area() {
        return new ToolArea("imt", LEDGER.text(), List.of(
                view("imt.immutable", IMT_IMMUTABLE, IMT_HELP, "SELECT owner AS OWNER, table_name AS TABLE_NAME, "
                        + "row_retention AS ROW_RETENTION_DAYS, row_retention_locked AS LOCKED, "
                        + "table_inactivity_retention AS IDLE_DAYS FROM all_immutable_tables ORDER BY 1, 2"),
                view("imt.blockchain", IMT_BLOCKCHAIN, IMT_HELP, "SELECT owner AS OWNER, table_name AS TABLE_NAME, "
                        + "row_retention AS ROW_RETENTION_DAYS, row_retention_locked AS LOCKED, "
                        + "table_inactivity_retention AS IDLE_DAYS, hash_algorithm AS HASH "
                        + "FROM all_blockchain_tables ORDER BY 1, 2")));
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        boolean chain = viewId.equals("imt.blockchain");
        InstanceAction create = change("imt.create", chain ? IMT_NEW_BLOCKCHAIN : IMT_NEW_IMMUTABLE,
                LEDGER_CREATE_NOTE, false, null, (r, v) -> List.of(
                        "CREATE " + (chain ? "BLOCKCHAIN" : "IMMUTABLE") + " TABLE " + plugin.quoteIdentifier(v.get(0))
                                + "." + plugin.quoteIdentifier(v.get(1)) + " (" + v.get(2) + ")\nNO DROP UNTIL "
                                + days(v.get(3)) + " DAYS IDLE\nNO DELETE UNTIL " + days(v.get(4))
                                + " DAYS AFTER INSERT" + (chain ? "\nHASHING USING \"SHA2_512\" VERSION \"v1\"" : "")),
                SCHEMA, TABLE, LEDGER_COLUMNS, IMT_IDLE_DAYS, IMT_ROW_DAYS);
        if (!chain) {
            return List.of(create);
        }
        return List.of(create, query("imt.verify", LEDGER_VERIFY, true, (r, v) -> "DECLARE\n  n NUMBER;\nBEGIN\n"
                + "  DBMS_BLOCKCHAIN_TABLE.VERIFY_ROWS(schema_name => " + literal(r, "OWNER") + ", table_name => "
                + literal(r, "TABLE_NAME") + ", number_of_rows_verified => n);\n"
                + "  DBMS_OUTPUT.PUT_LINE('ROWS VERIFIED: ' || n);\nEND;"));
    }

    private static String literal(Map<String, String> row, String column) {
        return deer.client.db.admin.ToolKit.literal(row.get(column));
    }

    private static long days(String text) {
        return Long.parseLong(text.trim());
    }
}
