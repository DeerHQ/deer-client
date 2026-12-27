package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Il testo di un'istruzione ridotto a una riga: come togliendo gli spazi da tutto il testo, leggendone l'inizio. */
class OneLineTest {
    @Test
    void spaziEACapoDiventanoUnoSpazio() {
        assertEquals("SELECT * FROM t", OneLine.of("\n  SELECT *\r\n\tFROM   t  ", 100));
        assertEquals("", OneLine.of(null, 100));
        assertEquals("", OneLine.of(" \n\t ", 100));
    }

    @Test
    void ciòCheNonCiStaFinisceConIPuntini() {
        assertEquals("abcde", OneLine.of("abcde", 5));
        assertEquals("abcd…", OneLine.of("abcdef", 5));
        assertEquals("abcde", OneLine.of("abcde   \n", 5), "gli spazi in fondo non contano");
        assertEquals("abc…", OneLine.of("abc😀def", 5), "un carattere fatto di due non si taglia a metà");
        assertEquals("abc😀…", OneLine.of("abc😀def", 6));
    }

    @Test
    void daLoStessoRisultatoDiTogliereGliSpaziDaTuttoIlTesto() {
        List<String> pieces = List.of(" ", "\t", "\n", "\r\n", "\f", "\u000B", "\u00A0", "\u2003", "\u001C", "a", "bc", "è");
        Random random = new Random(106);
        for (int n = 0; n < 20_000; n++) {
            StringBuilder text = new StringBuilder();
            for (int i = random.nextInt(12); i > 0; i--) {
                text.append(pieces.get(random.nextInt(pieces.size())));
            }
            assertEquals(text.toString().strip().replaceAll("\\s+", " "), OneLine.of(text.toString(), 100),
                    () -> text.chars().mapToObj(Integer::toHexString).toList().toString());
        }
    }

    @Test
    void diUnTestoLunghissimoSiLeggeSoloLInizio() {
        String dump = "INSERT ".repeat(1_500_000);
        // Dieci milioni di caratteri per centomila volte: leggendoli tutti servirebbero minuti.
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            for (int i = 0; i < 100_000; i++) {
                assertEquals(100, OneLine.of(dump, 100).length());
            }
        });
    }
}
