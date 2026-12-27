package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La ricerca negli script legge una riga alla volta e si ferma appena può. */
class ScriptSearchTest {
    private static final ScriptSearch.Query SELECT = new ScriptSearch.Query("SELECT", false, false, false);

    @Test
    void oltreIlLimiteSiFermaSenzaLeggereTuttoIlFile(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("a.sql"), "SELECT 1;\n".repeat(500_000));
        Files.writeString(dir.resolve("b.sql"), "SELECT 2;\n");
        // L'annullamento si guarda a ogni riga: quante volte dice quante righe si sono lette.
        AtomicInteger asked = new AtomicInteger();
        var r = ScriptSearch.search(dir, SELECT, () -> {
            asked.incrementAndGet();
            return false;
        });
        assertEquals(ScriptSearch.MAX_HITS, r.hits().size());
        assertTrue(r.truncated());
        assertEquals(1, r.files());
        assertEquals(ScriptSearch.MAX_HITS, r.hits().getLast().line());
        assertTrue(asked.get() < ScriptSearch.MAX_HITS + 20, "righe lette: " + asked.get());
    }

    @Test
    void conEsattamenteIlLimiteLElencoNonETroncato(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("a.sql"), "SELECT 1;\n".repeat(ScriptSearch.MAX_HITS) + "-- fine\n");
        Files.writeString(dir.resolve("b.sql"), "-- niente\n");
        var r = ScriptSearch.search(dir, SELECT, () -> false);
        assertEquals(ScriptSearch.MAX_HITS, r.hits().size());
        assertFalse(r.truncated());
        assertEquals(2, r.files());
        // La corrispondenza di troppo può stare nel file dopo.
        Files.writeString(dir.resolve("b.sql"), "-- niente\nselect 2;\n");
        assertTrue(ScriptSearch.search(dir, SELECT, () -> false).truncated());
    }

    @Test
    void lAnnullamentoFermaLaLetturaDentroIlPrimoFile(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("a.sql"), "SELECT 1;\n".repeat(1000));
        Files.writeString(dir.resolve("b.sql"), "SELECT 2;\n");
        AtomicInteger asked = new AtomicInteger();
        var r = ScriptSearch.search(dir, SELECT, () -> asked.incrementAndGet() > 100);
        assertTrue(r.hits().size() < 100, "righe trovate: " + r.hits().size());
        assertTrue(r.hits().stream().allMatch(h -> h.file().endsWith("a.sql")));
        assertFalse(r.truncated());
    }

    @Test
    void rigaEColonnaSiContanoDaUnoConOgniFineRiga(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("a.sql"), "-- è\r\n\r\n  à select 1;\n\nSELECT 2;");
        var hits = ScriptSearch.search(dir, SELECT, () -> false).hits();
        assertEquals(List.of(3, 5), hits.stream().map(ScriptSearch.Hit::line).toList());
        assertEquals(List.of(5, 1), hits.stream().map(ScriptSearch.Hit::column).toList());
        assertEquals("à select 1;", hits.getFirst().preview());
    }

    @Test
    void unByteNonUtf8DopoUnaCorrispondenzaNonLaRaddoppia(@TempDir Path dir) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.writeBytes("SELECT 1;\n".getBytes(StandardCharsets.US_ASCII));
        // Oltre il primo blocco letto, così la corrispondenza è già nell'elenco quando arriva l'errore.
        bytes.writeBytes("-- riga\n".repeat(5000).getBytes(StandardCharsets.US_ASCII));
        bytes.writeBytes("SELECT 'citt\u00e0';\n".getBytes(StandardCharsets.ISO_8859_1));
        Files.writeString(dir.resolve("a.sql"), "SELECT 0;\n");
        Files.write(dir.resolve("b.sql"), bytes.toByteArray());
        var r = ScriptSearch.search(dir, SELECT, () -> false);
        assertEquals(List.of("SELECT 0;", "SELECT 1;", "SELECT 'citt\u00e0';"),
                r.hits().stream().map(ScriptSearch.Hit::preview).toList());
        assertEquals(List.of(1, 1, 5002), r.hits().stream().map(ScriptSearch.Hit::line).toList());
        assertEquals(2, r.files());
        assertFalse(r.truncated());
    }

    @Test
    void conParoleInterePureLeLettereNonAsciiFannoParteDellaParola(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("colonne.sql"), String.join("\n", "SELECT 1 AS unit;", "SELECT 2 AS unit\u00e0;",
                "SELECT 3 AS \u57dfunit;", "SELECT 4 AS unit_iva;", "SELECT 5 AS unit2;",
                "SELECT 6 AS \u00e8unit;", "SELECT 7 AS unit\u03b1;", "SELECT 8 AS UNIT;", ""));
        for (boolean regex : new boolean[] {false, true}) {
            var any = new ScriptSearch.Query("unit", false, regex, true);
            assertEquals(List.of(1, 8), ScriptSearch.search(dir, any, () -> false).hits().stream()
                    .map(ScriptSearch.Hit::line).toList());
            var exact = new ScriptSearch.Query("unit", true, regex, true);
            assertEquals(List.of(1), ScriptSearch.search(dir, exact, () -> false).hits().stream()
                    .map(ScriptSearch.Hit::line).toList());
        }
    }
}
