package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Come Oracle si riconosce e come cambia una password scaduta: non serve un server. */
class OracleConnessioniTest {
    private final OraclePlugin plugin = new OraclePlugin();

    @Test
    void oracleSiRiconosceDaUrlNomiEImmagini() {
        assertTrue(plugin.acceptsUrl("jdbc:oracle:thin:@//h:1521/FREEPDB1"));
        assertFalse(plugin.acceptsUrl("jdbc:postgresql://h/db"));
        assertTrue(plugin.knownNames().containsAll(List.of("oracle", "oracle_thin")));
        assertTrue(plugin.dockerImages().containsAll(List.of("gvenzl/oracle-free", "gvenzl/oracle-xe",
                "container-registry.oracle.com/database/free")));
        assertEquals(List.of(1521), plugin.discoveryPorts());
        assertEquals("tnsnames", plugin.connectionFileFormats().getFirst().id());
    }

    @Test
    void ora28001EScadutaMa28002EUnAvviso() {
        assertTrue(plugin.passwordExpired("99999", 28001, "ORA-28001: the password has expired"));
        assertTrue(plugin.passwordExpired(null, 0, "IO Error: ORA-28001: la password è scaduta"));
        assertFalse(plugin.passwordExpired("99999", 28002, "ORA-28002: the password will expire within 7 days"));
        assertFalse(plugin.passwordExpired("72000", 1017, "ORA-01017: invalid username/password"));
    }

    @Test
    void ilDriverThinCambiaLaPasswordAllAccessoSenzaSql() {
        char[] nuova = ("finta" + 7).toCharArray();
        assertEquals(Map.of("oracle.jdbc.newPassword", "finta7"), plugin.changePasswordProperties(nuova));
        assertTrue(plugin.changePasswordSql("ada", nuova).isEmpty());
        assertTrue(plugin.canChangeExpiredPassword());
        assertEquals(Map.of(), plugin.changePasswordProperties(new char[0]));
    }
}
