package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.Settings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** La memoria stimata di un risultato e il limite oltre il quale la griglia chiede prima di caricare. */
class MemoriaDelRisultatoTest {

    /** Una pagina di {@code rows} righe con {@code columns} colonne di testo da {@code chars} caratteri. */
    private static List<List<Object>> page(int rows, int columns, int chars) {
        List<List<Object>> out = new ArrayList<>();
        for (int r = 0; r < rows; r++) {
            List<Object> row = new ArrayList<>();
            for (int c = 0; c < columns; c++) {
                row.add("v".repeat(chars));
            }
            out.add(row);
        }
        return out;
    }

    @Test
    void unRisultatoLargoArrivaAlLimiteConPocheRighe() {
        // 500 colonne da 200 caratteri: più di 100 KB a riga.
        List<List<Object>> wide = page(200, 500, 200);
        long perRow = ResultMemory.estimateRow(wide.getFirst());
        assertTrue(perRow > 100_000 && perRow < 400_000, "stima di una riga larga: " + perRow);
        ResultMemory memory = new ResultMemory(64);
        int pages = 0;
        while (!memory.exceeded()) {
            memory.add(wide);
            pages++;
        }
        assertTrue(pages >= 2 && pages <= 4, "pagine larghe prima del limite di 64 MB: " + pages);
        assertTrue(memory.megabytes() >= 64);
        // Le stesse 200 righe, strette, non ci si avvicinano nemmeno.
        ResultMemory narrow = new ResultMemory(64);
        for (int i = 0; i < 100; i++) {
            narrow.add(page(200, 3, 10));
        }
        assertFalse(narrow.exceeded(), "20.000 righe strette: " + narrow.megabytes() + " MB");
    }

    @Test
    void caricaComunqueConcedeUnAltroLimiteEPoiSiChiedeDiNuovo() {
        ResultMemory memory = new ResultMemory(1);
        List<List<Object>> page = page(100, 1, 2000);
        long size = ResultMemory.estimate(page);
        while (!memory.exceeded()) {
            memory.add(page);
        }
        long first = memory.bytes();
        assertTrue(first >= 1024 * 1024 && first < 1024 * 1024 + size);
        memory.allowMore();
        assertFalse(memory.exceeded());
        while (!memory.exceeded()) {
            memory.add(page);
        }
        assertTrue(memory.bytes() >= first + 1024 * 1024, "un altro limite intero oltre quello che c'era");
        assertTrue(memory.bytes() < first + 1024 * 1024 + size);
        memory.reset();
        assertEquals(0, memory.bytes());
        assertFalse(memory.exceeded());
    }

    @Test
    void senzaLimiteNonSiFermaMai() {
        ResultMemory memory = new ResultMemory(0);
        for (int i = 0; i < 50; i++) {
            memory.add(page(200, 50, 100));
        }
        assertFalse(memory.exceeded());
        assertEquals(0, memory.limitMegabytes());
        memory.allowMore();
        assertFalse(memory.exceeded());
    }

    @Test
    void laStimaContaIValoriPerQuelloCheSono() {
        assertEquals(0, ResultMemory.estimateValue(null));
        assertTrue(ResultMemory.estimateValue("a".repeat(1000)) >= 1000);
        assertTrue(ResultMemory.estimateValue("あ".repeat(1000)) >= 2000, "due byte a carattere fuori dal Latin-1");
        assertTrue(ResultMemory.estimateValue(new byte[4096]) >= 4096);
        assertTrue(ResultMemory.estimateValue(42) < 32);
        assertTrue(ResultMemory.estimateValue(new java.math.BigDecimal("12.50")) < 128);
        long nulls = ResultMemory.estimateRow(Arrays.asList(null, null, null));
        assertTrue(nulls > 0 && nulls < 128, "anche una riga di NULL occupa la sua lista");
        assertEquals(0, ResultMemory.estimateRow(null));
    }

    @Test
    void ilLimiteDellePreferenzeHaUnValorePredefinitoEdERistrettoAiValoriValidi() {
        assertEquals(ResultMemory.DEFAULT_LIMIT_MB, Settings.defaults().results().memoryMb());
        assertEquals(ResultMemory.DEFAULT_LIMIT_MB, new Settings.Results("yyyy-MM-dd", "yyyy-MM-dd HH:mm", 2000)
                .memoryMb(), "un file di una versione precedente non ha il limite");
        assertEquals(0, new Settings.Results("", "", 2000, 0).memoryMb(), "0 vuol dire senza limite");
        assertEquals(0, new Settings.Results("", "", 2000, -5).memoryMb());
        assertEquals(ResultMemory.MAX_LIMIT_MB, new Settings.Results("", "", 2000, Integer.MAX_VALUE).memoryMb());
        Settings s = Settings.defaults().withResults(new Settings.Results("yyyy-MM-dd", "yyyy-MM-dd HH:mm", 2000,
                512)).normalized();
        assertEquals(512, s.results().memoryMb());
    }
}
