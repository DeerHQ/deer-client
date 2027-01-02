package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class OracleExternalDataTest {

    @Test
    void laTabellaEsternaHaRegistroScartoEApiciRaddoppiati() {
        String sql = OracleExternalData.create(Map.of("name", "vendite", "directory", "DATI", "file", "l'anno.csv",
                "delimiter", ";", "columns", "\"città\" VARCHAR2(100)\n\"giorno\" DATE"));
        assertTrue(sql.contains("LOGFILE 'VENDITE.log' BADFILE 'VENDITE.bad'"), sql);
        assertTrue(sql.contains("LOCATION ('l''anno.csv')"), sql);
        assertTrue(sql.contains("\"giorno\" CHAR DATE_FORMAT DATE"), sql);
    }
}
