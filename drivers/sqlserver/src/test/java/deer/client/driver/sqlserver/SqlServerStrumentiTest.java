package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.ColumnDef;
import java.sql.Types;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlServerStrumentiTest {
    private final SqlServerPlugin plugin = new SqlServerPlugin();

    @Test
    void sslDiventaEncryptETrustServerCertificate() {
        assertEquals(Map.of("encrypt", "true", "trustServerCertificate", "true"),
                plugin.sslProperties(new SslSettings(SslMode.REQUIRE, "", "", "")));
        assertEquals(Map.of("encrypt", "true", "trustServerCertificate", "false", "trustStore", "/ts.jks"),
                plugin.sslProperties(new SslSettings(SslMode.VERIFY_FULL, "/ts.jks", "", "")));
        assertEquals(Map.of("encrypt", "false"), plugin.sslProperties(new SslSettings(SslMode.DISABLE, "", "", "")));
    }

    @Test
    void lockEStatistiche() {
        assertTrue(plugin.locksQuery().orElseThrow().contains("sys.dm_tran_locks"));
        assertTrue(plugin.statsQuery().orElseThrow().contains("sys.dm_os_performance_counters"));
        assertTrue(plugin.backupTool().isEmpty(), "SQL Server non ha uno strumento di dump a riga di comando incluso");
    }

    @Test
    void iTipiPerLaCopia() {
        assertEquals("BIT", plugin.portableColumnType(Types.BOOLEAN, 0, 0));
        assertEquals("NVARCHAR(MAX)", plugin.portableColumnType(Types.VARCHAR, 100_000, 0));
        assertEquals("DATETIME2", plugin.portableColumnType(Types.TIMESTAMP, 0, 0));
        assertEquals("DECIMAL(38,13)", plugin.portableColumnType(Types.DECIMAL, 45, 20));
    }

    /** {@code datetime} arrotonda ai trecentesimi e {@code smalldatetime} ai minuti. */
    @Test
    void iDecimaliDiSecondoDiUnaColonna() {
        assertEquals(0, plugin.fractionDigits(column("datetime2", Types.TIMESTAMP, 19, 0)));
        assertEquals(7, plugin.fractionDigits(column("datetime2", Types.TIMESTAMP, 27, 7)));
        assertEquals(2, plugin.fractionDigits(column("datetime", Types.TIMESTAMP, 23, 3)));
        assertEquals(-1, plugin.fractionDigits(column("smalldatetime", Types.TIMESTAMP, 16, 0)));
    }

    private static ColumnDef column(String typeName, int type, int size, int scale) {
        return new ColumnDef("v", typeName, type, size, scale, true, null, false, "", 1);
    }
}
