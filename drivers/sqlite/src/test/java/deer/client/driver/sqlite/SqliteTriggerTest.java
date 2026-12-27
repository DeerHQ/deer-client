package deer.client.driver.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import org.junit.jupiter.api.Test;

/** «Elimina» su un trigger. */
class SqliteTriggerTest {
    @Test
    void ilDropDiUnTriggerNonHaCascadeNeAltro() {
        assertEquals("DROP TRIGGER \"tocca\";",
                new SqlitePlugin().dropSql(new MetaNode(MetaKind.TRIGGER, "tocca", null, null, null, null, "clienti", true), true));
    }
}
