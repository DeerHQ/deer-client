package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;

/**
 * Il glossario delle traduzioni (docs/GLOSSARIO.md) e i file dei testi dicono
 * la stessa cosa: ogni chiave elencata accanto a un termine ha, in ogni lingua,
 * proprio la parola della tabella.
 */
class GlossarioTest {
    private static final List<String> LANGUAGES = List.of("it", "en", "es", "fr", "de", "pt");

    private static Properties bundle(String language) throws IOException {
        String name = language.equals("it") ? "messages.properties" : "messages_" + language + ".properties";
        Properties p = new Properties();
        try (InputStream in = GlossarioTest.class.getResourceAsStream("/deer/client/app/" + name)) {
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p;
    }

    /** Le righe delle tabelle del glossario con le chiavi: concetto, chiavi, una parola per lingua. */
    private static List<String[]> rows() throws IOException {
        List<String[]> rows = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of("../docs/GLOSSARIO.md"), StandardCharsets.UTF_8)) {
            if (!line.startsWith("| ") || !line.contains("`")) {
                continue;
            }
            String[] cells = line.substring(1, line.length() - 1).split("\\|");
            for (int i = 0; i < cells.length; i++) {
                cells[i] = cells[i].strip();
            }
            rows.add(cells);
        }
        return rows;
    }

    @Test
    void ogniChiaveDelGlossarioHaLaParolaScelta() throws IOException {
        List<String[]> rows = rows();
        assertTrue(rows.size() > 30, "il glossario ha troppo poche righe: " + rows.size());
        List<String> wrong = new ArrayList<>();
        for (int l = 0; l < LANGUAGES.size(); l++) {
            Properties texts = bundle(LANGUAGES.get(l));
            for (String[] row : rows) {
                assertEquals(2 + LANGUAGES.size(), row.length, "riga del glossario: " + String.join(" | ", row));
                String word = row[2 + l];
                for (String key : row[1].replace("`", "").split(",\\s*")) {
                    String actual = texts.getProperty(key);
                    if (!word.equals(actual)) {
                        wrong.add(LANGUAGES.get(l) + " " + key + ": «" + actual + "» invece di «" + word + "» ("
                                + row[0] + ")");
                    }
                }
            }
        }
        assertEquals(List.of(), wrong);
    }
}
