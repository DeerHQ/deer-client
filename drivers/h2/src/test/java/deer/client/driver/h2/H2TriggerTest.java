package deer.client.driver.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import org.junit.jupiter.api.Test;

/** «Elimina» su un trigger. */
class H2TriggerTest {
    @Test
    void ilDropDiUnTriggerNonHaCascadeNeAltro() {
        assertEquals("DROP TRIGGER \"PUBLIC\".\"tocca\";",
                new H2Plugin().dropSql(new MetaNode(MetaKind.TRIGGER, "tocca", null, "PUBLIC", null, null, "clienti", true), true));
    }
}
