package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.util.List;
import java.util.Map;
import javafx.geometry.Point2D;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

class ErSvgTest {
    @Test
    void lSvgEXmlValidoConTabelleECollegamenti() throws Exception {
        ErTable a = new ErTable("a", "ordini <&>", "s", List.of(new ErColumn("id", "int", true, false, false),
                new ErColumn("cliente_id", "int", false, true, true)));
        ErTable b = new ErTable("b", "clienti", "s", List.of(new ErColumn("id", "int", true, false, false)));
        ErModel m = new ErModel(List.of(a, b), List.of(new ErLink("a", List.of("cliente_id"), "b", List.of("id"),
                "fk\"x")));
        String svg = ErSvg.render(m, Map.of("a", new Point2D(0, 0), "b", new Point2D(400, 10)), Map.of());
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document doc = f.newDocumentBuilder().parse(new InputSource(new StringReader(svg)));
        assertEquals("svg", doc.getDocumentElement().getNodeName());
        assertEquals(1, doc.getElementsByTagName("path").getLength() - 2);
        assertTrue(svg.contains("ordini &lt;&amp;&gt;"));
        assertTrue(svg.contains("cliente_id"));
        assertTrue(doc.getElementsByTagName("circle").getLength() >= 2, "cerchi della notazione opzionale");
    }

    @Test
    void ilDiagrammaVuotoEUnSvgVuoto() {
        String svg = ErSvg.render(new ErModel(List.of(), List.of()), Map.of(), Map.of());
        assertTrue(svg.contains("<svg"));
        assertFalse(svg.contains("<text"));
    }

    @Test
    void numeriEEscape() {
        assertEquals("12", ErSvg.num(12.0));
        assertEquals("1.50", ErSvg.num(1.5));
        assertEquals("a&quot;b", ErSvg.escape("a\"b\u0001"));
    }

    private static final String LONG_NOTE = "Verificare il totale degli ordini ancora aperti prima di procedere con la"
            + " chiusura del mese e avvisare il responsabile se la somma supera il limite previsto. FINE NOTA";

    @Test
    void unaNotaLungaVaACapoDentroIlRiquadro() throws Exception {
        ErNote note = new ErNote("n", LONG_NOTE, 467, 100);
        List<String> lines = ErSvg.noteLines(note);
        assertEquals(LONG_NOTE, String.join(" ", lines));
        assertTrue(lines.size() > 4, "righe: " + lines);
        for (String line : lines) {
            assertTrue(width(line) <= ErDiagramView.NOTE_WIDTH - 16, "riga troppo larga: " + line);
        }

        String svg = ErSvg.render(new ErModel(List.of(), List.of()), Map.of(), Map.of(), List.of(note));
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        Document doc = f.newDocumentBuilder().parse(new InputSource(new StringReader(svg)));
        assertEquals(lines.size(), doc.getElementsByTagName("text").getLength());
        Element box = (Element) doc.getElementsByTagName("rect").item(1);
        double bottom = Double.parseDouble(box.getAttribute("y")) + Double.parseDouble(box.getAttribute("height"));
        Element last = (Element) doc.getElementsByTagName("text").item(lines.size() - 1);
        assertEquals(lines.getLast(), last.getTextContent());
        assertTrue(Double.parseDouble(last.getAttribute("y")) < bottom, "l'ultima riga esce dal riquadro");
        String[] page = doc.getDocumentElement().getAttribute("viewBox").split(" ");
        assertTrue(bottom <= Double.parseDouble(page[1]) + Double.parseDouble(page[3]), "il riquadro esce dalla pagina");
    }

    @Test
    void iRitorniACapoDellaNotaRestano() {
        assertEquals(List.of("prima", "", "  terza"), ErSvg.noteLines(new ErNote("n", "prima\n\n  terza", 0, 0)));
        assertEquals(List.of(""), ErSvg.noteLines(new ErNote("n", "", 0, 0)));
    }

    @Test
    void unaParolaPiuLargaDellaNotaSiSpezzaSenzaPerdereCaratteri() {
        for (String word : List.of("https://esempio.it/" + "percorso_lungo".repeat(6), "漢字".repeat(20),
                "😀".repeat(30))) {
            List<String> lines = ErSvg.noteLines(new ErNote("n", word, 0, 0));
            assertTrue(lines.size() > 1, word);
            assertEquals(word, String.join("", lines));
            for (String line : lines) {
                assertTrue(width(line) <= ErDiagramView.NOTE_WIDTH - 16, "riga troppo larga: " + line);
                assertFalse(Character.isLowSurrogate(line.charAt(0)), "carattere spezzato: " + line);
            }
        }
    }

    private static double width(String line) {
        return line.codePoints().map(ErPdf::advance).sum() * 12 / 1000.0;
    }
}
