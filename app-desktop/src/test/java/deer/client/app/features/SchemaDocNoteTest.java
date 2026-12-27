package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.SchemaDocumentation.Model;
import deer.client.db.TableInfo;
import java.util.List;
import org.junit.jupiter.api.Test;

class SchemaDocNoteTest {
    /** Una nota sullo schema, una sulla tabella ordini e una sulla colonna importo. */
    private static final SchemaDocumentation.Notes NOTES = (table, column) -> {
        if (table == null) {
            return "## Vendite\nLo schema delle vendite.";
        }
        if (table.equals("ordini") && column == null) {
            return "Un ordine per riga; <b>mai</b> cancellati.";
        }
        return table.equals("ordini") && "importo".equals(column) ? "In euro, **IVA inclusa**.\n\nMai negativo." : "";
    };

    private static Model model() {
        TableInfo clienti = Fixtures.clienti("dev");
        TableInfo ordini = Fixtures.ordini("dev");
        return new Model("dev", "Prove", List.of(ordini, clienti), List.of(), List.of(), "", NOTES);
    }

    @Test
    void laNotaDiUnaColonnaCompareNellaDocumentazioneHtml() {
        String html = SchemaDocumentation.html(model());
        assertTrue(html.contains("<div class=\"note\"><h5>Vendite</h5>\n<p>Lo schema delle vendite.</p>"), html);
        assertTrue(html.contains("<td class=\"note\"><p>In euro, <strong>IVA inclusa</strong>.</p>\n"
                + "<p>Mai negativo.</p>\n</td>"), html);
        // La nota della tabella è testo: i tag scritti dall'utente non passano.
        assertTrue(html.contains("Un ordine per riga; &lt;b&gt;mai&lt;/b&gt; cancellati."), html);
        assertFalse(html.contains("<b>mai</b>"));
        // La colonna «Nota» c'è solo nelle tabelle con almeno una nota di colonna.
        int clienti = html.indexOf("id=\"t-clienti\"");
        int ordini = html.indexOf("id=\"t-ordini\"");
        assertFalse(html.substring(clienti, ordini).contains("<td class=\"note\">"));
    }

    @Test
    void laNotaDiUnaColonnaCompareNelMarkdownSuUnaRiga() {
        String md = SchemaDocumentation.markdown(model(), null);
        assertTrue(md.contains("> ## Vendite\n> Lo schema delle vendite.\n"), md);
        assertTrue(md.contains("|---|---|---|---|---|---|\n| PK `id`"), "sei colonne nella tabella di ordini: " + md);
        assertTrue(md.contains("| In euro, **IVA inclusa**.<br>Mai negativo. |"), md);
        assertTrue(md.contains("> Un ordine per riga; <b>mai</b> cancellati."), md);
    }

    @Test
    void senzaNoteLaDocumentazioneNonCambia() {
        Model plain = new Model("dev", "Prove", List.of(Fixtures.ordini("dev")), List.of(), List.of(), "");
        assertFalse(SchemaDocumentation.html(plain).contains("class=\"note\">"));
        assertFalse(SchemaDocumentation.markdown(plain, null).contains("> "));
    }
}
