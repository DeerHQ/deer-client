package deer.client.driver.mysql;

import deer.client.db.DatabaseCopy;
import deer.client.db.admin.AdminStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** La copia di un database MySQL: gli account che hanno permessi su di esso e i loro permessi. */
final class MySqlDatabaseCopy implements DatabaseCopy {

    private static final Pattern HASH = Pattern.compile("(?i)\\bIDENTIFIED\\s+WITH\\s+\\S+\\s+AS\\s+"
            + "(0x[0-9A-F]+|'(?:[^'\\\\]|\\\\.|'')*')");

    private static String q(String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    @Override
    public String targetCatalog(String database) {
        return database;
    }

    @Override
    public List<String> prepare(String database, List<String> schemas) {
        return List.of("CREATE DATABASE IF NOT EXISTS " + q(database) + ";", "USE " + q(database) + ";");
    }

    /** Gli account, già nella forma {@code 'nome'@'host'}. */
    private static List<String> grantees(Connection connection, String database) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT grantee FROM "
                + "information_schema.schema_privileges WHERE table_schema = ? UNION SELECT grantee FROM "
                + "information_schema.table_privileges WHERE table_schema = ? ORDER BY 1")) {
            ps.setString(1, database);
            ps.setString(2, database);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    @Override
    public List<AdminStatement> accounts(Connection connection, String database, List<String> schemas)
            throws SQLException {
        try (Statement st = connection.createStatement()) {
            // L'impronta binaria si copia in esadecimale.
            st.execute("SET SESSION print_identified_with_as_hex = 1");
        } catch (SQLException e) {
            // Le versioni più vecchie non ce l'hanno: l'impronta è già testo.
        }
        List<AdminStatement> out = new ArrayList<>();
        for (String grantee : grantees(connection, database)) {
            String create = null;
            try (Statement st = connection.createStatement();
                    ResultSet rs = st.executeQuery("SHOW CREATE USER " + grantee)) {
                create = rs.next() ? rs.getString(1) : null;
            } catch (SQLException e) {
                // Senza il permesso resta il segnaposto.
            }
            out.add(user(grantee, create));
        }
        return out;
    }

    static AdminStatement user(String grantee, String create) {
        Matcher hash = create == null ? null : HASH.matcher(create);
        if (hash == null || !hash.find()) {
            return AdminStatement.of("-- CREATE USER " + grantee.replaceAll("\\R", " ") + " IDENTIFIED BY '"
                    + PLACEHOLDER + "';");
        }
        String secret = hash.group(1);
        String sql = create.replaceFirst("(?i)^CREATE USER(?! IF)", "CREATE USER IF NOT EXISTS") + ";";
        return new AdminStatement(sql, sql.replace(secret, AdminStatement.MASK), List.of(secret));
    }

    @Override
    public List<AdminStatement> users(Connection connection, String database, List<String> schemas)
            throws SQLException {
        List<String> out = new ArrayList<>();
        for (String grantee : grantees(connection, database)) {
            try (Statement st = connection.createStatement();
                    ResultSet rs = st.executeQuery("SHOW GRANTS FOR " + grantee)) {
                while (rs.next()) {
                    String grant = rs.getString(1);
                    // Solo i permessi su questo database, mai quelli di tutto il server.
                    if (grant.contains(" ON " + q(database) + ".") && !grant.contains("IDENTIFIED")) {
                        out.add(grant + ";");
                    }
                }
            } catch (SQLException e) {
                out.add("-- " + grantee + ": " + String.valueOf(e.getMessage()).replaceAll("\\R", " "));
            }
        }
        return AdminStatement.of(out);
    }
}
