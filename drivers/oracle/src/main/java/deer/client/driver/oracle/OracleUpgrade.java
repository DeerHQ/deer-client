package deer.client.driver.oracle;

import static deer.client.db.admin.WorkText.*;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ServerPanel;
import deer.client.db.admin.ServerView;
import deer.client.db.admin.UpgradeCheck;
import java.util.ArrayList;
import java.util.List;

/**
 * Ciò che può smettere di funzionare con una versione nuova. Le regole vengono
 * dalla documentazione pubblica di aggiornamento e crescono con il prodotto.
 */
final class OracleUpgrade {
    static final String PREFIX = "ora.upgrade.";
    static final List<Integer> TARGETS = List.of(19, 21, 23);

    private static final String SCHEMA = "SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')";
    private static final String SOURCE = "Oracle Database Upgrade Guide";

    /** Un uso nel codice: dalla versione {@code since} in poi blocca o è deprecato. */
    record Code(String feature, String pattern, int since, boolean blocks, String fix) {}

    static final List<Code> CODE = List.of(
            new Code("WM_CONCAT", "(^|[^A-Z0-9_])WM_CONCAT[[:space:]]*\\(", 12, true, "LISTAGG"),
            new Code("DBMS_LOGMNR.CONTINUOUS_MINE", "CONTINUOUS_MINE", 19, true, "DBMS_LOGMNR.ADD_LOGFILE"),
            new Code("DBMS_JOB", "(^|[^A-Z0-9_])DBMS_JOB\\.", 12, false, "DBMS_SCHEDULER"),
            new Code("DBMS_OBFUSCATION_TOOLKIT", "DBMS_OBFUSCATION_TOOLKIT", 12, false, "DBMS_CRYPTO"),
            new Code("DBMS_XMLQUERY", "DBMS_XMLQUERY", 12, false, "DBMS_XMLGEN"),
            new Code("DBMS_XMLSAVE", "DBMS_XMLSAVE", 12, false, "DBMS_XMLSTORE"));

    private OracleUpgrade() {}

    static ServerPanel panel() {
        List<ServerView> views = new ArrayList<>();
        for (int target : TARGETS) {
            views.add(new ServerView(PREFIX + target, UPGRADE_TARGET.text(target), sql(target), PERMISSION.text()));
        }
        return new ServerPanel("upgrade", UPGRADE.text(), views);
    }

    /** Il rapporto per una destinazione: una riga per segnalazione, comprese le parti non controllate. */
    static String sql(int target) {
        return String.join(" UNION ALL ", checks(target).stream().map(UpgradeCheck::sql).toList())
                + " ORDER BY 1, 2, 3, 4, 5";
    }

    static List<UpgradeCheck> checks(int target) {
        List<UpgradeCheck> parts = new ArrayList<>();
        for (Code code : CODE) {
            if (code.since() <= target) {
                parts.add(new UpgradeCheck(code.feature(), row(code.blocks() ? "BLOCK" : "CHANGE", "owner", "name", "type", "line", code.feature(),
                        code.fix()) + " FROM all_source WHERE owner = " + SCHEMA + " AND REGEXP_LIKE(text, '"
                        + code.pattern() + "', 'i')"));
            }
        }
        parts.add(new UpgradeCheck("INVALID OBJECT", row("BLOCK", "owner", "object_name", "object_type", "NULL", "INVALID OBJECT", "COMPILE")
                + " FROM all_objects WHERE status = 'INVALID' AND owner = " + SCHEMA));
        parts.add(new UpgradeCheck("LONG DATA TYPE", row("CHANGE", "owner", "table_name", "'COLUMN ' || column_name", "NULL", "LONG DATA TYPE", "LOB")
                + " FROM all_tab_columns WHERE data_type IN ('LONG', 'LONG RAW') AND owner = " + SCHEMA));
        parts.add(new UpgradeCheck("DEPRECATED PARAMETER", row("CHANGE", "NULL", "name", "'PARAMETER'", "NULL", "DEPRECATED PARAMETER", "ALTER SYSTEM RESET")
                + " FROM v$parameter WHERE isdeprecated = 'TRUE' AND isdefault = 'FALSE'"));
        if (target >= 21) {
            parts.add(new UpgradeCheck("NON-CDB ARCHITECTURE", row("BLOCK", "NULL", "name", "'DATABASE'", "NULL", "NON-CDB ARCHITECTURE", "PDB")
                    + " FROM v$database WHERE cdb = 'NO'"));
        }
        if (target >= 23) {
            parts.add(new UpgradeCheck("TRADITIONAL AUDITING", row("CHANGE", "NULL", "name", "'PARAMETER'", "NULL", "TRADITIONAL AUDITING", "UNIFIED AUDIT")
                    + " FROM v$parameter WHERE name = 'audit_trail' AND UPPER(value) <> 'NONE'"));
        }
        parts.add(new UpgradeCheck("WRAPPED CODE", row("NOT_CHECKED", "owner", "name", "type", "line", "WRAPPED CODE", "-")
                + " FROM all_source WHERE line = 1 AND owner = " + SCHEMA
                + " AND REGEXP_LIKE(text, ' wrapped[[:space:]]*$', 'i')"));
        parts.add(new UpgradeCheck("DYNAMIC SQL", row("NOT_CHECKED", "owner", "name", "type", "line", "DYNAMIC SQL", "-")
                + " FROM all_source WHERE owner = " + SCHEMA
                + " AND REGEXP_LIKE(text, 'EXECUTE[[:space:]]+IMMEDIATE|DBMS_SQL\\.', 'i')"));
        // Opzioni del database che la destinazione non ha più.
        if (target >= 19) {
            parts.add(new UpgradeCheck("MULTIMEDIA", row("BLOCK", "NULL", "comp_name", "'OPTION'", "NULL",
                    "MULTIMEDIA", "SecureFiles") + " FROM dba_registry WHERE comp_id = 'ORDIM'"));
        }
        if (target >= 21) {
            parts.add(new UpgradeCheck("OLAP", row("CHANGE", "NULL", "comp_name", "'OPTION'", "NULL", "OLAP",
                    "Analytic Views") + " FROM dba_registry WHERE comp_id IN ('APS', 'XOQ')"));
        }
        return parts;
    }

    private static String row(String severity, String owner, String name, String type, String line, String feature,
            String fix) {
        return "SELECT '" + severity + "' AS severity, " + owner + " AS owner, " + name + " AS name, " + type
                + " AS type, " + line + " AS line, '" + feature + "' AS feature, '" + fix + "' AS replacement, '"
                + SOURCE + "' AS source";
    }

    static List<UpgradeCheck> checks(String viewId) {
        return viewId.startsWith(PREFIX) ? checks(Integer.parseInt(viewId.substring(PREFIX.length()))) : List.of();
    }

    static List<InstanceAction> actions(OraclePlugin plugin) {
        return List.of(new InstanceAction("app.source", OPEN_SOURCE.text(), APEX_NOTE.text(), true, List.of(), null,
                row -> row.get("LINE") == null || row.get("LINE").isEmpty() ? java.util.Optional.of(NO_LINE.text())
                        : java.util.Optional.empty(),
                (row, v) -> List.of(AdminStatement.of("SELECT text FROM all_source WHERE owner = "
                        + plugin.stringLiteral(row.get("OWNER")) + " AND name = "
                        + plugin.stringLiteral(row.get("NAME")) + " AND type = "
                        + plugin.stringLiteral(row.get("TYPE")) + " ORDER BY line")), true),
                new InstanceAction("upgrade.open", OPEN_LINE.text(), APEX_NOTE.text(), true, List.of(), null,
                row -> row.get("LINE") == null || row.get("LINE").isEmpty() ? java.util.Optional.of(NO_LINE.text())
                        : java.util.Optional.empty(),
                (row, v) -> List.of(AdminStatement.of("SELECT line, text FROM all_source WHERE owner = "
                        + plugin.stringLiteral(row.get("OWNER")) + " AND name = "
                        + plugin.stringLiteral(row.get("NAME")) + " AND type = "
                        + plugin.stringLiteral(row.get("TYPE")) + " AND line BETWEEN "
                        + (Integer.parseInt(row.get("LINE")) - 5) + " AND "
                        + (Integer.parseInt(row.get("LINE")) + 5) + " ORDER BY line")), true));
    }
}
