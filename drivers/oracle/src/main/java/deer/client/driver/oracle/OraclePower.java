package deer.client.driver.oracle;

import deer.client.db.admin.InstancePower;
import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

/**
 * La procedura di avvio e arresto del driver: {@code startup} e {@code shutdown} stanno nella
 * classe del driver, che si scarica a parte, quindi si chiamano per riflessione.
 */
final class OraclePower implements InstancePower {

    @Override
    public Map<String, String> preliminaryProperties() {
        return Map.of("prelim_auth", "true");
    }

    @Override
    public String affectedSql() {
        return "SELECT s.sid || ',' || s.serial# AS session_id, s.username, s.program, s.machine, s.status, "
                + "t.start_time AS transaction_start FROM v$session s LEFT JOIN v$transaction t "
                + "ON t.ses_addr = s.saddr WHERE s.type = 'USER' AND s.sid <> SYS_CONTEXT('USERENV', 'SID') "
                + "ORDER BY t.start_time NULLS LAST, s.sid";
    }

    @Override
    public List<String> startupSteps() {
        return List.of("STARTUP NOMOUNT", "ALTER DATABASE MOUNT", "ALTER DATABASE OPEN");
    }

    @Override
    public List<String> shutdownSteps(Mode mode) {
        return List.of("SHUTDOWN " + mode.name(), "ALTER DATABASE CLOSE NORMAL", "ALTER DATABASE DISMOUNT",
                "SHUTDOWN FINAL");
    }

    @Override
    public void startup(Connection c) throws SQLException {
        call(c, "startup", "DatabaseStartupMode", "NO_RESTRICTION");
    }

    @Override
    public void open(Connection c) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute("ALTER DATABASE MOUNT");
            st.execute("ALTER DATABASE OPEN");
        }
    }

    @Override
    public void shutdown(Connection c, Mode mode) throws SQLException {
        call(c, "shutdown", "DatabaseShutdownMode", mode.name());
        try (Statement st = c.createStatement()) {
            st.execute("ALTER DATABASE CLOSE NORMAL");
            st.execute("ALTER DATABASE DISMOUNT");
        }
        call(c, "shutdown", "DatabaseShutdownMode", "FINAL");
    }

    private static void call(Connection c, String method, String enumName, String value) throws SQLException {
        try {
            ClassLoader loader = c.getClass().getClassLoader();
            Class<?> api = Class.forName("oracle.jdbc.OracleConnection", true, loader);
            Class<?> modes = Class.forName("oracle.jdbc.OracleConnection$" + enumName, true, loader);
            Object mode = modes.getMethod("valueOf", String.class).invoke(null, value);
            api.getMethod(method, modes).invoke(c.unwrap(api), mode);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof SQLException refused) {
                throw refused;
            }
            throw new SQLException(String.valueOf(e.getCause()), e);
        } catch (ReflectiveOperationException e) {
            throw new SQLException("Il driver non offre " + method, e);
        }
    }
}
