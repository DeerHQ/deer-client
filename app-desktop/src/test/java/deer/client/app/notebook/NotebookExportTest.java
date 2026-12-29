package deer.client.app.notebook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.widgets.MarkdownText;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class NotebookExportTest {
    private static Notebook sample() {
        Notebook.Result r = new Notebook.Result("2026-12-13T10:00:00Z", 2, false, null, null,
                List.of(new Notebook.Column("nome", "TEXT", Types.VARCHAR)), List.of(),
                List.of(List.of("<b>Ada</b>"), List.of("Grace")));
        return new Notebook(1, "Report <1>", null, List.of(
                new Notebook.Cell("m", Notebook.Kind.MARKDOWN, null, null,
                        "# Titolo\n\nTesto **forte** e [link](javascript:alert(1)).", null, null),
                new Notebook.Cell("s", Notebook.Kind.SQL, "q1", null, "SELECT '<x>'", null, r),
                new Notebook.Cell("c", Notebook.Kind.CHART, null, null, null,
                        new Notebook.ChartSpec("q1", "BAR", "nome", List.of(), "COUNT"), null)));
    }

    @Test
    void lHtmlEUnFileSoloConStileEGraficoDentro() throws Exception {
        int[] argb = new int[4 * 3];
        java.util.Arrays.fill(argb, 0xff3b5bdb);
        String html = NotebookExport.html(sample(), Map.of("c", new NotebookExport.ChartImage(4, 3, argb)));
        assertTrue(html.startsWith("<!DOCTYPE html>"));
        assertTrue(html.contains("<style>"));
        assertTrue(html.contains("src=\"data:image/png;base64,iVBOR"), "il grafico è un PNG dentro il file");
        assertFalse(html.contains("<script"));
        assertFalse(html.contains("<link "), "niente risorse esterne");
        assertFalse(html.contains("src=\"http"));
        assertFalse(html.contains("<b>Ada</b>"), "i valori sono protetti");
        assertTrue(html.contains("&lt;b&gt;Ada&lt;/b&gt;"));
        assertTrue(html.contains("Report &lt;1&gt;"));
        assertFalse(html.contains("javascript:"), "un collegamento non sicuro resta testo");
        assertTrue(html.contains("<strong>forte</strong>"));
    }

    @Test
    void ilPdfEUnPdfConPagineFontEImmagine() {
        int[] argb = new int[20 * 10];
        java.util.Arrays.fill(argb, 0xff10837e);
        byte[] pdf = NotebookExport.pdf(sample(), Map.of("c", new NotebookExport.ChartImage(20, 10, argb)));
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        assertTrue(text.startsWith("%PDF-1.4"));
        assertTrue(text.endsWith("%%EOF\n"));
        assertTrue(text.contains("/Type /Catalog"));
        assertTrue(text.contains("/BaseFont /Helvetica"));
        assertTrue(text.contains("/Subtype /Image /Width 20 /Height 10"));
        // La tabella xref punta all'inizio di ogni oggetto.
        int xref = Integer.parseInt(text.substring(text.lastIndexOf("startxref\n") + 10).strip().split("\n")[0]);
        assertTrue(text.startsWith("xref", xref));
        String[] lines = text.substring(xref).split("\n");
        int count = Integer.parseInt(lines[1].split(" ")[1]);
        for (int i = 1; i < count; i++) {
            int offset = Integer.parseInt(lines[2 + i].substring(0, 10));
            assertTrue(text.startsWith(i + " 0 obj", offset), "oggetto " + i);
        }
    }

    @Test
    void htmlEPdfConservanoTutteLeRigheSalvate() throws Exception {
        List<String> values = IntStream.rangeClosed(1, 201).mapToObj(i -> "riga_" + i).toList();
        var result = new Notebook.Result("2026-12-29T01:00:00Z", values.size(), false, null, null,
                List.of(new Notebook.Column("valore", "TEXT", Types.VARCHAR)), List.of(),
                values.stream().map(List::of).toList());
        var cell = new Notebook.Cell("s", Notebook.Kind.SQL, "dati", null, "SELECT valore FROM dati", null,
                result);
        var notebook = new Notebook(Notebook.FORMAT, "Esportazione", new Notebook.Settings(1000, false),
                List.of(cell));

        String html = NotebookExport.html(notebook, Map.of());
        assertEquals(values.stream().map(value -> "<tr><td>" + value + "</td></tr>").toList(),
                html.lines().filter(line -> line.startsWith("<tr>")).toList());
        try (var pdf = Loader.loadPDF(NotebookExport.pdf(notebook, Map.of()))) {
            assertEquals(values, new PDFTextStripper().getText(pdf).lines().map(String::strip)
                    .filter(line -> line.startsWith("riga_")).toList());
        }
    }

    @Test
    void ilPdfVaACapoEAggiungePagine() {
        SimplePdf pdf = new SimplePdf();
        for (int i = 0; i < 200; i++) {
            pdf.paragraph("Riga " + i + " con un testo abbastanza lungo da andare a capo più di una volta, "
                    + "perché la pagina A4 non è infinita e le parole vanno spezzate sugli spazi.",
                    SimplePdf.Font.REGULAR, 10.5, 0);
        }
        assertTrue(pdf.pageCount() > 5);
        List<String> wrapped = SimplePdf.wrap("a ".repeat(400).strip(), SimplePdf.Font.REGULAR, 10, 200);
        assertTrue(wrapped.size() > 1);
        assertTrue(wrapped.stream().allMatch(l -> SimplePdf.width(l, SimplePdf.Font.REGULAR, 10) <= 200));
        assertEquals("caff\\350 \\(x\\) ?", SimplePdf.escape("caffè (x) 中"));
    }

    @Test
    void ilMarkdownDaTitoliElenchiCodiceECollegamentiSicuri() {
        List<MarkdownText.Block> blocks = MarkdownText.parse("""
                # Uno
                Testo *corsivo* e `codice`
                su due righe.

                - primo
                - secondo
                1. a
                2. b

                > citazione

                ```sql
                SELECT 1
                ```
                ---
                [sito](https://example.org) e [no](file:///etc/passwd)
                """);
        assertEquals(MarkdownText.Heading.class, blocks.get(0).getClass());
        assertEquals(MarkdownText.Paragraph.class, blocks.get(1).getClass());
        MarkdownText.ListBlock bullets = (MarkdownText.ListBlock) blocks.get(2);
        assertFalse(bullets.ordered());
        assertEquals(2, bullets.items().size());
        assertTrue(((MarkdownText.ListBlock) blocks.get(3)).ordered());
        assertEquals(MarkdownText.Quote.class, blocks.get(4).getClass());
        assertEquals(new MarkdownText.CodeBlock("sql", "SELECT 1"), blocks.get(5));
        assertEquals(MarkdownText.Rule.class, blocks.get(6).getClass());
        List<MarkdownText.Inline> last = ((MarkdownText.Paragraph) blocks.get(7)).inlines();
        assertEquals(new MarkdownText.Link("sito", "https://example.org"), last.get(0));
        assertTrue(last.stream().noneMatch(x -> x instanceof MarkdownText.Link l && l.url().startsWith("file")));
        String html = MarkdownText.toHtml("<script>x</script> **a** _b_ snake_case_name");
        assertTrue(html.contains("&lt;script&gt;"));
        assertTrue(html.contains("<strong>a</strong>") && html.contains("<em>b</em>"));
        assertTrue(html.contains("snake_case_name"), html);
    }
}
