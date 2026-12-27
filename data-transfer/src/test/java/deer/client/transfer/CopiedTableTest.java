package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.driver.sqlite.SqlitePlugin;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Gli appunti fra due griglie: niente si perde e niente si indovina. */
class CopiedTableTest {
    private static final CopiedTable COPIED = new CopiedTable(List.of("id", "code", "adresse"), List.of(
            List.of("1", "  A   4  ", "ligne  2"), List.of("2", "A 4", "deuxième  É"),
            List.of("3", "A\t4", "臺北\r台北 😀"), List.of("4", "ABC  ", "ligne\n3"), List.of("5", "ABC", ""),
            Arrays.asList("6", "   ", null)), List.of(false, true, true), true);

    @Test
    void ogniCellaTornaComEra() {
        assertEquals(COPIED, CopiedTable.decode(COPIED.encode()).orElseThrow());
        CopiedTable cell = new CopiedTable(List.of(), List.of(List.of("7\n-\n")), List.of(true), true);
        assertEquals(cell, CopiedTable.decode(cell.encode()).orElseThrow());
    }

    @Test
    void unFormatoRovinatoNonSiLegge() {
        byte[] good = COPIED.encode();
        for (int n = 0; n < good.length; n++) {
            assertTrue(CopiedTable.decode(Arrays.copyOf(good, n)).isEmpty(), "tagliato a " + n);
        }
        assertTrue(CopiedTable.decode("deer-client-table-1\n999999999\n".getBytes(StandardCharsets.UTF_8)).isEmpty());
        assertTrue(CopiedTable.decode("a\tb".getBytes(StandardCharsets.UTF_8)).isEmpty());
    }

    @Test
    void laTabellaNuovaTieneSpaziVuotiENull() {
        PastedTable t = PastedTable.of(COPIED, true);
        assertEquals(List.of("id", "code", "adresse"), t.columns());
        assertEquals(List.of(ImportType.INTEGER, ImportType.TEXT, ImportType.TEXT), t.types());
        List<List<Object>> values = t.values(new SqlitePlugin());
        assertEquals(List.of("  A   4  ", "A 4", "A\t4", "ABC  ", "ABC", "   "),
                values.stream().map(r -> r.get(1)).toList());
        assertEquals(Arrays.asList("", null), values.subList(4, 6).stream().map(r -> r.get(2)).toList());
    }

    @Test
    void unaColonnaDiTestoRestaDiTestoSalvoLeDateEsatte() {
        CopiedTable c = new CopiedTable(List.of("codice", "giorno", "misto", "numero"), List.of(
                List.of("42", "2024-01-31", "2024-01-31", "42"), Arrays.asList("43", null, "31/01/2024", null)),
                List.of(true, true, true, false), true);
        assertEquals(List.of(ImportType.TEXT, ImportType.DATE, ImportType.TEXT, ImportType.INTEGER),
                PastedTable.of(c, true).types());
    }

    @Test
    void lIntestazioneDichiarataSiRiconosceAncheNellHtmlDiAltri() {
        assertTrue(HtmlTables.startsWithHeader("<table><thead><tr><th>a</th><th>b</th></tr></thead>"
                + "<tr><td>1</td><td>2</td></tr></table>"));
        assertFalse(HtmlTables.startsWithHeader("<table><tr><th>a</th><td>1</td></tr></table>"));
        assertFalse(HtmlTables.startsWithHeader("<table><tr><td>a</td></tr></table>"));
        assertFalse(HtmlTables.startsWithHeader("a\tb"));
        assertFalse(HtmlTables.startsWithHeader(null));
    }
}
