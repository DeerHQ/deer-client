package deer.client.driver.postgresql;

import deer.client.db.DatabaseCopy;
import deer.client.db.admin.AdminStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * La copia di un database PostgreSQL. La destinazione è il database della connessione scelta. Gli accessi sono i
 * ruoli con l'accesso, gli utenti i ruoli di gruppo e le appartenenze: solo quelli di proprietari e permessi.
 */
final class PostgresDatabaseCopy implements DatabaseCopy {

    /** I ruoli che possiedono oggetti o hanno permessi negli schemi copiati. */
    private static final String USED = "WITH s AS (SELECT oid, nspowner, nspacl FROM pg_catalog.pg_namespace "
            + "WHERE nspname = ANY (?)), used AS ("
            + "SELECT nspowner AS id FROM s UNION SELECT (aclexplode(nspacl)).grantee FROM s "
            + "UNION SELECT relowner FROM pg_catalog.pg_class WHERE relnamespace IN (SELECT oid FROM s) "
            + "UNION SELECT (aclexplode(relacl)).grantee FROM pg_catalog.pg_class "
            + "WHERE relnamespace IN (SELECT oid FROM s) "
            + "UNION SELECT proowner FROM pg_catalog.pg_proc WHERE pronamespace IN (SELECT oid FROM s)) ";

    private static String q(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    private static String literal(String text) {
        return "'" + text.replace("'", "''") + "'";
    }

    @Override
    public List<String> prepare(String database, List<String> schemas) {
        return schemas.stream().map(s -> "CREATE SCHEMA IF NOT EXISTS " + q(s) + ";").toList();
    }

    @Override
    public List<AdminStatement> accounts(Connection connection, String database, List<String> schemas)
            throws SQLException {
        boolean hashes;
        try (PreparedStatement ps = connection.prepareStatement("SELECT pg_catalog.has_column_privilege("
                + "'pg_catalog.pg_authid', 'rolpassword', 'SELECT')"); ResultSet rs = ps.executeQuery()) {
            hashes = rs.next() && rs.getBoolean(1);
        }
        String password = hashes
                ? "(SELECT a.rolpassword FROM pg_catalog.pg_authid a WHERE a.oid = r.oid)" : "NULL";
        List<AdminStatement> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(USED + "SELECT r.rolname, " + password
                + " FROM pg_catalog.pg_roles r WHERE r.oid IN (SELECT id FROM used) AND r.rolcanlogin "
                + "AND r.rolname !~ '^pg_' ORDER BY r.rolname")) {
            ps.setArray(1, connection.createArrayOf("text", schemas.toArray()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(login(rs.getString(1), rs.getString(2)));
                }
            }
        }
        return out;
    }

    static AdminStatement login(String name, String hash) {
        if (hash == null || hash.isEmpty()) {
            return AdminStatement.of("-- CREATE ROLE " + q(name).replaceAll("\\R", " ") + " LOGIN PASSWORD '"
                    + PLACEHOLDER + "';");
        }
        String secret = literal(hash);
        String head = guard(name) + "CREATE ROLE " + q(name) + " LOGIN PASSWORD ";
        String tail = "; END IF; END $deer$;";
        return new AdminStatement(head + secret + tail, head + AdminStatement.MASK + tail, List.of(secret));
    }

    private static String guard(String name) {
        return "DO $deer$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = " + literal(name)
                + ") THEN ";
    }

    @Override
    public List<AdminStatement> users(Connection connection, String database, List<String> schemas)
            throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(USED + "SELECT r.rolname FROM pg_catalog.pg_roles r "
                + "WHERE (r.oid IN (SELECT id FROM used) OR r.oid IN (SELECT m.roleid FROM "
                + "pg_catalog.pg_auth_members m WHERE m.member IN (SELECT id FROM used))) "
                + "AND NOT r.rolcanlogin AND r.rolname !~ '^pg_' ORDER BY r.rolname")) {
            ps.setArray(1, connection.createArrayOf("text", schemas.toArray()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(guard(rs.getString(1)) + "CREATE ROLE " + q(rs.getString(1))
                            + "; END IF; END $deer$;");
                }
            }
        }
        try (PreparedStatement ps = connection.prepareStatement(USED + "SELECT g.rolname, u.rolname "
                + "FROM pg_catalog.pg_auth_members m JOIN pg_catalog.pg_roles g ON g.oid = m.roleid "
                + "JOIN pg_catalog.pg_roles u ON u.oid = m.member WHERE m.member IN (SELECT id FROM used) "
                + "AND g.rolname !~ '^pg_' AND u.rolname !~ '^pg_' ORDER BY 1, 2")) {
            ps.setArray(1, connection.createArrayOf("text", schemas.toArray()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add("GRANT " + q(rs.getString(1)) + " TO " + q(rs.getString(2)) + ";");
                }
            }
        }
        // I permessi sugli oggetti li scrive lo script; qui quelli sugli schemi.
        try (PreparedStatement ps = connection.prepareStatement("SELECT n.nspname, a.privilege_type, r.rolname "
                + "FROM pg_catalog.pg_namespace n, aclexplode(n.nspacl) a LEFT JOIN pg_catalog.pg_roles r "
                + "ON r.oid = a.grantee WHERE n.nspname = ANY (?) AND a.grantee <> n.nspowner ORDER BY 1, 3, 2")) {
            ps.setArray(1, connection.createArrayOf("text", schemas.toArray()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add("GRANT " + rs.getString(2) + " ON SCHEMA " + q(rs.getString(1)) + " TO "
                            + (rs.getString(3) == null ? "PUBLIC" : q(rs.getString(3))) + ";");
                }
            }
        }
        return AdminStatement.of(out);
    }
}
