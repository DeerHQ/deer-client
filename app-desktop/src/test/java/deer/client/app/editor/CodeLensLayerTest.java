package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlStatement;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class CodeLensLayerTest {
    @Test
    void le_istruzioni_stanno_sulla_riga_della_loro_prima_riga_sql() {
        String text = "SELECT 1;\n\n-- nota\nSELECT 2\nFROM t;\n@set x = 1\nSELECT 3;";
        Map<Integer, SqlStatement> found = new TreeMap<>(CodeLensLayer.statements(text, SqlFlavor.POSTGRESQL));
        assertEquals(java.util.List.of(0, 3, 6), java.util.List.copyOf(found.keySet()));
        assertEquals("SELECT 2\nFROM t", found.get(3).text());
    }

    @Test
    void uno_script_lungo_da_la_stessa_riga_contata_a_mano() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 500; k++) {
            sb.append("-- passo ").append(k).append("\nUPDATE t SET a = ").append(k).append(";\n");
        }
        Map<Integer, SqlStatement> found = CodeLensLayer.statements(sb.toString(), SqlFlavor.POSTGRESQL);
        assertEquals(500, found.size());
        for (int k = 0; k < 500; k++) {
            assertEquals("UPDATE t SET a = " + k, found.get(2 * k + 1).text());
        }
    }
}
