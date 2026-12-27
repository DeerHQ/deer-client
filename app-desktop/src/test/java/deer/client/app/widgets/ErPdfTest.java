package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import javafx.geometry.Point2D;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class ErPdfTest {
    private static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private static String svg(String... lines) {
        StringBuilder sb = new StringBuilder("<svg viewBox=\"0 0 400 " + (lines.length + 1) * 20 + "\">");
        for (int i = 0; i < lines.length; i++) {
            sb.append("<text x=\"10\" y=\"").append((i + 1) * 20).append("\">").append(ErSvg.escape(lines[i]))
                    .append("</text>");
        }
        return sb.append("</svg>").toString();
    }

    @Test
    void iNomiFuoriDaWinAnsiRestanoNelTesto() throws Exception {
        ErTable tokyo = new ErTable("a", "東京", "", List.of(new ErColumn("番号", "INTEGER", true, false, false),
                new ErColumn("住所", "TEXT", false, false, true)));
        ErTable osaka = new ErTable("b", "大阪", "", List.of(new ErColumn("東京", "INTEGER", false, true, true),
                new ErColumn("Łódź", "VARCHAR(16)", false, false, true)));
        ErModel model = new ErModel(List.of(tokyo, osaka),
                List.of(new ErLink("b", List.of("東京"), "a", List.of("番号"), "fk")));
        String svg = ErSvg.render(model, Map.of("a", new Point2D(0, 0), "b", new Point2D(300, 0)), Map.of(),
                List.of(new ErNote("n", "Milano • Δοκιμή • Абонент • 123 €", 0, 200)));
        String text = text(ErPdf.fromSvg(svg));
        for (String name : List.of("東京", "番号", "住所", "大阪", "Łódź", "VARCHAR(16)", "Δοκιμή", "Абонент", "123 €")) {
            assertTrue(text.contains(name), name + " manca in: " + text);
        }
        assertFalse(text.contains("?"), text);
    }

    /** Un font di tipo 3 ha 255 codici, e un codice al massimo 100 caratteri: oltre se ne aggiungono altri. */
    @Test
    void moltiNomiENomiLunghiStannoInPiuFont() throws Exception {
        String[] names = IntStream.range(0, 300).mapToObj(i -> "Ł" + i).toArray(String[]::new);
        names[299] = "Ł".repeat(99) + "\uD83D\uDE00" + "Ω".repeat(150);
        String text = text(ErPdf.fromSvg(svg(names)));
        for (String n : names) {
            assertTrue(text.contains(n), n);
        }
    }

    @Test
    void siVedonoLeLettereAccentate() throws Exception {
        try (PDDocument doc = Loader.loadPDF(ErPdf.fromSvg(svg("Łąż")))) {
            var image = new PDFRenderer(doc).renderImage(0, 4);
            int dark = 0;
            for (int x = 40; x < 140; x++) {
                for (int y = 30; y < 90; y++) {
                    dark += (image.getRGB(x, y) & 0xff) < 100 ? 1 : 0;
                }
            }
            assertTrue(dark > 100, "punti scuri: " + dark);
        }
    }

    @Test
    void unCarattereSenzaFontSiDiceMaRestaNelTesto() throws Exception {
        // U+10FFFD è a uso privato: nessun font normale lo disegna.
        String privateUse = Character.toString(0x10FFFD);
        ErPdf.Result pdf = ErPdf.convert(svg("a" + privateUse));
        assertEquals(privateUse, pdf.missing());
        assertTrue(text(pdf.bytes()).contains("a" + privateUse));
        assertEquals("", ErPdf.convert(svg("città €")).missing());
    }
}
