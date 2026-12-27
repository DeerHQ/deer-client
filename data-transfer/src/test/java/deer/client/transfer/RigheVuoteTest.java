package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Un file esportato si reimporta con tutte le sue righe, anche quelle senza testo. */
class RigheVuoteTest {
    private static final ColumnInfo ID = new ColumnInfo("id", "INTEGER", Types.INTEGER);
    private static final ColumnInfo TESTO = new ColumnInfo("testo", "TEXT", Types.VARCHAR);

    @TempDir
    Path dir;

    private Path export(ExportFormat format, String name, List<ColumnInfo> columns, List<List<Object>> rows)
            throws IOException {
        Path file = dir.resolve(name);
        try (RowWriter w = Exporters.open(format, file, ExportOptions.defaults())) {
            w.start(columns);
            for (List<Object> r : rows) {
                w.row(r);
            }
            w.end();
        }
        return file;
    }

    /** I valori della colonna {@code testo} come li inserirebbe l'importazione, con le scelte proposte o quelle date. */
    private static List<Object> imported(RecordReader reader, ImportOptions options) throws IOException {
        try (reader) {
            ConvertedRows rows = CsvImportPlan.propose(reader.next(), List.of("testo")).convert(reader,
                    List.of(ImportType.TEXT), options == null ? ImportOptions.proposedFor(reader) : options);
            List<Object> out = new ArrayList<>();
            while (rows.hasNext()) {
                out.add(rows.next().getFirst());
            }
            return out;
        }
    }

    private static List<List<Object>> column(Object... values) {
        return Arrays.stream(values).map(Collections::singletonList).toList();
    }

    @Test
    void unaColonnaSolaTieneTutteLeRigheInCsvETsv() throws IOException {
        for (ExportFormat f : List.of(ExportFormat.CSV, ExportFormat.TSV)) {
            Path file = export(f, "righe.csv", List.of(TESTO), column("prima", "", null, "ultima"));
            assertEquals("\uFEFFtesto\r\nprima\r\n\"\"\r\n\"\"\r\nultima\r\n", Files.readString(file), f.name());
            assertEquals(List.of("prima", "", "", "ultima"),
                    imported(CsvReader.open(file, StandardCharsets.UTF_8, null), new ImportOptions(false, false)));
            assertEquals(Arrays.asList("prima", null, null, "ultima"),
                    imported(CsvReader.open(file, StandardCharsets.UTF_8, null), null));
        }
    }

    @Test
    void leRigheBiancheDiUnCsvDiAltriSiSaltanoAncora() throws IOException {
        Path file = Files.writeString(dir.resolve("altri.csv"), "testo\n\na\n\n\nb\n\n");
        assertEquals(List.of("a", "b"), imported(CsvReader.open(file, StandardCharsets.UTF_8, null), null));
    }

    @Test
    void excelTieneITestiVuotiEINullDistinti() throws IOException {
        Path sola = export(ExportFormat.XLSX, "sola.xlsx", List.of(TESTO), column("prima", "", null, "ultima"));
        assertEquals(Arrays.asList("prima", "", null, "ultima"), imported(XlsxReader.open(sola), null));
        Path conId = export(ExportFormat.XLSX, "id.xlsx", List.of(ID, TESTO), List.of(Arrays.asList(1, ""),
                Arrays.asList(2, null), Arrays.asList(null, null), Arrays.asList(4, "x")));
        assertEquals(Arrays.asList("", null, null, "x"), imported(XlsxReader.open(conId), null));
    }

    @Test
    void jsonTieneITestiVuotiEINullDistinti() throws IOException {
        Path file = export(ExportFormat.JSON, "righe.json", List.of(ID, TESTO), List.of(Arrays.asList(1, ""),
                Arrays.asList(2, null), Arrays.asList(3, "x")));
        assertEquals(Arrays.asList("", null, "x"), imported(JsonRecordReader.open(file), null));
    }

    /** Le righe solo formattate e le formule che danno vuoto dei modelli di Excel non sono dati. */
    @Test
    void leRigheSoloFormattateDiExcelRestanoFuori() throws IOException {
        Path file = dir.resolve("modello.xlsx");
        String main = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
        String rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            entry(zip, "xl/workbook.xml", "<workbook xmlns=\"" + main + "\" xmlns:r=\"" + rel
                    + "\"><sheets><sheet name=\"a\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            entry(zip, "xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/"
                    + "2006/relationships\"><Relationship Id=\"rId1\" Type=\"" + rel
                    + "/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>");
            entry(zip, "xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + main + "\"><sheetData>"
                    + "<row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>testo</t></is></c></row>"
                    + "<row r=\"2\"><c r=\"A2\" t=\"inlineStr\"><is><t>x</t></is></c></row>"
                    + "<row r=\"3\"><c r=\"A3\" s=\"4\"/></row><row r=\"4\"/>"
                    + "<row r=\"5\"><c r=\"A5\" t=\"str\"><f>B5&amp;\"\"</f><v></v></c></row>"
                    + "</sheetData></worksheet>");
        }
        assertEquals(List.of("x"), imported(XlsxReader.open(file), null));
    }

    private static void entry(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    @Test
    void ilVuotoComeNullSiProponeSoloDoveINullNonSiDistinguono() throws IOException {
        Path csv = export(ExportFormat.CSV, "a.csv", List.of(TESTO), column("x"));
        Path xlsx = export(ExportFormat.XLSX, "a.xlsx", List.of(TESTO), column("x"));
        Path json = export(ExportFormat.JSON, "a.json", List.of(TESTO), column("x"));
        try (RecordReader r = CsvReader.open(csv, StandardCharsets.UTF_8, null)) {
            assertTrue(ImportOptions.proposedFor(r).emptyAsNull());
        }
        try (RecordReader r = XlsxReader.open(xlsx)) {
            assertFalse(ImportOptions.proposedFor(r).emptyAsNull());
        }
        try (RecordReader r = JsonRecordReader.open(json)) {
            assertFalse(ImportOptions.proposedFor(r).emptyAsNull());
        }
    }
}
