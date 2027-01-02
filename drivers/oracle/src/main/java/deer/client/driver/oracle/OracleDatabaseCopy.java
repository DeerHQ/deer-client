package deer.client.driver.oracle;

import deer.client.db.DatabaseCopy;
import deer.client.db.admin.AdminStatement;
import deer.client.db.jobs.ServerJob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** La copia di schemi Oracle: gli utenti proprietari con l'impronta, i loro ruoli e privilegi. */
final class OracleDatabaseCopy implements DatabaseCopy {

    private static final Pattern VALUES = Pattern.compile("(?i)IDENTIFIED\\s+BY\\s+VALUES\\s+('(?:[^']|'')*')");

    private static String q(String name) {
        return "\"" + name.replace("\"", "") + "\"";
    }

    /** I proprietari degli schemi copiati e chi ha permessi sui loro oggetti. */
    private static Set<String> names(Connection connection, List<String> schemas) throws SQLException {
        Set<String> out = new LinkedHashSet<>(schemas);
        try (PreparedStatement ps = connection.prepareStatement("SELECT DISTINCT p.grantee FROM all_tab_privs p "
                + "JOIN all_users u ON u.username = p.grantee WHERE p.table_schema = ? ORDER BY 1")) {
            for (String schema : schemas) {
                ps.setString(1, schema);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(rs.getString(1));
                    }
                }
            }
        }
        return out;
    }

    @Override
    public List<AdminStatement> accounts(Connection connection, String database, List<String> schemas)
            throws SQLException {
        List<AdminStatement> out = new ArrayList<>();
        for (String name : names(connection, schemas)) {
            String ddl = null;
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT DBMS_METADATA.GET_DDL('USER', ?) FROM DUAL")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    ddl = rs.next() ? rs.getString(1) : null;
                }
            } catch (SQLException e) {
                // Senza il privilegio resta il segnaposto.
            }
            out.add(user(name, ddl));
        }
        return out;
    }

    static AdminStatement user(String name, String ddl) {
        Matcher hash = ddl == null ? null : VALUES.matcher(ddl);
        if (hash == null || !hash.find()) {
            return AdminStatement.of("-- CREATE USER " + q(name).replaceAll("\\R", " ") + " IDENTIFIED BY \""
                    + PLACEHOLDER + "\";");
        }
        String secret = hash.group(1);
        String sql = ddl.strip().replaceAll("[;/]\\s*$", "").strip();
        return new AdminStatement(sql + ";", sql.replace(secret, AdminStatement.MASK) + ";", List.of(secret));
    }

    @Override
    public List<AdminStatement> users(Connection connection, String database, List<String> schemas)
            throws SQLException {
        List<String> out = new ArrayList<>();
        for (String name : names(connection, schemas)) {
            for (String[] source : new String[][] {{"dba_sys_privs", "privilege"},
                    {"dba_role_privs", "granted_role"}}) {
                try (PreparedStatement ps = connection.prepareStatement("SELECT " + source[1] + " FROM " + source[0]
                        + " WHERE grantee = ? ORDER BY 1")) {
                    ps.setString(1, name);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            String what = source[0].equals("dba_role_privs") ? q(rs.getString(1)) : rs.getString(1);
                            out.add("GRANT " + what + " TO " + q(name) + ";");
                        }
                    }
                } catch (SQLException e) {
                    out.add("-- " + source[0] + ": " + String.valueOf(e.getMessage()).replaceAll("\\R", " "));
                }
            }
        }
        return AdminStatement.of(out);
    }

    @Override
    public boolean concerns(ServerJob job, String script, String database, List<String> schemas) {
        return schemas.stream().anyMatch(s -> s.equalsIgnoreCase(job.owner()));
    }
}
