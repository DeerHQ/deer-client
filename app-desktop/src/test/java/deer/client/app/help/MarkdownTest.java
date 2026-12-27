package deer.client.app.help;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class MarkdownTest {
    @Test
    void titoliConAncoraComeGitHub() {
        assertEquals("1-primo-avvio", Markdown.slug("1. Primo avvio"));
        assertEquals("ambienti-dev-test-uat-prod", Markdown.slug("Ambienti: DEV, TEST, UAT, PROD"));
        assertEquals("tempo-dapertura-e-annullare-unapertura", Markdown.slug("Tempo d'apertura e annullare un'apertura"));
        assertEquals("modalità-portatile", Markdown.slug("Modalità portatile"));
        assertEquals("il-modo-file", Markdown.slug("Il modo `file`"));
        List<Markdown.Block> b = Markdown.parse("## Uno\n\ntesto\n\n## Uno\n");
        assertEquals("uno", ((Markdown.Heading) b.get(0)).slug());
        assertEquals("uno-1", ((Markdown.Heading) b.get(2)).slug());
    }

    @Test
    void unaRigaConLAncoraLaDaAlTitoloCheSegue() {
        List<Markdown.Block> blocks = Markdown.parse("""
                <a id="creare-una-connessione"></a>

                ## Creating a connection

                Text.
                <a id="sola-lettura"></a>
                ### Read-only

                ## Without anchor
                """);
        assertEquals(4, blocks.size(), blocks.toString());
        assertEquals(new Markdown.Heading(2, "Creating a connection", "creare-una-connessione"), blocks.get(0));
        assertEquals(new Markdown.Paragraph("Text."), blocks.get(1));
        assertEquals(new Markdown.Heading(3, "Read-only", "sola-lettura"), blocks.get(2));
        assertEquals(new Markdown.Heading(2, "Without anchor", "without-anchor"), blocks.get(3));
        // Un altro tag resta testo.
        assertEquals(List.of(new Markdown.Paragraph("<a href=\"x\">y</a>")), Markdown.parse("<a href=\"x\">y</a>"));
    }

    @Test
    void blocchi() {
        String md = """
                # Titolo

                Una riga
                che continua.

                - primo
                  continua
                - secondo
                  - annidato
                1. uno
                2. due

                ```sql
                SELECT 1;
                ```

                | A | B |
                | --- | --- |
                | `x \\| y` | **z** |

                ![Una figura](assets/a-light.png)

                > citato

                ---
                <!-- nascosto -->
                """;
        List<Markdown.Block> b = Markdown.parse(md);
        assertEquals(new Markdown.Heading(1, "Titolo", "titolo"), b.get(0));
        assertEquals(new Markdown.Paragraph("Una riga che continua."), b.get(1));
        Markdown.Items list = assertInstanceOf(Markdown.Items.class, b.get(2));
        assertEquals(List.of(new Markdown.Item(0, null, "primo continua"), new Markdown.Item(0, null, "secondo"),
                new Markdown.Item(1, null, "annidato")), list.items());
        Markdown.Items numbered = assertInstanceOf(Markdown.Items.class, b.get(3));
        assertEquals("2", numbered.items().get(1).number());
        assertEquals(new Markdown.Code("sql", "SELECT 1;"), b.get(4));
        Markdown.Table t = assertInstanceOf(Markdown.Table.class, b.get(5));
        assertEquals(List.of("A", "B"), t.header());
        assertEquals(List.of(List.of("`x | y`", "**z**")), t.rows());
        assertEquals(new Markdown.Image("Una figura", "assets/a-light.png"), b.get(6));
        Markdown.Quote q = assertInstanceOf(Markdown.Quote.class, b.get(7));
        assertEquals(List.of(new Markdown.Paragraph("citato")), q.blocks());
        assertInstanceOf(Markdown.Rule.class, b.get(8));
        assertEquals(9, b.size());
    }

    @Test
    void testoInLinea() {
        List<Markdown.Span> s = Markdown.inline("Apri **Database › Strumenti** e premi `F1`, poi [qui](#aiuto) *subito*.");
        assertEquals("Apri ", s.get(0).text());
        assertTrue(s.get(1).strong());
        assertEquals("Database › Strumenti", s.get(1).text());
        assertTrue(s.get(3).code());
        assertEquals("F1", s.get(3).text());
        assertEquals("#aiuto", s.get(5).link());
        assertEquals("qui", s.get(5).text());
        assertTrue(s.get(7).emphasis());
        assertNull(s.get(0).link());
        assertEquals("Apri Database › Strumenti e premi F1, poi qui subito.",
                Markdown.plain("Apri **Database › Strumenti** e premi `F1`, poi [qui](#aiuto) *subito*."));
    }

    @Test
    void asteriscoNelTestoNonECorsivo() {
        assertEquals("SELECT * FROM t e 2 * 3", Markdown.plain("SELECT * FROM t e 2 * 3"));
        assertEquals("nome_tabella_x", Markdown.plain("nome_tabella_x"));
        assertEquals("a*b", Markdown.plain("a\\*b"));
    }

    @Test
    void accentiEMaiuscoleNonContano() {
        assertEquals("modalita portatile", Markdown.fold("Modalità Portatile"));
    }
}
