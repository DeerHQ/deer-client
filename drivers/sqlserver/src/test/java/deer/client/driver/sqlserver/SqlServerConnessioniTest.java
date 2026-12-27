package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Come SQL Server si riconosce e che cosa sa di una password scaduta: non serve un server. */
class SqlServerConnessioniTest {
    private final SqlServerPlugin plugin = new SqlServerPlugin();

    @Test
    void sqlServerSiRiconosceDaUrlNomiEImmagini() {
        assertTrue(plugin.acceptsUrl("jdbc:sqlserver://h:1433;databaseName=x"));
        assertFalse(plugin.acceptsUrl("jdbc:jtds:sqlserver://h/x"), "jTDS non è il driver Microsoft");
        assertTrue(plugin.knownNames().containsAll(List.of("sqlserver", "mssql", "mssql_jdbc_ms_new", "sqlserver.ms")));
        assertTrue(plugin.dockerImages().containsAll(List.of("mcr.microsoft.com/mssql/server", "mssql/server")));
        assertEquals(List.of(1433), plugin.discoveryPorts());
    }

    @Test
    void lePasswordScaduteSiRiconosconoMaNonSiCambiano() {
        assertTrue(plugin.passwordExpired("S0001", 18487, "Login failed for user 'ada'. Reason: The password of the account has expired."));
        assertTrue(plugin.passwordExpired("S0001", 18488, "The password of the account must be changed."));
        assertFalse(plugin.passwordExpired("S0001", 18456, "Login failed for user 'ada'."));
        assertFalse(plugin.canChangeExpiredPassword(), "il driver JDBC di Microsoft non ha un modo");
    }
}
