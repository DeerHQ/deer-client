package deer.client.app.help;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Le traduzioni del manuale, quelle copiate dalla build nelle risorse:
 * l'italiano è il riferimento, e ogni traduzione ne segue sezioni e ancore.
 */
class ManualTranslationsTest {
    private static final Pattern ANCHOR = Pattern.compile("(?m)^<a id=\"([^\"]+)\"></a>$");
    private final Manual italian = Manual.load("it");

    private static String source(String language) throws IOException {
        try (InputStream in = Manual.class.getResourceAsStream(Manual.RESOURCES + "MANUALE_" + language + ".md")) {
            assertTrue(in != null, "manca MANUALE_" + language + ".md tra le risorse");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "es", "fr", "de", "pt"})
    void ogniTraduzioneHaLeAncoreDellItalianoNelloStessoOrdine(String language) throws IOException {
        List<String> declared = new ArrayList<>();
        Matcher m = ANCHOR.matcher(source(language).replace("\r\n", "\n"));
        while (m.find()) {
            declared.add(m.group(1));
        }
        assertEquals(italian.sections().stream().map(Manual.Section::slug).toList(), declared);
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "es", "fr", "de", "pt"})
    void ogniSezioneTradottaHaIBlocchiDellItaliano(String language) {
        Manual manual = Manual.load(language);
        assertFalse(manual.fallback());
        assertEquals(language, manual.language());
        assertEquals(italian.sections().size(), manual.sections().size());
        for (Manual.Section it : italian.sections()) {
            Manual.Section s = manual.sections().get(it.index());
            assertEquals(it.slug(), s.slug());
            assertEquals(it.level(), s.level(), s.title());
            assertEquals(it.chapter(), s.chapter(), s.title());
            assertFalse(manual.untranslated(s), "sezione non tradotta: " + it.title());
            // Stessi blocchi nello stesso ordine: un elenco, una tabella o un'immagine persi si vedono qui.
            assertEquals(kinds(it), kinds(s), "blocchi diversi dall'italiano in «" + it.title() + "»");
        }
        assertNotEquals(italian.home().text(), manual.home().text());
    }

    private static List<String> kinds(Manual.Section s) {
        return s.blocks().stream().map(b -> switch (b) {
            case Markdown.Heading h -> "titolo" + h.level();
            case Markdown.Items l -> "elenco di " + l.items().size();
            case Markdown.Table t -> "tabella " + t.header().size() + "x" + t.rows().size();
            case Markdown.Code c -> "codice " + c.text().lines().count();
            case Markdown.Image im -> "immagine " + im.source();
            default -> b.getClass().getSimpleName();
        }).toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "es", "fr", "de", "pt"})
    void iCollegamentiInterniDiOgniTraduzionePortanoAUnaSezione(String language) throws IOException {
        Manual manual = Manual.load(language);
        Matcher m = Pattern.compile("\\]\\(#([^)]+)\\)").matcher(source(language));
        int n = 0;
        while (m.find()) {
            assertTrue(manual.bySlug(m.group(1)).isPresent(), "collegamento interno senza sezione: #" + m.group(1));
            n++;
        }
        assertTrue(n > 10, "collegamenti interni trovati: " + n);
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "es", "fr", "de", "pt"})
    void ogniArgomentoPortaAllaSuaSezioneInOgniLingua(String language) {
        Manual manual = Manual.load(language);
        for (HelpTopic topic : HelpTopic.values()) {
            assertEquals(italian.of(topic).slug(), manual.of(topic).slug(), topic.id());
        }
        assertNotEquals(manual.home(), manual.of(HelpTopic.DATA_COMPARE));
    }

    @Test
    void laRicercaTrovaLeFunzioniPerParolaInOgniLingua() {
        assertEquals("backup-e-ripristino", first("en", "backup restore"));
        assertEquals("confrontare-i-dati-di-due-tabelle", first("en", "compare data tables"));
        assertEquals("backup-e-ripristino", first("es", "copia de seguridad restaurar"));
        assertEquals("backup-e-ripristino", first("fr", "sauvegarde restauration"));
        assertEquals("backup-e-ripristino", first("de", "sicherung wiederherstellung"));
        assertEquals("backup-e-ripristino", first("pt", "backup restauração"));
    }

    private static String first(String language, String query) {
        List<Manual.Hit> hits = Manual.load(language).search(query);
        assertFalse(hits.isEmpty(), language + ": nessun risultato per «" + query + "»");
        return hits.getFirst().section().slug();
    }

    @Test
    void unaSezioneCheLaTraduzioneNonHaRestaInItaliano() {
        String it = "# Manuale\n\nInizio.\n\n## Uno\n\nTesto uno.\n\n### Due\n\nTesto due.\n\n## Tre\n\nTesto tre.\n";
        String en = "<a id=\"manuale\"></a>\n# Manual\n\nStart.\n\n<a id=\"uno\"></a>\n## One\n\nText one.\n\n"
                + "<a id=\"tre\"></a>\n## Three\n\nText three.\n";
        Manual manual = new Manual("en", false, it, en);
        assertEquals(List.of("Manual", "One", "Due", "Three"),
                manual.sections().stream().map(Manual.Section::title).toList());
        assertEquals(List.of("manuale", "uno", "due", "tre"),
                manual.sections().stream().map(Manual.Section::slug).toList());
        assertTrue(manual.untranslated(manual.sections().get(2)));
        assertFalse(manual.untranslated(manual.sections().get(1)));
        // Il capitolo tiene insieme la sezione tradotta e quella rimasta in italiano.
        assertEquals(List.of("One", "Due"),
                manual.chapter(manual.sections().get(2)).stream().map(Manual.Section::title).toList());
        assertTrue(manual.bySlug("due").isPresent());
    }
}
