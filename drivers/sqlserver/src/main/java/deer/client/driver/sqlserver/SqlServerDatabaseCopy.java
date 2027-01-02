package deer.client.driver.sqlserver;

import deer.client.db.DatabaseCopy;
import deer.client.db.admin.AdminStatement;
import deer.client.db.jobs.ServerJob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** La copia di un database SQL Server: database, schemi, accessi con l'impronta, utenti e ruoli. */
final class SqlServerDatabaseCopy implements DatabaseCopy {

    private static String q(String name) {
        return "[" + name.replace("]", "]]") + "]";
    }

    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    @Override
    public String targetCatalog(String database) {
        return database;
    }

    @Override
    public List<String> prepare(String database, List<String> schemas) {
        List<String> out = new ArrayList<>();
        out.add("IF DB_ID(" + n(database) + ") IS NULL CREATE DATABASE " + q(database) + ";");
        out.add("USE " + q(database) + ";");
        for (String schema : schemas) {
            out.add("IF SCHEMA_ID(" + n(schema) + ") IS NULL EXEC(" + n("CREATE SCHEMA " + q(schema)) + ");");
        }
        return out;
    }

    @Override
    public List<AdminStatement> accounts(Connection connection, String database, List<String> schemas)
            throws SQLException {
        List<AdminStatement> out = new ArrayList<>();
        // Senza il permesso di controllo del server l'impronta arriva vuota.
        String sql = "SELECT p.name, p.type, p.sid, CAST(LOGINPROPERTY(p.name, 'PasswordHash') AS varbinary(256)) "
                + "FROM " + q(database) + ".sys.database_principals d JOIN sys.server_principals p ON p.sid = d.sid "
                + "WHERE d.type IN ('S', 'U', 'G') AND d.principal_id > 4 AND p.type IN ('S', 'U', 'G') "
                + "AND p.name NOT LIKE '##%' ORDER BY p.name";
        try (PreparedStatement ps = connection.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(login(rs.getString(1), rs.getString(2).strip(), rs.getBytes(3), rs.getBytes(4)));
            }
        }
        return out;
    }

    /** L'accesso di destinazione: stesso SID, così gli utenti del database restano collegati. */
    static AdminStatement login(String name, String type, byte[] sid, byte[] hash) {
        String guard = "IF SUSER_ID(" + n(name) + ") IS NULL ";
        if (!type.equals("S")) {
            return AdminStatement.of(guard + "CREATE LOGIN " + q(name) + " FROM WINDOWS;");
        }
        if (hash == null || hash.length == 0) {
            return AdminStatement.of("-- CREATE LOGIN " + q(name).replaceAll("\\R", " ") + " WITH PASSWORD = '"
                    + PLACEHOLDER + "';");
        }
        String secret = "0x" + HexFormat.of().withUpperCase().formatHex(hash);
        String head = guard + "CREATE LOGIN " + q(name) + " WITH PASSWORD = ";
        String tail = " HASHED, SID = 0x" + HexFormat.of().withUpperCase().formatHex(sid) + ", CHECK_POLICY = OFF;";
        return new AdminStatement(head + secret + tail, head + AdminStatement.MASK + tail, List.of(secret));
    }

    @Override
    public List<AdminStatement> users(Connection connection, String database, List<String> schemas)
            throws SQLException {
        List<String> out = new ArrayList<>();
        String db = q(database) + ".sys.";
        String users = "SELECT d.name, d.type, p.name FROM " + db + "database_principals d "
                + "LEFT JOIN sys.server_principals p ON p.sid = d.sid "
                + "WHERE d.type IN ('S', 'U', 'G', 'R') AND d.principal_id > 4 AND d.is_fixed_role = 0 "
                + "AND d.name <> 'public' ORDER BY CASE d.type WHEN 'R' THEN 0 ELSE 1 END, d.name";
        try (PreparedStatement ps = connection.prepareStatement(users); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String name = rs.getString(1);
                String create = rs.getString(2).strip().equals("R") ? "CREATE ROLE " + q(name)
                        : "CREATE USER " + q(name)
                                + (rs.getString(3) == null ? " WITHOUT LOGIN" : " FOR LOGIN " + q(rs.getString(3)));
                out.add("IF DATABASE_PRINCIPAL_ID(" + n(name) + ") IS NULL " + create + ";");
            }
        }
        String members = "SELECT r.name, m.name FROM " + db + "database_role_members x "
                + "JOIN " + db + "database_principals r ON r.principal_id = x.role_principal_id "
                + "JOIN " + db + "database_principals m ON m.principal_id = x.member_principal_id "
                + "WHERE m.principal_id > 4 ORDER BY r.name, m.name";
        try (PreparedStatement ps = connection.prepareStatement(members); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add("ALTER ROLE " + q(rs.getString(1)) + " ADD MEMBER " + q(rs.getString(2)) + ";");
            }
        }
        // I permessi sugli oggetti li scrive lo script; qui quelli sul database e sugli schemi.
        String grants = "SELECT p.state_desc, p.permission_name, s.name, d.name FROM " + db
                + "database_permissions p JOIN " + db + "database_principals d "
                + "ON d.principal_id = p.grantee_principal_id LEFT JOIN " + db + "schemas s "
                + "ON p.class = 3 AND s.schema_id = p.major_id WHERE p.class IN (0, 3) AND d.principal_id > 4 "
                + "AND p.permission_name <> 'CONNECT' ORDER BY d.name, p.class, p.permission_name";
        try (PreparedStatement ps = connection.prepareStatement(grants); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String state = rs.getString(1);
                out.add((state.equals("DENY") ? "DENY " : "GRANT ") + rs.getString(2)
                        + (rs.getString(3) == null ? "" : " ON SCHEMA::" + q(rs.getString(3))) + " TO "
                        + q(rs.getString(4)) + (state.equals("GRANT_WITH_GRANT_OPTION") ? " WITH GRANT OPTION" : "")
                        + ";");
            }
        }
        return AdminStatement.of(out);
    }

    @Override
    public boolean concerns(ServerJob job, String script, String database, List<String> schemas) {
        return script.contains("@database_name = " + n(database));
    }
}
