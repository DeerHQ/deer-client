package deer.client.history;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class SecretStatementsTest {

    @Test
    void lePasswordNelleIstruzioniDeiMotoriSiMascherano() {
        assertEquals("CREATE USER ada WITH PASSWORD '***'", SecretStatements.mask("CREATE USER ada WITH PASSWORD 's3gr''eto'"));
        assertEquals("ALTER ROLE ada ENCRYPTED PASSWORD '***' VALID UNTIL '2030-01-01'",
                SecretStatements.mask("ALTER ROLE ada ENCRYPTED PASSWORD 'x' VALID UNTIL '2030-01-01'"));
        assertEquals("CREATE LOGIN ada WITH PASSWORD = '***', CHECK_POLICY = OFF",
                SecretStatements.mask("CREATE LOGIN ada WITH PASSWORD = 'P@ss', CHECK_POLICY = OFF"));
        assertEquals("ALTER USER ada IDENTIFIED BY '***'", SecretStatements.mask("ALTER USER ada IDENTIFIED BY Tiger1"));
        assertEquals("CREATE USER 'ada'@'%' IDENTIFIED WITH caching_sha2_password BY '***'",
                SecretStatements.mask("CREATE USER 'ada'@'%' IDENTIFIED WITH caching_sha2_password BY 'segreto'"));
        assertEquals("SET PASSWORD FOR 'ada'@'%' = '***'", SecretStatements.mask("SET PASSWORD FOR 'ada'@'%' = 'nuova'"));
        assertEquals("SET PASSWORD = PASSWORD('***')", SecretStatements.mask("SET PASSWORD = PASSWORD('vecchia')"));
    }

    @Test
    void unaColonnaChiamataPasswordNonCambia() {
        String sql = "SELECT id, password FROM utenti WHERE password IS NULL";
        assertEquals(sql, SecretStatements.mask(sql));
    }

    @Test
    void nullEVuotoRestanoTali() {
        assertNull(SecretStatements.mask(null));
        assertEquals("", SecretStatements.mask(""));
    }
}
