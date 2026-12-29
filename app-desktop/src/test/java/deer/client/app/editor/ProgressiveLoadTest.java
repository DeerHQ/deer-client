package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collection;
import java.util.List;
import java.util.Random;
import org.fxmisc.richtext.model.ReadOnlyStyledDocument;
import org.fxmisc.richtext.model.SegmentOps;
import org.fxmisc.richtext.model.StyledDocument;
import org.fxmisc.richtext.model.TextOps;
import org.junit.jupiter.api.Test;

/** I pezzi di un caricamento a pezzi, messi in fila, danno lo stesso documento del testo intero. */
class ProgressiveLoadTest {
    private static final TextOps<String, Collection<String>> OPS = SegmentOps.styledTextOps();
    private static final Collection<String> PARAGRAPH = List.of();
    private static final Collection<String> STYLE = List.of();

    private static void sameAsWhole(String text, int piece) {
        StyledDocument<Collection<String>, String, Collection<String>> joined = null;
        int start = 0;
        do {
            int end = ProgressiveLoad.cut(text, start, piece);
            assertTrue(end > start || text.isEmpty(), "un pezzo vuoto");
            assertTrue(end == text.length() || text.charAt(end - 1) == '\n' || text.charAt(end - 1) == '\r',
                    "un pezzo termina nel mezzo di una riga");
            if (end - start > piece + 1) {
                assertEquals(1, text.substring(start, end).lines().count(), "solo una riga può superare il limite");
            }
            ReadOnlyStyledDocument<Collection<String>, String, Collection<String>> doc =
                    PlainDocument.of(text.substring(start, end), PARAGRAPH, STYLE, OPS);
            joined = joined == null ? doc : joined.concat(doc);
            start = end;
        } while (start < text.length());
        String shown = text.replace("\r", "\\r").replace("\n", "\\n");
        assertEquals(PlainDocument.of(text, PARAGRAPH, STYLE, OPS), joined, () -> "pezzo " + piece + ": " + shown);
    }

    @Test
    void iPezziDannoLoStessoDocumento() {
        for (String text : List.of("", "a", "\n", "\r\n", "abc\r\ndef", "\r\r\n\n", "SELECT 1;\r\nSELECT 2;\r",
                "una riga lunga senza a capo")) {
            for (int piece = 1; piece <= 6; piece++) {
                sameAsWhole(text, piece);
            }
        }
    }

    @Test
    void testiCasuali() {
        Random random = new Random(263);
        String[] parts = {"a", "b", " ", "\n", "\r", "\r\n", "é", "😀"};
        for (int i = 0; i < 2000; i++) {
            StringBuilder sb = new StringBuilder();
            int n = random.nextInt(60);
            for (int j = 0; j < n; j++) {
                sb.append(parts[random.nextInt(parts.length)]);
            }
            sameAsWhole(sb.toString(), 1 + random.nextInt(12));
        }
    }

    @Test
    void unPezzoFinisceDopoUnACapo() {
        String text = "SELECT 1;\nSELECT 2;\nSELECT 3;\n";
        assertEquals(20, ProgressiveLoad.cut(text, 0, 25));
        assertEquals(text.length(), ProgressiveLoad.cut(text, 20, 25));
    }
}
