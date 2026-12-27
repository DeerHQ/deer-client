package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Collection;
import java.util.List;
import org.fxmisc.richtext.model.ReadOnlyStyledDocument;
import org.fxmisc.richtext.model.SegmentOps;
import org.fxmisc.richtext.model.TextOps;
import org.junit.jupiter.api.Test;

class PlainDocumentTest {
    private static final TextOps<String, Collection<String>> OPS = SegmentOps.styledTextOps();
    private static final Collection<String> PARAGRAPH = List.of("par");
    private static final Collection<String> STYLE = List.of("stile");

    private static void sameAsRichTextFx(String text) {
        assertEquals(ReadOnlyStyledDocument.fromString(text, PARAGRAPH, STYLE, OPS),
                PlainDocument.of(text, PARAGRAPH, STYLE, OPS), () -> "testo: " + text.replace("\r", "\\r")
                        .replace("\n", "\\n"));
    }

    @Test
    void ilDocumentoEUgualeAQuelloDiReplaceText() {
        for (String text : List.of("", "a", "\n", "\r", "\r\n", "\n\r", "\r\r\n", "a\nb", "a\r\nb\rc\n",
                "riga\n\n\nfine", "\r\n\r\n", "fine con a capo\n", "SELECT 1;\r\nSELECT 2;\r")) {
            sameAsRichTextFx(text);
        }
    }

    @Test
    void unoScriptGrandeHaLeStesseRighe() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5000; i++) {
            sb.append("-- passo ").append(i).append(i % 3 == 0 ? "\r\n" : i % 3 == 1 ? "\n" : "\r");
        }
        sameAsRichTextFx(sb.toString());
    }
}
