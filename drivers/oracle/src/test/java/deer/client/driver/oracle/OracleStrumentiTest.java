package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import java.sql.Types;
import org.junit.jupiter.api.Test;

class OracleStrumentiTest {
    private final OraclePlugin plugin = new OraclePlugin();

    @Test
    void lockEStatisticheDalleVisteV() {
        assertTrue(plugin.locksQuery().orElseThrow().contains("v$lock"));
        assertTrue(plugin.statsQuery().orElseThrow().contains("v$sysstat"));
    }

    @Test
    void iTipiPerLaCopia() {
        assertEquals("NUMBER(1)", plugin.portableColumnType(Types.BOOLEAN, 0, 0));
        assertEquals("VARCHAR2(20)", plugin.portableColumnType(Types.VARCHAR, 20, 0));
        assertEquals("CLOB", plugin.portableColumnType(Types.LONGVARCHAR, 0, 0));
        assertEquals("NUMBER", plugin.portableColumnType(Types.NUMERIC, 0, -127));
        assertEquals("FLOAT(126)", plugin.portableColumnType(Types.FLOAT, 126, 0));
        assertEquals("TIMESTAMP", plugin.portableColumnType(Types.TIMESTAMP, 29, 6));
        assertEquals("TIMESTAMP(9)", plugin.portableColumnType(Types.TIMESTAMP, 11, 9));
        assertEquals("TIMESTAMP(9)", plugin.portableColumnType(Types.TIMESTAMP, 32, 12));
    }

    /** Fuori da un LOB Oracle non distingue un valore vuoto da {@code NULL}. */
    @Test
    void unValoreVuotoRestaSoloInUnLob() {
        assertFalse(plugin.keepsValue(column("VARCHAR2", Types.VARCHAR), ""));
        assertFalse(plugin.keepsValue(column("RAW", Types.VARBINARY), new byte[0]));
        assertTrue(plugin.keepsValue(column("CLOB", Types.CLOB), ""));
        assertTrue(plugin.keepsValue(column("BLOB", Types.BLOB), new byte[0]));
        assertTrue(plugin.keepsValue(column("VARCHAR2", Types.VARCHAR), " "));
        assertTrue(plugin.keepsValue(column("VARCHAR2", Types.VARCHAR), null));
    }

    private static ColumnDef column(String type, int jdbcType) {
        return new ColumnDef("v", type, jdbcType, 50, 0, true, null, false, "", 1, false, "");
    }
}
