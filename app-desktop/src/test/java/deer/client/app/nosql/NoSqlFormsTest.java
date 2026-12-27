package deer.client.app.nosql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class NoSqlFormsTest {
    @Test
    void campiDiUnaVoce() {
        assertEquals(Map.of("tipo", "login", "utente", "ada"),
                KeyValueWorkspace.fieldsOf("tipo=login, utente = ada").orElseThrow());
        assertEquals(Map.of("url", "a=b"), KeyValueWorkspace.fieldsOf("url=a=b").orElseThrow());
        assertTrue(KeyValueWorkspace.fieldsOf("").isEmpty());
        assertTrue(KeyValueWorkspace.fieldsOf("senza uguale").isEmpty());
        assertTrue(KeyValueWorkspace.fieldsOf("=valore").isEmpty());
    }

    @Test
    void proprietaDelDriver() {
        assertEquals(Map.of("authSource", "admin", "appName", "deer"),
                NoSqlConnectionDialog.parseProperties("# commento\nauthSource=admin\n\n appName = deer \n"));
        assertThrows(IllegalArgumentException.class, () -> NoSqlConnectionDialog.parseProperties("solo testo"));
    }

    @Test
    void cambiandoMotoreCambiaSoloLaPortaNonScrittaAMano() {
        assertEquals(27017, NoSqlConnectionDialog.portFor(0, 0, 27017));
        assertEquals(6379, NoSqlConnectionDialog.portFor(27017, 27017, 6379));
        assertEquals(7000, NoSqlConnectionDialog.portFor(7000, 27017, 6379));
    }
}
