package deer.client.driver.oracle;

import deer.client.core.ExplainedSQLException;
import deer.client.core.Explanation;
import deer.client.db.advisor.InvisibleIndexes;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** L'indice invisibile di Oracle. Il nome porta un segno dell'utente: si cercano solo i propri. */
final class OracleInvisibleIndexes implements InvisibleIndexes {
    private static final String NAME = "(?:\"(?:[^\"]|\"\")+\"|[\\w$#]+)";
    /** Solo {@code CREATE INDEX [schema.]nome ON tabella (colonne)}: un indice unico vincolerebbe le scritture. */
    private static final Pattern CREATE = Pattern.compile("(?is)^\\s*CREATE\\s+INDEX\\s+(?:(" + NAME + ")\\s*\\.\\s*)?"
            + NAME + "\\s+ON\\s+((?:" + NAME + "\\s*\\.\\s*)?" + NAME + "\\s*\\([^;]*\\))\\s*;?\\s*$");
    private static final int SECONDS = 30;
    private static final int MISSING = 1418;

    /** Le tre istruzioni di una prova, senza database. */
    static Trial trial(String createIndexSql, String name, boolean online, long bytes) throws SQLException {
        Matcher m = CREATE.matcher(createIndexSql);
        if (!m.matches()) {
            throw new ExplainedSQLException(Explanation.of(OracleProblem.NO_TRIAL_INDEX));
        }
        String index = (m.group(1) == null ? "" : m.group(1) + ".") + name;
        String suffix = online ? " ONLINE" : "";
        // Senza attesa, una scrittura in corso farebbe fallire anche la rimozione.
        return new Trial(name, online, bytes, "ALTER SESSION SET DDL_LOCK_TIMEOUT = 60",
                "CREATE INDEX " + index + " ON " + m.group(2) + " INVISIBLE" + suffix,
                "ALTER SESSION SET OPTIMIZER_USE_INVISIBLE_INDEXES = TRUE", "DROP INDEX " + index + suffix);
    }

    @Override
    public Trial prepare(Connection connection, String createIndexSql) throws SQLException {
        String name = userPrefix(connection) + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Trial plain = trial(createIndexSql, name, false, -1);
        String ddl = plain.create().substring(0, plain.create().length() - " INVISIBLE".length());
        return trial(createIndexSql, name, online(connection), bytes(connection, ddl));
    }

    /** La creazione ONLINE è di Enterprise Edition e di Free; se non si sa, si fa senza. */
    private static boolean online(Connection connection) {
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT value FROM v$option WHERE parameter = 'Online Index Build'")) {
            return rs.next() && "TRUE".equalsIgnoreCase(rs.getString(1));
        } catch (SQLException e) {
            return false;
        }
    }

    /** Lo spazio secondo {@code DBMS_SPACE}, che vuole le statistiche della tabella. */
    private static long bytes(Connection connection, String ddl) throws SQLException {
        boolean auto = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try (CallableStatement cs = connection.prepareCall("{call DBMS_SPACE.CREATE_INDEX_COST(?, ?, ?)}")) {
            cs.setQueryTimeout(SECONDS);
            cs.setString(1, ddl);
            cs.registerOutParameter(2, Types.NUMERIC);
            cs.registerOutParameter(3, Types.NUMERIC);
            cs.execute();
            long allocated = cs.getLong(3);
            return allocated > 0 ? allocated : -1;
        } catch (SQLException e) {
            return -1;
        } finally {
            connection.rollback();
            connection.setAutoCommit(auto);
        }
    }

    private static String userPrefix(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT SYS_CONTEXT('USERENV', 'SESSION_USER') FROM DUAL")) {
            rs.next();
            return PREFIX + String.format("%06X", rs.getString(1).hashCode() & 0xFFFFFF) + "_";
        }
    }

    @Override
    public List<Leftover> leftovers(Connection connection) throws SQLException {
        String pattern = userPrefix(connection).replace("_", "\\_") + "%";
        List<Leftover> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT owner, index_name FROM all_indexes "
                + "WHERE index_name LIKE ? ESCAPE '\\' ORDER BY owner, index_name")) {
            ps.setQueryTimeout(SECONDS);
            ps.setString(1, pattern);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String owner = rs.getString(1);
                    String index = rs.getString(2);
                    out.add(new Leftover(owner, index,
                            "DROP INDEX \"" + owner.replace("\"", "\"\"") + "\"." + index));
                }
            }
        }
        return out;
    }

    @Override
    public boolean isMissingIndex(SQLException e) {
        return e.getErrorCode() == MISSING;
    }
}
