package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class MessagesTest {
    private static final Pattern KEY = Pattern.compile("(?:I18n\\.t|action)\\(\"([a-zA-Z.]+)\"");

    private static Properties bundle(String name) throws IOException {
        Properties p = new Properties();
        try (InputStream in = MessagesTest.class.getResourceAsStream("/deer/client/app/" + name)) {
            p.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p;
    }

    private static Set<String> usedKeys() throws IOException {
        Set<String> keys = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                Matcher m = KEY.matcher(Files.readString(f));
                while (m.find()) {
                    keys.add(m.group(1));
                }
            }
        }
        return keys;
    }

    /** L'interruttore «Solo lettura» sta nel menu Database: l'avviso lo dice con il nome che il menu ha lì. */
    @Test
    void lAvvisoDiSolaLetturaIndicaIlMenuCheHaIlComando() throws IOException {
        for (String suffix : java.util.List.of("", "_en", "_es", "_fr", "_de", "_pt")) {
            Properties p = bundle("messages" + suffix + ".properties");
            String blocked = p.getProperty("readonly.blocked");
            assertTrue(blocked.contains(p.getProperty("menu.database")), suffix + ": " + blocked);
            assertTrue(!blocked.contains(p.getProperty("menu.window")), suffix + ": " + blocked);
        }
    }

    @Test
    void ogniTestoUsatoEsisteInItalianoEInInglese() throws IOException {
        Properties it = bundle("messages.properties");
        Properties en = bundle("messages_en.properties");
        Set<String> missingIt = new TreeSet<>();
        Set<String> missingEn = new TreeSet<>();
        for (String k : usedKeys()) {
            if (!it.containsKey(k)) {
                missingIt.add(k);
            }
            if (!en.containsKey(k)) {
                missingEn.add(k);
            }
        }
        assertEquals(Set.of(), missingIt, "mancano in messages.properties");
        assertEquals(Set.of(), missingEn, "mancano in messages_en.properties");
    }

    @Test
    void italianoEIngleseHannoLeStesseChiavi() throws IOException {
        assertEquals(bundle("messages.properties").stringPropertyNames(),
                bundle("messages_en.properties").stringPropertyNames());
    }

    @Test
    void ogniAltraLinguaHaTutteLeChiaviDellItalianoESoloQuelle() throws IOException {
        Set<String> master = bundle("messages.properties").stringPropertyNames();
        for (String lang : I18n.LANGUAGES) {
            if (lang.equals("it") || lang.equals("en")) {
                continue;
            }
            Set<String> keys = bundle("messages_" + lang + ".properties").stringPropertyNames();
            Set<String> missing = new TreeSet<>(master);
            missing.removeAll(keys);
            Set<String> extra = new TreeSet<>(keys);
            extra.removeAll(master);
            assertEquals(Set.of(), missing, "mancano in messages_" + lang + ".properties");
            assertEquals(Set.of(), extra, "di troppo in messages_" + lang + ".properties");
        }
    }

    @Test
    void ogniLinguaHaGliStessiSegnapostoDellInglese() throws IOException {
        Properties en = bundle("messages_en.properties");
        Pattern placeholder = Pattern.compile("\\{\\d+}");
        for (String lang : I18n.LANGUAGES) {
            Properties other = bundle(lang.equals("it") ? "messages.properties" : "messages_" + lang + ".properties");
            Set<String> wrong = new TreeSet<>();
            for (String k : en.stringPropertyNames()) {
                if (other.containsKey(k) && !placeholders(placeholder, en.getProperty(k))
                        .equals(placeholders(placeholder, other.getProperty(k)))) {
                    wrong.add(k);
                }
            }
            assertEquals(Set.of(), wrong, "segnaposto diversi in " + lang);
        }
    }

    private static Set<String> placeholders(Pattern p, String text) {
        Set<String> out = new TreeSet<>();
        Matcher m = p.matcher(text);
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    @Test
    void ilSelettoreDellaLinguaMostraOgniLinguaColSuoNome() {
        assertEquals(java.util.List.of("it", "en", "es", "fr", "de", "pt"), I18n.LANGUAGES);
        assertEquals("Español", I18n.languageName("es"));
        assertEquals("Deutsch", I18n.languageName("de"));
        I18n.init("fr");
        assertEquals("Préférences", I18n.t("prefs.title"));
        I18n.init("zz");
        assertEquals("it", I18n.locale().getLanguage());
    }

    @Test
    void gliApostrofiRestanoNeiTestiFormattati() {
        I18n.init("it");
        assertTrue(I18n.t("conn.deleteText", "Negozio").contains("«Negozio»"));
        assertTrue(I18n.t("driver.consent", "Oracle", "x", "y", "z", "8").contains("dell'uso"));
    }

    /** Una riga sola nell'output, nel profilo e nel grafico, un file solo nel salvataggio automatico. */
    @Test
    void unaRigaEUnFileSonoAlSingolareInOgniLingua() {
        Object[][] expected = {
            {"it", "1 riga", "Calcolato su 1 riga", "Calcolato su tutte le 2 righe", "sulla 1 riga caricata", "1 script "},
            {"en", "1 row", "Computed on 1 row", "Computed on all 2 rows", "the 1 loaded row", "1 script "},
            {"es", "1 fila", "Calculado sobre 1 fila", "Calculado sobre las 2 filas", "la 1 fila cargada", "1 script "},
            {"fr", "1 ligne", "Calculé sur 1 ligne", "Calculé sur les 2 lignes", "la 1 ligne chargée", "1 script "},
            {"de", "1 Zeile", "Berechnet über 1 Zeile", "Berechnet über alle 2 Zeilen", "die 1 geladene Zeile", "1 Skript "},
            {"pt", "1 linha", "Calculado sobre 1 linha", "Calculado sobre todas as 2 linhas", "a 1 linha carregada", "1 script "}
        };
        for (Object[] row : expected) {
            I18n.init((String) row[0]);
            assertEquals(row[1], I18n.t("results.count", 1));
            for (String key : java.util.List.of("grid.chart.scope", "grid.profile.scope")) {
                String end = key.contains("profile") ? "." : "";
                assertEquals(row[2] + end, I18n.t(key + "All", 1));
                assertEquals(row[3] + end, I18n.t(key + "All", 2));
                String loaded = I18n.t(key + "Loaded", 1);
                assertTrue(loaded.contains(row[4] + ":") || loaded.contains(row[4] + " :"), loaded);
            }
            String saved = I18n.t("main.autoSaved", 1, "14:30");
            assertTrue(saved.contains((String) row[5]), saved);
        }
        I18n.init("it");
    }

    @Test
    void ilTestoSegueIlConteggioInOgniLingua() {
        Object[][] expected = {
            {"it", "0 righe modificate.", "1 riga modificata.", "2 righe modificate."},
            {"en", "0 rows changed.", "1 row changed.", "2 rows changed."},
            {"es", "0 filas modificadas.", "1 fila modificada.", "2 filas modificadas."},
            {"fr", "0 ligne modifiée.", "1 ligne modifiée.", "2 lignes modifiées."},
            {"de", "0 Zeilen geändert.", "1 Zeile geändert.", "2 Zeilen geändert."},
            {"pt", "0 linha alterada.", "1 linha alterada.", "2 linhas alteradas."},
        };
        try {
            for (Object[] e : expected) {
                I18n.init((String) e[0]);
                for (int n = 0; n < 3; n++) {
                    assertEquals(e[n + 1], I18n.t("data.saved", n), "in " + e[0]);
                }
            }
            I18n.init("fr");
            assertEquals("1 modification non enregistrée. L'abandonner ?", I18n.t("data.discardText", 1));
            I18n.init("it");
            assertEquals("C'è 1 modifica non salvata. Scartarla?", I18n.t("data.discardText", 1));
            assertEquals("clienti: 1 riga", I18n.t("object.rowCount", "clienti", "1"), "un conteggio già scritto");
        } finally {
            I18n.init("it");
        }
    }

    /** Un segnaposto scritto male resterebbe com'è, o farebbe fallire la finestra che lo mostra. */
    @Test
    void ogniTestoConDueFormeSiScriveInOgniLingua() throws IOException {
        try {
            for (String lang : I18n.LANGUAGES) {
                I18n.init(lang);
                Properties p = bundle(lang.equals("it") ? "messages.properties" : "messages_" + lang + ".properties");
                Set<String> wrong = new TreeSet<>();
                for (String k : p.stringPropertyNames()) {
                    if (!Pattern.compile("\\{\\d+\\|").matcher(p.getProperty(k)).find()) {
                        continue;
                    }
                    for (int n = 1; n < 3; n++) {
                        String text = I18n.t(k, n, n, n, n, n);
                        if (text.contains("{") || text.contains("|")) {
                            wrong.add(k);
                        }
                    }
                }
                assertEquals(Set.of(), wrong, "in " + lang);
            }
        } finally {
            I18n.init("it");
        }
    }
}
