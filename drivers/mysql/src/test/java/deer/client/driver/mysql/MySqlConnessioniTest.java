package deer.client.driver.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Come MySQL e MariaDB si riconoscono e come si cambia una password scaduta: non serve un server. */
class MySqlConnessioniTest {
    private final MySqlPlugin mysql = new MySqlPlugin();
    private final MariaDbPlugin maria = new MariaDbPlugin();

    @Test
    void jdbcMysqlEDiEntrambiJdbcMariadbSoloDiMariaDb() {
        assertTrue(mysql.acceptsUrl("jdbc:mysql://h:3306/db"));
        assertTrue(maria.acceptsUrl("jdbc:mysql://h:3306/db"), "ambiguo di proposito: si chiede all'utente");
        assertTrue(maria.acceptsUrl("jdbc:mariadb://h/db"));
        assertFalse(mysql.acceptsUrl("jdbc:mariadb://h/db"));
        assertTrue(mysql.acceptsUrl("jdbc:mysql+srv://cluster/db"));
        assertEquals(List.of(3306), mysql.discoveryPorts());
        assertEquals(List.of(3306), maria.discoveryPorts());
    }

    @Test
    void nomiEImmaginiDistinguonoIDueMotori() {
        assertTrue(mysql.knownNames().containsAll(List.of("mysql", "mysql8", "mysql.8")));
        assertTrue(maria.knownNames().contains("mariadb"));
        assertFalse(mysql.knownNames().contains("mariadb"));
        assertTrue(mysql.dockerImages().containsAll(List.of("mysql", "bitnami/mysql")));
        assertTrue(maria.dockerImages().containsAll(List.of("mariadb", "bitnami/mariadb")));
    }

    @Test
    void iCodici1820E1862DiconoPasswordScaduta() {
        for (var plugin : List.of(mysql, maria)) {
            assertTrue(plugin.passwordExpired("HY000", 1862, "Your password has expired."));
            assertTrue(plugin.passwordExpired("HY000", 1820, "You must reset your password"));
            assertFalse(plugin.passwordExpired("28000", 1045, "Access denied"));
        }
    }

    @Test
    void mysqlCambiaLaPasswordNellaSessioneSandbox() {
        char[] nuova = ("fin'ta\\" + 8).toCharArray();
        assertEquals(Map.of("disconnectOnExpiredPasswords", "false", "useLocalSessionState", "true"),
                mysql.changePasswordProperties(nuova));
        assertEquals("ALTER USER USER() IDENTIFIED BY 'fin''ta\\\\8'",
                mysql.changePasswordSql("ada", nuova).orElseThrow());
        assertTrue(mysql.canChangeExpiredPassword());
    }

    @Test
    void mariaDbRiconosceLaPasswordScadutaMaNonLaCambia() {
        assertTrue(maria.changePasswordProperties(new char[] {'x'}).isEmpty());
        assertTrue(maria.changePasswordSql("ada", new char[] {'x'}).isEmpty());
        assertFalse(maria.canChangeExpiredPassword());
    }
}
