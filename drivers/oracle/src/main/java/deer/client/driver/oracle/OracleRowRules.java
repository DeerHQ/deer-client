package deer.client.driver.oracle;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.literal;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Regole sulle righe (DBMS_RLS), oscuramento delle colonne (DBMS_REDACT) e audit di dettaglio (DBMS_FGA). */
final class OracleRowRules {
    private OracleRowRules() {}

    static ToolArea area() {
        return new ToolArea("rls", RLS.text(), List.of(
                view("rls.policies", RLS_POLICIES, RLS_ORA_HELP, "SELECT object_owner AS OWNER, "
                        + "object_name AS TABLE_NAME, policy_group AS POLICY_GROUP, policy_name AS POLICY_NAME, "
                        + "pf_owner || '.' || function AS FUNCTION_NAME, sel AS SEL, ins AS INS, upd AS UPD, "
                        + "del AS DEL, enable AS ENABLED FROM all_policies ORDER BY 1, 2, 4"),
                view("rls.redaction", RLS_REDACTION, RLS_REDACT_HELP, "SELECT c.object_owner AS OWNER, "
                        + "c.object_name AS TABLE_NAME, p.policy_name AS POLICY_NAME, c.column_name AS COLUMN_NAME, "
                        + "c.function_type AS KIND, p.enable AS ENABLED FROM redaction_columns c "
                        + "JOIN redaction_policies p ON p.object_owner = c.object_owner "
                        + "AND p.object_name = c.object_name ORDER BY 1, 2, 4"),
                view("rls.audit", RLS_AUDIT, RLS_ORA_HELP, "SELECT object_schema AS OWNER, object_name AS TABLE_NAME, "
                        + "policy_name AS POLICY_NAME, policy_text AS CONDITION_TEXT, enabled AS ENABLED "
                        + "FROM all_audit_policies ORDER BY 1, 2, 3"),
                view("rls.groups", RLS_GROUPS, RLS_ORA_HELP, "SELECT object_owner AS OWNER, object_name AS TABLE_NAME, "
                        + "policy_group AS POLICY_GROUP FROM all_policy_groups ORDER BY 1, 2, 3"),
                view("rls.contexts", RLS_CONTEXTS, RLS_ORA_HELP, "SELECT object_owner AS OWNER, "
                        + "object_name AS TABLE_NAME, namespace AS CONTEXT_NAMESPACE, attribute AS ATTRIBUTE "
                        + "FROM all_policy_contexts ORDER BY 1, 2, 3"),
                view("rls.options", RLS_OPTIONS, RLS_ORA_HELP, "SELECT parameter AS FEATURE, value AS AVAILABLE "
                        + "FROM v$option WHERE parameter IN ('Fine-grained access control', 'Data Redaction', "
                        + "'Fine-grained Auditing') UNION ALL SELECT banner, 'TRUE' FROM v$version ORDER BY 1")));
    }

    static List<InstanceAction> actions(String viewId) {
        return switch (viewId) {
            case "rls.policies" -> List.of(
                    change("rls.add", RLS_CREATE, RLS_CREATE_NOTE, false, null, (r, v) -> List.of(
                            "BEGIN DBMS_RLS.ADD_POLICY(object_schema => " + literal(v.get(0)) + ", object_name => "
                                    + literal(v.get(1)) + ", policy_name => " + literal(v.get(2))
                                    + ", policy_function => " + literal(v.get(3)) + "); END;"),
                            SCHEMA, TABLE, RLS_NAME, RLS_FUNCTION),
                    change("rls.on", OBJECT_ENABLE, RLS_NOTE, true, null, (r, v) -> List.of(rls(r, "ENABLE_POLICY",
                            ", enable => TRUE"))),
                    change("rls.off", OBJECT_DISABLE, RLS_NOTE, true, null, (r, v) -> List.of(rls(r, "ENABLE_POLICY",
                            ", enable => FALSE"))),
                    change("rls.alter", RLS_EDIT, RLS_EDIT_ORA_NOTE, true, "POLICY_NAME", (r, v) -> List.of(
                            rls(r, "DROP_POLICY", ""), "BEGIN DBMS_RLS.ADD_POLICY(" + target(r)
                                    + ", policy_function => " + literal(v.get(0)) + "); END;"), RLS_FUNCTION),
                    change("rls.drop", OBJECT_DROP, RLS_NOTE, true, "POLICY_NAME", (r, v) -> List.of(
                            rls(r, "DROP_POLICY", ""))),
                    query("rls.inverse", RLS_INVERSE, true, (r, v) -> inverse(r)),
                    query("rls.preview", RLS_PREVIEW, false, (r, v) -> preview(v.get(0), v.get(1), v.get(2), v.get(3)),
                            SCHEMA, TABLE, RLS_FUNCTION, RLS_USER),
                    grant("GRANT", RLS_GRANT), grant("REVOKE", RLS_REVOKE));
            case "rls.redaction" -> List.of(
                    change("rls.redact", RLS_REDACT_ADD, RLS_REDACT_NOTE, false, null, (r, v) -> List.of(
                            "BEGIN DBMS_REDACT.ADD_POLICY(object_schema => " + literal(v.get(0)) + ", object_name => "
                                    + literal(v.get(1)) + ", policy_name => " + literal(v.get(2))
                                    + ", column_name => " + literal(v.get(3))
                                    + ", function_type => DBMS_REDACT.FULL, expression => '1=1'); END;"),
                            SCHEMA, TABLE, RLS_NAME, RLS_COLUMN),
                    change("rls.redon", OBJECT_ENABLE, RLS_NOTE, true, null, (r, v) -> List.of(
                            "BEGIN DBMS_REDACT.ENABLE_POLICY(" + target(r) + "); END;")),
                    change("rls.redoff", OBJECT_DISABLE, RLS_NOTE, true, null, (r, v) -> List.of(
                            "BEGIN DBMS_REDACT.DISABLE_POLICY(" + target(r) + "); END;")),
                    query("rls.redinverse", RLS_INVERSE, true, (r, v) -> "BEGIN DBMS_REDACT.ADD_POLICY(" + target(r)
                            + ", column_name => " + literal(r.get("COLUMN_NAME"))
                            + ", function_type => DBMS_REDACT.FULL, expression => '1=1'); END;\n/\n"
                            + "-- current function type: " + r.get("KIND") + "; adjust if it is not full redaction"),
                    change("rls.unredact", OBJECT_DROP, RLS_NOTE, true, "POLICY_NAME", (r, v) -> List.of(
                            "BEGIN DBMS_REDACT.DROP_POLICY(" + target(r) + "); END;")));
            case "rls.audit" -> List.of(
                    change("rls.fga", RLS_AUDIT_ADD, RLS_NOTE, false, null, (r, v) -> List.of(
                            "BEGIN DBMS_FGA.ADD_POLICY(object_schema => " + literal(v.get(0)) + ", object_name => "
                                    + literal(v.get(1)) + ", policy_name => " + literal(v.get(2))
                                    + ", audit_condition => " + literal(v.get(3)) + "); END;"),
                            SCHEMA, TABLE, RLS_NAME, RLS_CONDITION),
                    change("rls.fgaon", OBJECT_ENABLE, RLS_NOTE, true, null, (r, v) -> List.of(
                            "BEGIN DBMS_FGA.ENABLE_POLICY(" + target(r) + "); END;")),
                    change("rls.fgaoff", OBJECT_DISABLE, RLS_NOTE, true, null, (r, v) -> List.of(
                            "BEGIN DBMS_FGA.DISABLE_POLICY(" + target(r) + "); END;")),
                    query("rls.fgainverse", RLS_INVERSE, true, (r, v) -> "BEGIN DBMS_FGA.ADD_POLICY(" + target(r)
                            + ", audit_condition => " + literal(r.getOrDefault("CONDITION_TEXT", ""))
                            + ", enable => " + ("NO".equals(r.get("ENABLED")) ? "FALSE" : "TRUE") + "); END;"),
                    change("rls.unfga", OBJECT_DROP, RLS_NOTE, true, "POLICY_NAME", (r, v) -> List.of(
                            "BEGIN DBMS_FGA.DROP_POLICY(" + target(r) + "); END;")));
            case "rls.groups" -> List.of(
                    change("rls.gcreate", RLS_GROUP_NEW, RLS_NOTE, false, null, (r, v) -> List.of(
                            "BEGIN DBMS_RLS.CREATE_POLICY_GROUP(" + on(v) + ", policy_group => " + literal(v.get(2))
                                    + "); END;"), SCHEMA, TABLE, RLS_GROUP),
                    change("rls.gadd", RLS_GROUP_ADD, RLS_CREATE_NOTE, true, null, (r, v) -> List.of(
                            "BEGIN DBMS_RLS.ADD_GROUPED_POLICY(" + table(r) + ", policy_group => "
                                    + literal(r.get("POLICY_GROUP")) + ", policy_name => " + literal(v.get(0))
                                    + ", function_schema => " + literal(v.get(1)) + ", policy_function => "
                                    + literal(v.get(2)) + "); END;"), RLS_NAME, SCHEMA, RLS_FUNCTION),
                    change("rls.gdrop", OBJECT_DROP, RLS_NOTE, true, "POLICY_GROUP", (r, v) -> List.of(
                            "BEGIN DBMS_RLS.DELETE_POLICY_GROUP(" + table(r) + ", policy_group => "
                                    + literal(r.get("POLICY_GROUP")) + "); END;")));
            case "rls.contexts" -> List.of(
                    change("rls.cadd", RLS_CONTEXT_ADD, RLS_NOTE, false, null, (r, v) -> List.of(
                            "BEGIN DBMS_RLS.ADD_POLICY_CONTEXT(" + on(v) + ", namespace => " + literal(v.get(2))
                                    + ", attribute => " + literal(v.get(3)) + "); END;"),
                            SCHEMA, TABLE, RLS_CONTEXT, RLS_ATTRIBUTE),
                    change("rls.cdrop", OBJECT_DROP, RLS_NOTE, true, null, (r, v) -> List.of(
                            "BEGIN DBMS_RLS.DROP_POLICY_CONTEXT(" + table(r) + ", namespace => "
                                    + literal(r.get("CONTEXT_NAMESPACE")) + ", attribute => "
                                    + literal(r.get("ATTRIBUTE")) + "); END;")));
            default -> List.of();
        };
    }

    /** La funzione di una regola sta scritta come schema.funzione nella vista. */
    static String inverse(Map<String, String> row) {
        String[] function = row.get("FUNCTION_NAME").split("\\.", 2);
        String statements = String.join(",", java.util.stream.Stream.of("SEL:SELECT", "INS:INSERT", "UPD:UPDATE",
                "DEL:DELETE").map(x -> x.split(":")).filter(x -> "YES".equals(row.get(x[0]))).map(x -> x[1]).toList());
        String group = row.get("POLICY_GROUP");
        boolean grouped = group != null && !group.isEmpty() && !group.equals("SYS_DEFAULT");
        return "BEGIN DBMS_RLS." + (grouped ? "ADD_GROUPED_POLICY" : "ADD_POLICY") + "(" + target(row)
                + (grouped ? ", policy_group => " + literal(group) : "") + ", function_schema => "
                + literal(function[0]) + ", policy_function => " + literal(function[function.length - 1])
                + (statements.isEmpty() ? "" : ", statement_types => " + literal(statements)) + ", enable => "
                + ("NO".equals(row.get("ENABLED")) ? "FALSE" : "TRUE") + "); END;";
    }

    /**
     * La prova prima di attivare: la condizione che l'utente riceverà si calcola in una sessione a suo nome,
     * aperta per delega, senza la sua password.
     */
    static String preview(String owner, String table, String function, String user) {
        String who = "\"" + user.replace("\"", "") + "\"";
        return "-- 1. from this session: let your account open a session as the test user\n"
                + "ALTER USER " + who + " GRANT CONNECT THROUGH " + "<your_user>;\n\n"
                + "-- 2. connect as <your_user>[" + user + "] (your own password) and run:\n"
                + "SELECT " + function + "(" + literal(owner) + ", " + literal(table) + ") FROM dual;\n"
                + "SELECT * FROM \"" + owner.replace("\"", "") + "\".\"" + table.replace("\"", "")
                + "\" WHERE <condition returned above>;\n\n"
                + "-- 3. remove the delegation\n"
                + "ALTER USER " + who + " REVOKE CONNECT THROUGH <your_user>;";
    }

    private static InstanceAction grant(String verb, deer.client.db.admin.ToolText label) {
        return change("rls." + verb.toLowerCase(java.util.Locale.ROOT), label, RLS_NOTE, true, null, (r, v) -> List.of(
                verb + " SELECT ON \"" + r.get("OWNER").replace("\"", "\"\"") + "\".\""
                        + r.get("TABLE_NAME").replace("\"", "\"\"") + "\"" + (verb.equals("GRANT") ? " TO " : " FROM ")
                        + "\"" + v.get(0).replace("\"", "") + "\""), RLS_USER);
    }

    private static String table(Map<String, String> row) {
        return "object_schema => " + literal(row.get("OWNER")) + ", object_name => " + literal(row.get("TABLE_NAME"));
    }

    private static String on(List<String> v) {
        return "object_schema => " + literal(v.get(0)) + ", object_name => " + literal(v.get(1));
    }

    private static String rls(Map<String, String> row, String procedure, String extra) {
        return "BEGIN DBMS_RLS." + procedure + "(" + target(row) + extra + "); END;";
    }

    private static String target(Map<String, String> row) {
        return "object_schema => " + literal(row.get("OWNER")) + ", object_name => " + literal(row.get("TABLE_NAME"))
                + ", policy_name => " + literal(row.get("POLICY_NAME"));
    }

    /** La regola nuova o cambiata: il predicato si chiede alla funzione, poi si conta con quello. */
    static java.util.Optional<deer.client.db.admin.RuleProbe> probe(String action, Map<String, String> row,
            List<String> v) {
        String owner;
        String table;
        String function;
        switch (action) {
            case "rls.add" -> {
                owner = v.get(0);
                table = v.get(1);
                function = v.get(3);
            }
            case "rls.alter" -> {
                owner = row.get("OWNER");
                table = row.get("TABLE_NAME");
                function = v.get(0);
            }
            case "rls.gadd" -> {
                owner = row.get("OWNER");
                table = row.get("TABLE_NAME");
                function = v.get(1) + "." + v.get(2);
            }
            default -> {
                return java.util.Optional.empty();
            }
        }
        if (!owner.matches("[\\w$#]+") || !table.matches("[\\w$#]+") || !function.matches("[\\w$#.]+")) {
            return java.util.Optional.empty();
        }
        String total = "SELECT COUNT(*) FROM " + owner + "." + table;
        return java.util.Optional.of(new deer.client.db.admin.RuleProbe("SELECT " + function + "(" + literal(owner
                .toUpperCase(java.util.Locale.ROOT)) + ", " + literal(table.toUpperCase(java.util.Locale.ROOT))
                + ") FROM DUAL", total,
                predicate -> predicate == null || predicate.isBlank() ? total
                        : total + " WHERE (" + predicate + "\n)"));
    }
}
