package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SecondReadingTest {
    @Test
    void siRipeteSoloCiòCheLegge() {
        assertTrue(SecondReading.repeatable("select * from t"));
        assertTrue(SecondReading.repeatable("-- nota\n /* altra */ WITH a AS (SELECT 1) SELECT * FROM a"));
        assertTrue(SecondReading.repeatable("select 'delete; update' as [set] from t;"));
        assertFalse(SecondReading.repeatable("update t set a = 1"));
        assertFalse(SecondReading.repeatable("select * from t\ndelete from t"));
        assertFalse(SecondReading.repeatable("select 1; vacuum"));
        assertFalse(SecondReading.repeatable("select * into copia from t"));
        assertFalse(SecondReading.repeatable("exec dbo.carica"));
        assertFalse(SecondReading.repeatable("select nextval('s')"));
        assertFalse(SecondReading.repeatable("select next value for dbo.s"));
    }
}
