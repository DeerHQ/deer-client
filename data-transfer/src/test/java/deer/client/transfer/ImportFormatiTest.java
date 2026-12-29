package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Import da Excel (XLSX letto col solo JDK) e da JSON (array di oggetti). */
class ImportFormatiTest {

    private static List<List<String>> all(RecordReader reader) throws IOException {
        List<List<String>> out = new ArrayList<>();
        List<String> r;
        while ((r = reader.next()) != null) {
            out.add(r);
        }
        return out;
    }

    /** Un file XLSX scritto a mano: testi condivisi e in linea, numeri, booleani, date, celle mancanti. */
    private static Path handMade(Path dir) throws IOException {
        Path file = dir.resolve("a-mano.xlsx");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            put(zip, "xl/workbook.xml", "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                    + "<sheets><sheet name=\"Dati\" sheetId=\"1\" r:id=\"rId7\"/></sheets></workbook>");
            put(zip, "xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/"
                    + "2006/relationships\"><Relationship Id=\"rId7\" Type=\"x\" Target=\"worksheets/primo.xml\"/>"
                    + "</Relationships>");
            put(zip, "xl/sharedStrings.xml", "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                    + "<si><t>id</t></si><si><t>nome</t></si><si><r><t>Ros</t></r><r><t>si &amp; c.</t></r></si>"
                    + "<si><t>nato</t></si><si><t>attivo</t></si><si><t>quando</t></si></sst>");
            put(zip, "xl/styles.xml", "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                    + "<numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"dd/mm/yyyy hh:mm\"/></numFmts>"
                    + "<cellXfs count=\"3\"><xf numFmtId=\"0\"/><xf numFmtId=\"14\"/><xf numFmtId=\"164\"/></cellXfs>"
                    + "</styleSheet>");
            put(zip, "xl/worksheets/primo.xml", "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/"
                    + "2006/main\"><sheetData>"
                    + "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c>"
                    + "<c r=\"C1\" t=\"s\"><v>3</v></c><c r=\"D1\" t=\"s\"><v>4</v></c><c r=\"E1\" t=\"s\"><v>5</v></c></row>"
                    + "<row r=\"2\"><c r=\"A2\"><v>1</v></c><c r=\"B2\" t=\"s\"><v>2</v></c>"
                    + "<c r=\"C2\" s=\"1\"><v>45351</v></c><c r=\"D2\" t=\"b\"><v>1</v></c>"
                    + "<c r=\"E2\" s=\"2\"><v>45351.5</v></c></row>"
                    + "<row r=\"4\"><c r=\"A4\"><v>2.5</v></c><c r=\"B4\" t=\"inlineStr\"><is><t>in linea</t></is></c>"
                    + "<c r=\"D4\" t=\"b\"><v>0</v></c></row>"
                    + "<row r=\"5\"></row>"
                    + "</sheetData></worksheet>");
        }
        return file;
    }

    private static void put(ZipOutputStream zip, String name, String xml) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + xml).getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    @Test
    void gliOrariExcelSiLeggonoSenzaLaDataDiOrigine(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("turni.xlsx");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            put(zip, "xl/workbook.xml", """
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheets><sheet name="Turni" sheetId="1"/></sheets>
                    </workbook>""");
            put(zip, "xl/styles.xml", """
                    <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <numFmts count="1"><numFmt numFmtId="164" formatCode="hh:mm:ss"/></numFmts>
                      <cellXfs count="4">
                        <xf numFmtId="0"/><xf numFmtId="21"/><xf numFmtId="164"/><xf numFmtId="22"/>
                      </cellXfs>
                    </styleSheet>""");
            put(zip, "xl/worksheets/sheet1.xml", """
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1">
                          <c r="A1" s="1"><v>0.3958333333333333</v></c>
                          <c r="B1" s="2"><v>0.7291666666666666</v></c>
                          <c r="C1" s="1"><v>0</v></c>
                          <c r="D1" s="3"><v>45351.5</v></c>
                          <c r="E1" s="2"><v>45351.75</v></c>
                        </row>
                      </sheetData>
                    </worksheet>""");
        }
        try (XlsxReader r = XlsxReader.open(file)) {
            assertEquals(List.of("09:30:00", "17:30:00", "00:00:00", "2024-02-29T12:00:00",
                    "2024-02-29T18:00:00"), r.next());
        }
    }

    private static List<String> dates(Path file, boolean date1904, String... serials) throws IOException {
        StringBuilder cells = new StringBuilder();
        for (String serial : serials) {
            cells.append("<c s=\"").append(serial.contains(".") ? 2 : 1).append("\"><v>").append(serial).append("</v></c>");
        }
        String main = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"";
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            put(zip, "xl/workbook.xml", "<workbook " + main + "><workbookPr date1904=\"" + date1904
                    + "\"/><sheets><sheet name=\"Archivio\" sheetId=\"1\"/></sheets></workbook>");
            put(zip, "xl/styles.xml", "<styleSheet " + main + "><cellXfs count=\"3\"><xf numFmtId=\"0\"/>"
                    + "<xf numFmtId=\"14\"/><xf numFmtId=\"22\"/></cellXfs></styleSheet>");
            put(zip, "xl/worksheets/sheet1.xml", "<worksheet " + main + "><sheetData><row r=\"1\">" + cells
                    + "</row></sheetData></worksheet>");
        }
        try (XlsxReader r = XlsxReader.open(file)) {
            return r.next();
        }
    }

    /** Excel conta un 29 febbraio 1900 che non c'è: prima di lì i numeri sono indietro di uno. */
    @Test
    void gennaioEFebbraioDel1900NonRetrocedonoDiUnGiorno(@TempDir Path dir) throws IOException {
        assertEquals(List.of("1900-01-01", "1900-02-28", "1900-02-29", "1900-03-01", "2024-02-29",
                "1900-02-28T12:00:00", "1900-02-29T18:00:00", "1900-03-01T06:00:00"),
                dates(dir.resolve("1900.xlsx"), false, "1", "59", "60", "61", "45351", "59.5", "60.75", "61.25"));
        assertEquals(List.of("1904-01-02", "1904-02-29", "1904-03-01"),
                dates(dir.resolve("1904.xlsx"), true, "1", "59", "60"));
    }

    @Test
    void unFoglioExcelSiLeggeConTestiNumeriBooleaniDateECelleVuote(@TempDir Path dir) throws IOException {
        try (XlsxReader r = XlsxReader.open(handMade(dir))) {
            assertEquals(List.of("id", "nome", "nato", "attivo", "quando"), r.next());
            assertEquals(List.of("1", "Rossi & c.", "2024-02-29", "true", "2024-02-29T12:00:00"), r.next());
            assertEquals(2, r.lineNumber());
            assertEquals(Arrays.asList("2.5", "in linea", null, "false"), r.next(), "la cella mancante vale null");
            assertEquals(4, r.lineNumber(), "la riga del foglio, anche con righe saltate");
            assertNull(r.next(), "la riga vuota si salta e il foglio finisce");
        }
    }

    @Test
    void leRigheDiExcelSiConvertonoComeQuelleDiUnCsv(@TempDir Path dir) throws IOException {
        try (XlsxReader r = XlsxReader.open(handMade(dir))) {
            List<String> header = r.next();
            var plan = CsvImportPlan.propose(header, List.of("ID", "Nome", "Nato", "Attivo"));
            ConvertedRows rows = plan.convert(r, List.of(ImportType.DECIMAL, ImportType.TEXT, ImportType.DATE,
                    ImportType.BOOLEAN), new ImportOptions(true, false));
            var first = rows.next();
            assertEquals(0, new BigDecimal("1").compareTo((BigDecimal) first.get(0)));
            assertEquals("Rossi & c.", first.get(1));
            assertEquals(LocalDate.of(2024, 2, 29), first.get(2));
            assertEquals(true, first.get(3));
            var second = rows.next();
            assertNull(second.get(2));
            assertEquals(false, second.get(3));
            assertEquals(false, rows.hasNext());
        }
    }

    @Test
    void unFileScrittoDallExportExcelSiRilegge(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("export.xlsx");
        try (OutputStream out = Files.newOutputStream(file)) {
            out.write(Samples.exportBytes(ExportFormat.XLSX, ExportOptions.defaults()));
        }
        try (XlsxReader r = XlsxReader.open(file)) {
            List<String> header = r.next();
            assertEquals(Samples.COLUMNS.stream().map(c -> c.label()).toList(), header);
            List<String> first = r.next();
            assertEquals("1", first.get(0));
            assertEquals("Rossi, \"Mario\"\nsecondo", first.get(1));
            assertTrue(first.get(7).contains("😀"));
            assertTrue(r.next() != null);
            assertNull(r.next());
        }
    }

    @Test
    void unFileCheNonEExcelSiRifiutaConUnMessaggio(@TempDir Path dir) throws IOException {
        Path bad = dir.resolve("finto.xlsx");
        Files.writeString(bad, "non sono un zip");
        assertThrows(IOException.class, () -> XlsxReader.open(bad));
    }

    @Test
    void unArrayJsonDiOggettiDaLeColonneUnioneDelleChiavi(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("dati.json");
        Files.writeString(file, """
                [
                  {"id": 1, "nome": "Ada", "saldo": 10.50, "attivo": true},
                  {"id": 2, "nome": null, "tag": ["a", "b"], "extra": {"k": 1}},
                  {"nome": "Ciro"}
                ]
                """);
        try (JsonRecordReader r = JsonRecordReader.open(file)) {
            var rows = all(r);
            assertEquals(List.of("id", "nome", "saldo", "attivo", "tag", "extra"), rows.get(0));
            assertEquals(Arrays.asList("1", "Ada", "10.50", "true", null, null), rows.get(1));
            assertEquals(Arrays.asList("2", null, null, null, "[\"a\",\"b\"]", "{\"k\":1}"), rows.get(2));
            assertEquals(Arrays.asList(null, "Ciro", null, null, null, null), rows.get(3));
            assertEquals(3, r.lineNumber());
        }
    }

    @Test
    void iDecimaliInOggettiEArrayRestanoDistintiComeQuelliEsterni(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("listino.json");
        Files.writeString(file, """
                [
                  {"prezzo":123456789.12345671,"info":{"v":123456789.12345671},"storico":[123456789.12345671]},
                  {"prezzo":123456789.12345672,"info":{"v":123456789.12345672},"storico":[123456789.12345672]}
                ]
                """);
        try (JsonRecordReader reader = JsonRecordReader.open(file)) {
            assertEquals(List.of("prezzo", "info", "storico"), reader.next());
            for (String value : List.of("123456789.12345671", "123456789.12345672")) {
                assertEquals(List.of(value, "{\"v\":" + value + "}", "[" + value + "]"), reader.next());
            }
            assertNull(reader.next());
        }
    }

    @Test
    void ilDecimaleInUnArrayDiOggettiNonAlteraLaColonnaSuccessiva(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("quote.json");
        Files.writeString(file, """
                [{"voci":[{"quota":0.123456789012345678,"attiva":true},null],"nome":"Lia"}]
                """);
        try (JsonRecordReader reader = JsonRecordReader.open(file)) {
            assertEquals(List.of("voci", "nome"), reader.next());
            assertEquals(List.of("[{\"quota\":0.123456789012345678,\"attiva\":true},null]", "Lia"),
                    reader.next());
            assertNull(reader.next());
        }
    }

    @Test
    void leRigheJsonSiConvertonoEGliErroriDiconoLOggetto(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("e.json");
        Files.writeString(file, "[{\"n\": \"1\", \"d\": \"2024-01-02 10:00\"}, {\"n\": \"x\", \"d\": null}]");
        try (JsonRecordReader r = JsonRecordReader.open(file)) {
            var plan = CsvImportPlan.propose(r.next(), List.of("n", "d"));
            ConvertedRows rows = plan.convert(r, List.of(ImportType.INTEGER, ImportType.TIMESTAMP),
                    new ImportOptions(true, false));
            var first = rows.next();
            assertEquals(1L, first.get(0));
            assertEquals(LocalDateTime.of(2024, 1, 2, 10, 0), first.get(1));
            assertEquals(false, rows.hasNext());
            assertEquals(1, rows.rejectedRows());
            assertEquals(2, rows.errors().getFirst().line());
        }
    }

    @Test
    void unJsonCheNonEUnArrayDiOggettiSiRifiuta(@TempDir Path dir) throws IOException {
        Path a = dir.resolve("a.json");
        Files.writeString(a, "{\"id\": 1}");
        assertThrows(IOException.class, () -> JsonRecordReader.open(a));
        Path b = dir.resolve("b.json");
        Files.writeString(b, "[1, 2]");
        assertThrows(IOException.class, () -> JsonRecordReader.open(b));
    }
}
