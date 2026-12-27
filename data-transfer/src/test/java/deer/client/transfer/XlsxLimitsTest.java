package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I limiti dell'import XLSX contro i file fatti per bloccare il client. */
class XlsxLimitsTest {

    @Test
    void laColonnaXfdEDentroOltreNo() {
        assertEquals(0, XlsxReader.columnIndex("A1"));
        assertEquals(16_383, XlsxReader.columnIndex("XFD7"));
        assertThrows(IllegalArgumentException.class, () -> XlsxReader.columnIndex("XFE1"));
        // Sette lettere: prima traboccava l'int e poteva diventare una colonna qualsiasi.
        assertThrows(IllegalArgumentException.class, () -> XlsxReader.columnIndex("FXSHRXW1"));
    }

    @Test
    void unaVoceCheSuperaIlLimiteDecompressoSiFerma() {
        InputStream in = new XlsxReader.BoundedInputStream(new ByteArrayInputStream(new byte[100]), 99, "x.xml");
        IOException e = assertThrows(IOException.class, () -> in.readAllBytes());
        assertTrue(e.getMessage().contains("x.xml"));
    }

    @Test
    void unaCellaConUnaColonnaFalsaNonRiempieLaMemoria(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("falso.xlsx");
        try (OutputStream out = Files.newOutputStream(file); var zip = new ZipOutputStream(out)) {
            put(zip, "xl/workbook.xml", "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                    + "<sheets><sheet name=\"a\" sheetId=\"1\"/></sheets></workbook>");
            put(zip, "xl/worksheets/sheet1.xml", "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/"
                    + "2006/main\"><sheetData><row r=\"1\"><c r=\"FXSHRXW1\" t=\"inlineStr\"><is><t>x</t></is></c>"
                    + "</row></sheetData></worksheet>");
        }
        try (XlsxReader reader = XlsxReader.open(file)) {
            IOException e = assertThrows(IOException.class, reader::next);
            assertTrue(e.getMessage().contains("XFD"), e.getMessage());
        }
    }

    private static void put(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
