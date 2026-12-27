package deer.client.app.help;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Il manuale vero, quello copiato dalla build nelle risorse. */
class ManualTest {
    private final Manual manual = Manual.load("it");

    @Test
    void sezioniECapitoli() {
        Manual.Section home = manual.home();
        assertEquals("Manuale di Deer Client", home.title());
        assertEquals(1, home.level());
        Manual.Section portable = manual.byTitle("Modalità portatile").orElseThrow();
        assertEquals(3, portable.level());
        Manual.Section start = manual.sections().get(portable.chapter());
        assertEquals("1. Primo avvio", start.title());
        List<Manual.Section> chapter = manual.chapter(portable);
        assertEquals(start, chapter.getFirst());
        assertTrue(chapter.contains(portable));
        assertTrue(chapter.stream().allMatch(s -> s.chapter() == start.index()));
        assertEquals(List.of(home), manual.chapter(home));
    }

    @Test
    void laRicercaTrovaLeFunzioniPerParola() {
        List<Manual.Hit> hits = manual.search("confronto dati");
        assertFalse(hits.isEmpty());
        assertTrue(hits.stream().limit(3).anyMatch(h -> h.section().title().equals("Confrontare i dati di due tabelle")),
                hits.toString());
        // Senza accenti e in maiuscolo.
        assertEquals("Modalità portatile", manual.search("MODALITA PORTATILE").getFirst().section().title());
        assertEquals("Dashboard personali", manual.search("dashboard tessere").getFirst().section().title());
        assertTrue(manual.search("parolachenoncè").isEmpty());
        assertTrue(manual.search("   ").isEmpty());
        Manual.Hit h = manual.search("tunnel").getFirst();
        assertFalse(h.snippet().isBlank());
        assertTrue(h.snippet().toLowerCase().contains("tunnel"), h.snippet());
    }

    @Test
    void iCollegamentiInterniPortanoAUnaSezione() {
        Matcher m = Pattern.compile("\\]\\(#([^)]+)\\)").matcher(String.join("\n",
                manual.sections().stream().map(s -> s.blocks().toString()).toList()));
        int n = 0;
        while (m.find()) {
            String slug = m.group(1);
            assertTrue(manual.bySlug(slug).isPresent(), "collegamento interno senza sezione: #" + slug);
            n++;
        }
        assertTrue(n > 10, "collegamenti interni trovati: " + n);
    }

    @Test
    void unaLinguaSenzaManualeUsaLItaliano() {
        Manual other = Manual.load("ja");
        assertTrue(other.fallback());
        assertEquals("it", other.language());
        assertEquals(manual.sections().size(), other.sections().size());
        assertFalse(manual.fallback());
        // Un nome di lingua che non è un codice non diventa un nome di file.
        assertTrue(Manual.load("../en").fallback());
    }

    @Test
    void leImmaginiCitateSonoNelleRisorse() {
        int images = 0;
        for (Manual.Section s : manual.sections()) {
            for (Markdown.Block b : s.blocks()) {
                if (b instanceof Markdown.Image im) {
                    images++;
                    assertTrue(Manual.class.getResource(Manual.RESOURCES + im.source()) != null, im.source());
                }
            }
        }
        assertTrue(images > 5);
    }
}
