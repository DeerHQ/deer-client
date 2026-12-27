package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.sql.Types;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

class XlsxExportTest {

    private static Map<String, byte[]> unzip(byte[] bytes) throws Exception {
        Map<String, byte[]> parts = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                parts.put(e.getName(), zip.readAllBytes());
            }
        }
        return parts;
    }

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        DocumentBuilder b = f.newDocumentBuilder();
        return b.parse(new ByteArrayInputStream(xml));
    }

    /** Le celle di un foglio per riferimento ({@code B2}). */
    private static Map<String, Element> cells(Document sheet) {
        Map<String, Element> out = new HashMap<>();
        NodeList list = sheet.getElementsByTagNameNS("*", "c");
        for (int i = 0; i < list.getLength(); i++) {
            Element c = (Element) list.item(i);
            out.put(c.getAttribute("r"), c);
        }
        return out;
    }

    @Test
    void ilFileXlsxHaTutteLePartiEXmlBenFormato() throws Exception {
        Map<String, byte[]> parts = unzip(Samples.exportBytes(ExportFormat.XLSX, ExportOptions.defaults()));

        for (String name : List.of("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels",
                "xl/worksheets/sheet1.xml", "xl/styles.xml")) {
            assertTrue(parts.containsKey(name), "manca " + name);
            parse(parts.get(name));
        }
        Document workbook = parse(parts.get("xl/workbook.xml"));
        assertEquals("Risultato", ((Element) workbook.getElementsByTagNameNS("*", "sheet").item(0)).getAttribute("name"));
        Document styles = parse(parts.get("xl/styles.xml"));
        assertEquals(1, styles.getElementsByTagNameNS("*", "b").getLength(), "un carattere in grassetto");
    }

    @Test
    void leCelleHannoIlTipoGiusto() throws Exception {
        Document sheet = parse(unzip(Samples.exportBytes(ExportFormat.XLSX, ExportOptions.defaults()))
                .get("xl/worksheets/sheet1.xml"));
        Map<String, Element> c = cells(sheet);

        assertEquals("1", c.get("A1").getAttribute("s"), "intestazione in grassetto");
        assertEquals("id", c.get("A1").getTextContent());

        assertEquals("", c.get("A2").getAttribute("t"));
        assertEquals("1", c.get("A2").getTextContent());
        assertEquals("inlineStr", c.get("B2").getAttribute("t"));
        assertEquals("Rossi, \"Mario\"\nsecondo", c.get("B2").getTextContent());
        assertEquals("12.50", c.get("C2").getTextContent());
        assertEquals("b", c.get("D2").getAttribute("t"));
        assertEquals("1", c.get("D2").getTextContent());
        assertEquals("2024-02-29", c.get("E2").getTextContent());
        assertEquals("2024-03-01T10:15:30.5", c.get("F2").getTextContent());
        assertEquals("0x0aff", c.get("G2").getTextContent());
        assertEquals("àè ✓ 😀 | <b>&</b> l'apice", c.get("H2").getTextContent());

        assertEquals("inlineStr", c.get("A3").getAttribute("t"), "gli interi troppo lunghi restano testo");
        assertEquals("9007199254740993", c.get("A3").getTextContent());
        assertNull(c.get("B3"), "NULL è una cella vuota");
        assertEquals("1.5", c.get("C3").getTextContent());
        assertEquals("0", c.get("D3").getTextContent());
        assertEquals("NaN", c.get("F3").getTextContent());
        assertEquals("tab\tqui_x0001_controllo", c.get("H3").getTextContent(), "come vuole Office Open XML");

        NodeList cols = sheet.getElementsByTagNameNS("*", "col");
        assertEquals(8, cols.getLength());
        double width = Double.parseDouble(((Element) cols.item(7)).getAttribute("width"));
        assertTrue(width >= 20 && width <= 60, "larghezza della colonna note: " + width);
    }

    /** Chiavi diverse restano diverse, e un testo che sembra già una sequenza torna com'era. */
    @Test
    void ogniTestoTornaUgualeDaUnFoglio(@TempDir Path dir) throws Exception {
        List<String> values = List.of("AB\rCD", "ABCD", "AB\r\nCD", "AB\nCD", "AB\u0001CD", "riga1\u0000riga2",
                "_x0001_", "_x005F_", "_x0041_x0042_", "_x0041\u0001", "_x0041", "_x00zz_", "__x0041__", "_",
                "a\uD83D", "\uDE00b", "😀", "\uFFFE\uFFFF", "$1\u0002\\", "_x0041\uD83D");
        Path file = dir.resolve("chiavi.xlsx");
        try (RowWriter w = Exporters.open(ExportFormat.XLSX, file, ExportOptions.defaults())) {
            w.start(List.of(new ColumnInfo("codice\u0003", "VARCHAR", Types.VARCHAR)));
            for (String v : values) {
                w.row(List.of(v));
            }
            w.end();
        }
        parse(unzip(java.nio.file.Files.readAllBytes(file)).get("xl/worksheets/sheet1.xml"));
        try (XlsxReader r = XlsxReader.open(file)) {
            assertEquals(List.of("codice\u0003"), r.next());
            for (String v : values) {
                assertEquals(List.of(v), r.next());
            }
            assertNull(r.next());
        }
    }

    @Test
    void ilFoglioRegistraTutteLeRigheOltreIlCampione() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(ExportFormat.XLSX, bytes, ExportOptions.defaults().withHeader(false))) {
            w.start(List.of(new ColumnInfo("n", "INT", Types.INTEGER)));
            for (int i = 0; i < 1000; i++) {
                w.row(List.of(i));
            }
            w.end();
        }
        Map<String, Element> c = cells(parse(unzip(bytes.toByteArray()).get("xl/worksheets/sheet1.xml")));
        assertEquals(1000, c.size());
        assertEquals("0", c.get("A1").getTextContent());
        assertEquals("999", c.get("A1000").getTextContent());
    }

    @Test
    void iNomiDelleColonneExcelSeguonoLeLettere() {
        assertEquals("A", XlsxWriter.columnName(0));
        assertEquals("Z", XlsxWriter.columnName(25));
        assertEquals("AA", XlsxWriter.columnName(26));
        assertEquals("AZ", XlsxWriter.columnName(51));
        assertEquals("XFD", XlsxWriter.columnName(16_383));
    }

    /** Un testo tagliato sembrerebbe intero: l'export si ferma, anche nelle righe del campione. */
    @Test
    void unTestoCheInUnaCellaNonStaFermaLExport() throws Exception {
        var column = java.util.List.of(new deer.client.db.ColumnInfo("nota", "TEXT", java.sql.Types.VARCHAR));
        for (int before : new int[] {0, XlsxWriter.WIDTH_SAMPLE + 5}) {
            try (RowWriter w = Exporters.open(ExportFormat.XLSX, new java.io.ByteArrayOutputStream(),
                    ExportOptions.defaults())) {
                w.start(column);
                for (int i = 0; i < before; i++) {
                    w.row(java.util.List.of("x"));
                }
                w.row(java.util.List.of("x".repeat(XlsxWriter.MAX_CELL)));
                var e = org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                        () -> w.row(java.util.List.of("x".repeat(XlsxWriter.MAX_CELL + 1))));
                org.junit.jupiter.api.Assertions.assertTrue(e.getMessage().contains("nota")
                        && e.getMessage().contains("32768"), e.getMessage());
            }
        }
    }
}
