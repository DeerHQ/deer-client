package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Il limite di righe di SQL Server: TOP dove si può, OFFSET ... FETCH dopo un ORDER BY. */
class SqlServerEsecuzioneTest {
    private final SqlServerPlugin plugin = new SqlServerPlugin();

    @Test
    void senzaOrderBySiMetteTopDopoLaSelect() {
        assertEquals("SELECT TOP (100) * FROM dbo.ordini WHERE id > 1",
                plugin.limitQuery("SELECT * FROM dbo.ordini WHERE id > 1;", 100));
        assertEquals("SELECT DISTINCT TOP (5) nome FROM t", plugin.limitQuery("SELECT DISTINCT nome FROM t", 5));
        assertEquals("WITH x AS (SELECT * FROM t) SELECT TOP (3) * FROM x",
                plugin.limitQuery("WITH x AS (SELECT * FROM t) SELECT * FROM x", 3));
    }

    @Test
    void conOrderBySiUsaOffsetFetchEIlDdlETransazionale() {
        assertEquals("SELECT * FROM t ORDER BY id\nOFFSET 0 ROWS FETCH NEXT 10 ROWS ONLY",
                plugin.limitQuery("SELECT * FROM t ORDER BY id", 10));
        assertTrue(plugin.transactionalDdl());
    }
}
