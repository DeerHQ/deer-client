package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import org.junit.jupiter.api.Test;

/** «Elimina» su un trigger. */
class SqlServerTriggerTest {
    @Test
    void ilDropDiUnTriggerNonHaCascadeNeAltro() {
        assertEquals("DROP TRIGGER [dbo].[tocca];",
                new SqlServerPlugin().dropSql(new MetaNode(MetaKind.TRIGGER, "tocca", null, "dbo", null, null, "clienti", true), true));
    }
}
