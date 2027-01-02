package deer.client.driver.oracle;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.DatabaseManagement;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * I parametri del server Oracle: quello in memoria ({@code v$system_parameter}) accanto a quello del
 * file dei parametri ({@code v$spparameter}), che si cambiano insieme o uno alla volta.
 */
final class OracleParameters implements DatabaseManagement {
    private static final String BOOLEAN = "TRUE,FALSE";

    @Override
    public boolean hasScopes() {
        return true;
    }

    @Override
    public List<Explanation> missingPermissions(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT COUNT(*) FROM session_privs WHERE privilege = 'ALTER SYSTEM'")) {
            return rs.next() && rs.getInt(1) > 0 ? List.of() : List.of(OracleText.NO_ALTER_SYSTEM.text());
        }
    }

    @Override
    public List<Setting> serverSettings(Connection c) throws SQLException {
        Map<String, String> file = new HashMap<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT name, value FROM "
                + "v$spparameter WHERE isspecified = 'TRUE' AND sid = '*' ORDER BY name, ordinal")) {
            while (rs.next()) {
                file.merge(rs.getString(1), String.valueOf(rs.getString(2)), (a, b) -> a + ", " + b);
            }
        }
        List<Setting> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT banner FROM v$version")) {
            if (rs.next()) {
                out.add(Setting.info("version", rs.getString(1)));
            }
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT name, value, type, "
                + "issys_modifiable, ismodified FROM v$system_parameter ORDER BY name, num")) {
            String last = null;
            while (rs.next()) {
                String name = rs.getString(1);
                if (name.equals(last)) {
                    continue;
                }
                last = name;
                String inUse = rs.getString(2) == null ? "" : rs.getString(2);
                String configured = file.getOrDefault(name, inUse);
                boolean changedInMemory = !"FALSE".equals(rs.getString(5));
                State state = file.containsKey(name) && configured.equalsIgnoreCase(inUse) ? State.APPLIED
                        : changedInMemory ? State.MEMORY_ONLY
                        : file.containsKey(name) ? State.PENDING : State.APPLIED;
                List<String> choices = rs.getInt(3) == 1 ? List.of(BOOLEAN.split(",")) : List.of();
                out.add(new Setting(name, configured, inUse, choices, true, "FALSE".equals(rs.getString(4)), state));
            }
        }
        return out;
    }

    @Override
    public List<String> instances(Connection c) throws SQLException {
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT instance_name FROM gv$instance ORDER BY inst_id")) {
            List<String> out = new ArrayList<>();
            while (rs.next()) {
                out.add(rs.getString(1));
            }
            return out.size() > 1 ? out : List.of();
        }
    }

    @Override
    public Change set(Setting parameter, String newValue, Scope scope) {
        return set(parameter, newValue, scope, "");
    }

    @Override
    public Change set(Setting parameter, String newValue, Scope scope, String instance) {
        String name = parameter.id();
        if (!name.matches("[A-Za-z0-9_$]+")) {
            throw new IllegalArgumentException(name);
        }
        Scope where = parameter.restart() ? Scope.FILE : scope;
        String old = where == Scope.MEMORY ? parameter.inUse() : parameter.value();
        // I valori letti sono quelli dell'istanza collegata e del file comune: l'inverso vale per quella scelta.
        String sid = instance == null || instance.isBlank() ? "" : " SID = '" + instance.replace("'", "''") + "'";
        String back = old.isEmpty() && where == Scope.FILE
                ? "ALTER SYSTEM RESET " + name + " SCOPE = SPFILE" + sid
                : statement(name, old, where) + sid;
        return new Change(List.of(AdminStatement.of(statement(name, newValue, where) + sid)),
                List.of(AdminStatement.of(back)), parameter.restart(), false, null);
    }

    private static String statement(String name, String value, Scope scope) {
        String v = value == null ? "" : value.strip();
        String literal = v.matches("-?[0-9]+[KMGkmg]?|TRUE|FALSE|true|false|'[^']*'(\\s*,\\s*'[^']*')*") ? v
                : "'" + v.replace("'", "''") + "'";
        return "ALTER SYSTEM SET " + name + " = " + literal + " SCOPE = "
                + switch (scope) {
                    case MEMORY -> "MEMORY";
                    case FILE -> "SPFILE";
                    case BOTH -> "BOTH";
                };
    }
}
