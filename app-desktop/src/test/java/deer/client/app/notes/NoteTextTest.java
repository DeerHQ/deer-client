package deer.client.app.notes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class NoteTextTest {
    private static final String NOTE = """
            ## Importo
            In euro, **IVA inclusa**; vedi [il regolamento](https://example.org/regole).

            - mai negativo
            - `cliente_id` non conta
            """;

    @Test
    void ilRiassuntoELaPrimaRigaSenzaSegni() {
        assertEquals("Importo", NoteText.summary(NOTE, 40));
        assertEquals("In euro, IVA inclusa; v…", NoteText.summary("In euro, **IVA inclusa**; vedi sotto", 24));
    }

    @Test
    void ilTestoSempliceToglieIlMarkdownMaTieneIContenuti() {
        assertEquals("Importo\nIn euro, IVA inclusa; vedi il regolamento (https://example.org/regole).\n\n"
                + "- mai negativo\n- cliente_id non conta", NoteText.plain(NOTE));
    }

    @Test
    void lHtmlProteggeIlTestoEAmmetteSoloCollegamentiSicuri() {
        String html = NoteText.html(NOTE + "\n<script>alert(1)</script> [x](javascript:alert(1))");
        assertTrue(html.startsWith("<h5>Importo</h5>\n<p>In euro, <strong>IVA inclusa</strong>; vedi "
                + "<a href=\"https://example.org/regole\">il regolamento</a>.</p>\n<ul>\n<li>mai negativo</li>\n"
                + "<li><code>cliente_id</code> non conta</li>\n</ul>\n"), html);
        assertFalse(html.contains("<script>"), html);
        assertFalse(html.contains("href=\"javascript"), html);
        assertTrue(html.contains("&lt;script&gt;"), html);
    }

    @Test
    void neiNomiConIlTrattinoBassoNonCeCorsivo() {
        assertEquals("<p>usa cliente_id e data_ordine</p>\n", NoteText.html("usa cliente_id e data_ordine"));
        assertEquals("<p>un <em>corsivo</em></p>\n", NoteText.html("un _corsivo_"));
    }

    @Test
    void laCellaMarkdownStaSuUnaRiga() {
        assertEquals("a \\| b<br>c d", NoteText.markdownCell("a | b\n\nc\nd"));
    }
}
