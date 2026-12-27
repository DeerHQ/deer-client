package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import org.junit.jupiter.api.Test;

/** «Elimina» su un trigger. */
class OracleTriggerTest {
    @Test
    void ilDropDiUnTriggerNonHaCascadeNeAltro() {
        assertEquals("DROP TRIGGER \"ADA\".\"tocca\";",
                new OraclePlugin().dropSql(new MetaNode(MetaKind.TRIGGER, "tocca", null, "ADA", null, null, "clienti", true), true));
    }
}
