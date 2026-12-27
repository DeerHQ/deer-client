package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CountQueryTest {
    @Test
    void avvolgeLaQuerySenzaIlPuntoEVirgola() {
        assertEquals("SELECT COUNT(*) FROM (\nselect * from t -- fine\n) deer_count",
                CountQuery.wrap(" select * from t -- fine ; ".replace(" ; ", ";")).orElseThrow());
    }

    @Test
    void leModificheNonSiContano() {
        assertTrue(CountQuery.wrap("delete from t").isEmpty());
        assertTrue(CountQuery.wrap("").isEmpty());
    }
}
