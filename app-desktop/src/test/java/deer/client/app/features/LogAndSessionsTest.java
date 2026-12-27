package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.management.ThreadMXBean;
import deer.client.app.ui.OneLine;
import deer.client.db.ColumnInfo;
import java.lang.management.ManagementFactory;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class LogAndSessionsTest {
    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

    @Test
    void ilLogMostraTuttaLIstruzioneSuUnaRigaSola() {
        String sql = "\n  \n  SELECT *\r\n\tFROM clienti\n";
        QueryLogEntry e = QueryLogEntry.ok(NOW, "Negozio", sql, Duration.ofMillis(5), 3);
        assertEquals("SELECT * FROM clienti", e.oneLine());
        assertEquals(sql, e.sql());
        assertEquals("5 ms", e.durationText());
        assertEquals("1.50 s", QueryLogEntry.ok(NOW, "", "x", Duration.ofMillis(1500), 0).durationText());
        assertEquals("", QueryLogEntry.ok(NOW, "", null, Duration.ZERO, 0).oneLine());
    }

    @Test
    void diUnIstruzioneLunghissimaSiMostraSoloLInizio() {
        QueryLogEntry e = QueryLogEntry.ok(NOW, "", "SELECT 1;\r\n".repeat(100_000), Duration.ZERO, 0);
        assertEquals(OneLine.CELL, e.oneLine().length());
        assertTrue(e.oneLine().startsWith("SELECT 1; SELECT 1;") && e.oneLine().endsWith("…"), e.oneLine());
    }

    @Test
    void leAllocazioniDellAnteprimaNonCresconoConLaLunghezzaDelloScript() {
        long small = medianAllocatedBytes("SELECT 1;\r\n".repeat(100));
        long large = medianAllocatedBytes("SELECT 1;\r\n".repeat(100_000));
        System.out.println("oneLine, byte allocati (mediana): 100 righe " + small + ", 100.000 righe " + large);
        // Soglia larga: leggere 100.000 righe costa milioni di byte, la sola anteprima poche migliaia.
        assertTrue(large <= small + 16 * 1024, () -> "100 righe: " + small + " byte, 100.000 righe: " + large);
    }

    private static long medianAllocatedBytes(String sql) {
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        assumeTrue(threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled());
        QueryLogEntry entry = QueryLogEntry.ok(NOW, "", sql, Duration.ZERO, 0);
        long[] samples = new long[11];
        for (int i = -200; i < samples.length; i++) {
            long before = threads.getCurrentThreadAllocatedBytes();
            String line = entry.oneLine();
            long bytes = threads.getCurrentThreadAllocatedBytes() - before;
            assertEquals(OneLine.CELL, line.length());
            if (i >= 0) {
                samples[i] = bytes;
            }
        }
        Arrays.sort(samples);
        return samples[samples.length / 2];
    }

    @Test
    void ilFiltroCercaNelTestoNellaConnessioneENellErrore() {
        QueryLogEntry ok = QueryLogEntry.ok(NOW, "Negozio", "SELECT * FROM clienti", Duration.ZERO, 3);
        QueryLogEntry ko = QueryLogEntry.failed(NOW, "Magazzino", "DELETE FROM x", Duration.ZERO,
                "no such table: x");
        assertTrue(ok.matches("CLIENTI", false));
        assertTrue(ok.matches("negozio", false));
        assertTrue(ko.matches("such table", false));
        assertFalse(ok.matches("delete", false));
        assertFalse(ok.matches("", true));
        assertTrue(ko.matches("", true));
        assertTrue(ok.matches(null, false));
    }

    private static final List<ColumnInfo> SESSIONS = List.of(new ColumnInfo("PID", "int4", Types.INTEGER),
            new ColumnInfo("usename", "name", Types.VARCHAR), new ColumnInfo("Query", "text", Types.VARCHAR));

    @Test
    void laColonnaDellaQuerySiTrovaSenzaMaiuscole() {
        assertEquals(2, SessionRows.queryColumn(SESSIONS));
        assertEquals(0, SessionRows.indexOf(SESSIONS, "pid"));
        assertEquals(-1, SessionRows.indexOf(SESSIONS, null));
        assertEquals(-1, SessionRows.queryColumn(List.of(new ColumnInfo("id", "int", Types.INTEGER))));
    }

    @Test
    void ilFiltroDelleSessioniGuardaOgniCella() {
        List<List<Object>> rows = List.of(Arrays.asList(1, "ada", "SELECT 1"), Arrays.asList(2, "bob", null));
        assertEquals(1, SessionRows.filter(rows, "BOB").size());
        assertEquals(1, SessionRows.filter(rows, "select").size());
        assertEquals(2, SessionRows.filter(rows, " ").size());
    }

    @Test
    void ilDettaglioMetteLaQueryPrimaDelleAltreColonne() {
        String d = SessionRows.detail(SESSIONS, Arrays.asList(42, null, "SELECT pg_sleep(10)"));
        assertEquals("SELECT pg_sleep(10)\n\n-- PID: 42\n-- usename: NULL\n", d);
        assertEquals("", SessionRows.cell(List.of(1), 5));
    }

    @Test
    void rinominareUnaColonnaAggiornaGliElenchiSoloDoveCompareIntera() {
        assertEquals("comune, id", TableDesigner.replaceName("citta, id", "citta", "comune"));
        assertEquals("cittadino, id", TableDesigner.replaceName("cittadino, id", "citta", "comune"));
    }
}
