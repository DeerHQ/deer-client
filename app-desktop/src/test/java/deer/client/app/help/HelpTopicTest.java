package deer.client.app.help;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.I18n;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Le ancore dell'aiuto restano vere: ogni argomento usato nel codice porta a
 * una sezione che c'è nel manuale, e ogni titolo di finestra scritto nel
 * codice ha la sua sezione.
 */
class HelpTopicTest {
    private static final Pattern USED = Pattern.compile("HelpTopic\\.([A-Z][A-Z_]+)\\b");
    /** I titoli scritti nel codice: dialoghi e finestre degli strumenti. */
    private static final Pattern TITLE = Pattern.compile("(?:setTitle|ToolWindow\\.open|AnalysisStyles\\.window"
            + "|AdminWindows\\.open|WritingWindows\\.open|Request\\.of)\\(\\s*I18n\\.t\\(\"([a-zA-Z0-9.]+)\"");

    private static String sources() throws IOException {
        StringBuilder all = new StringBuilder();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                all.append(Files.readString(f)).append('\n');
            }
        }
        return all.toString();
    }

    @Test
    void ogniArgomentoHaLaSuaSezioneNelManuale() {
        Manual manual = Manual.load("it");
        Set<String> missing = new TreeSet<>();
        for (HelpTopic t : HelpTopic.values()) {
            if (manual.byTitle(t.heading()).isEmpty()) {
                missing.add(t + " → «" + t.heading() + "»");
            }
        }
        assertEquals(Set.of(), missing, "titoli che il manuale non ha più");
        assertEquals(HelpTopic.values().length, Arrays.stream(HelpTopic.values()).map(HelpTopic::id).distinct().count(),
                "identificativi ripetuti");
        assertEquals(Optional.of(HelpTopic.DATA_COMPARE), HelpTopic.byId("confronto-dati"));
    }

    @Test
    void ogniArgomentoUsatoNelCodiceEsisteNelManuale() throws IOException {
        Manual manual = Manual.load("it");
        Matcher m = USED.matcher(sources());
        Set<String> used = new TreeSet<>();
        while (m.find()) {
            used.add(m.group(1));
        }
        assertTrue(used.size() > 50, "argomenti usati: " + used.size());
        Set<String> names = new HashSet<>(Arrays.stream(HelpTopic.values()).map(Enum::name).toList());
        for (String u : used) {
            assertTrue(names.contains(u), "argomento sconosciuto: " + u);
            HelpTopic t = HelpTopic.valueOf(u);
            assertTrue(manual.byTitle(t.heading()).isPresent(), u + ": manca «" + t.heading() + "» nel manuale");
        }
    }

    @Test
    void ogniTitoloDiFinestraHaUnArgomento() throws IOException {
        Matcher m = TITLE.matcher(sources());
        Set<String> missing = new TreeSet<>();
        int n = 0;
        while (m.find()) {
            n++;
            String key = m.group(1);
            if (!HelpContext.TITLES.containsKey(key) && !HelpContext.NO_TOPIC.contains(key)) {
                missing.add(key);
            }
        }
        assertTrue(n > 80, "titoli trovati: " + n);
        assertEquals(Set.of(), missing, "titoli di finestre senza argomento in HelpContext.TITLES");
    }

    @Test
    void leChiaviDeiTitoliEsistonoInOgniLingua() throws IOException {
        for (String lang : I18n.LANGUAGES) {
            Properties p = new Properties();
            String name = lang.equals("it") ? "messages.properties" : "messages_" + lang + ".properties";
            try (InputStream in = HelpTopicTest.class.getResourceAsStream("/deer/client/app/" + name)) {
                p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
            Set<String> missing = new TreeSet<>(HelpContext.TITLES.keySet());
            missing.removeIf(p::containsKey);
            assertEquals(Set.of(), missing, name);
        }
    }

    @Test
    void ilTitoloDellaFinestraPortaAllaSezione() {
        I18n.init("it");
        assertEquals(Optional.of(HelpTopic.DATA_COMPARE), HelpContext.byTitle("Confronto dei dati"));
        assertEquals(Optional.of(HelpTopic.BACKUP), HelpContext.byTitle("Backup · negozio"));
        assertEquals(Optional.of(HelpTopic.ANALYSIS), HelpContext.byTitle("Mappa del database · main"));
        assertEquals(Optional.of(HelpTopic.NEW_CONNECTION), HelpContext.byTitle("Connessione"));
        assertEquals(Optional.empty(), HelpContext.byTitle("Una finestra che non esiste"));
    }

    @Test
    void iCollegamentiAlRepository() {
        assertEquals(Help.REPOSITORY + "INSTALLATION.md", Help.repositoryUrl("../INSTALLATION.md"));
        assertEquals(Help.REPOSITORY + "ARCHITECTURE.md#dove-stanno-i-dati",
                Help.repositoryUrl("../ARCHITECTURE.md#dove-stanno-i-dati"));
        assertEquals(Help.REPOSITORY + "docs/negozio.sql", Help.repositoryUrl("negozio.sql"));
    }
}
