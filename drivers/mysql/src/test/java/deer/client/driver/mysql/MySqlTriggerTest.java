package deer.client.driver.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import org.junit.jupiter.api.Test;

/** «Elimina» su un trigger. */
class MySqlTriggerTest {
    @Test
    void ilDropDiUnTriggerNonHaCascadeNeAltro() {
        assertEquals("DROP TRIGGER `negozio`.`tocca`;",
                new MySqlPlugin().dropSql(new MetaNode(MetaKind.TRIGGER, "tocca", "negozio", null, null, null, "clienti", true), true));
        assertEquals("DROP TRIGGER `negozio`.`tocca`;",
                new MariaDbPlugin().dropSql(new MetaNode(MetaKind.TRIGGER, "tocca", "negozio", null, null, null, "clienti", true), true));
    }
}
