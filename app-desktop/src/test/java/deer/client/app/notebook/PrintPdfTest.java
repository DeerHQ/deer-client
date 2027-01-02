package deer.client.app.notebook;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class PrintPdfTest {
    @Test
    void ripeteIntestazioniSuOgniPagina() {
        List<List<String>> rows = java.util.Collections.nCopies(300, List.of("valore"));
        String pdf = new String(PrintPdf.table(List.of("COLONNA"), rows, "c", "p."), StandardCharsets.ISO_8859_1);
        assertTrue(pdf.split("COLONNA", -1).length > 3);
    }
}
