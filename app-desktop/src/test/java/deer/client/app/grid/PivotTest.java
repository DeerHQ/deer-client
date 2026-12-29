package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.db.Aggregation;
import deer.client.engine.ValueFormatter;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** La tabella pivot sulle righe caricate: celle, totali, CSV, limiti. */
class PivotTest {
    private static final List<List<Object>> ROWS = List.of(
            Arrays.asList("Nord", "2025", 10),
            Arrays.asList("Nord", "2026", 20),
            Arrays.asList("Sud", "2025", 5),
            Arrays.asList("Nord", "2025", 30),
            Arrays.asList("Sud, isole", "2026", null));

    private static double d(Object v) {
        return ((Number) v).doubleValue();
    }

    @Test
    void laPivotSommaPerRigaEColonnaConITotali() throws Exception {
        PivotTable p = PivotTable.compute(ROWS, List.of(0), List.of(1), 2, Aggregation.SUM);
        assertEquals(List.of(List.of("Nord"), List.of("Sud"), List.of("Sud, isole")), p.rowKeys());
        assertEquals(List.of(List.of("2025"), List.of("2026")), p.columnKeys());
        assertEquals(40.0, d(p.cells().get(0).get(0)));
        assertEquals(20.0, d(p.cells().get(0).get(1)));
        assertEquals(5.0, d(p.cells().get(1).get(0)));
        assertNull(p.cells().get(1).get(1), "nessuna riga: cella vuota");
        assertNull(p.cells().get(2).get(1), "solo NULL: la somma non c'è");
        assertEquals(60.0, d(p.rowTotals().get(0)));
        assertEquals(45.0, d(p.columnTotals().get(0)));
        assertEquals(65.0, d(p.grandTotal()));
    }

    @Test
    void iTotaliDellaMediaSonoLaMediaVeraNonLaMediaDelleCelle() throws Exception {
        PivotTable p = PivotTable.compute(ROWS, List.of(0), List.of(1), 2, Aggregation.AVG);
        assertEquals(20.0, d(p.cells().get(0).get(0)));
        assertEquals(20.0, d(p.rowTotals().get(0)), "(10+20+30)/3");
        assertEquals(16.25, d(p.grandTotal()), 1e-9);
    }

    @Test
    void senzaValoreSiContanoLeRigheAncheConINull() throws Exception {
        PivotTable p = PivotTable.compute(ROWS, List.of(0), List.of(), -1, Aggregation.SUM);
        assertEquals(List.of(List.of()), p.columnKeys());
        assertEquals(3L, p.cells().get(0).getFirst());
        assertEquals(1L, p.cells().get(2).getFirst());
        assertEquals(5L, p.grandTotal());
    }

    @Test
    void ilCsvHaIntestazioneRigheTotaliEVirgoletteDoveServono() throws Exception {
        PivotTable p = PivotTable.compute(ROWS, List.of(0), List.of(1), 2, Aggregation.SUM);
        String csv = p.toCsv(List.of("zona"), "Totale", "importo");
        String[] lines = csv.split("\r\n");
        assertEquals("zona,2025,2026,Totale", lines[0]);
        assertEquals("Nord,40,20,60", lines[1]);
        assertEquals("Sud,5,,5", lines[2]);
        assertEquals("\"Sud, isole\",,,", lines[3]);
        assertEquals("Totale,45,20,65", lines[4]);
        assertEquals(5, lines.length);
    }

    @Test
    void ilCsvConSoleColonneHaUnUnicoTotaleSottoOgniIntestazione() throws Exception {
        PivotTable p = PivotTable.compute(ROWS, List.of(), List.of(1), 2, Aggregation.SUM);
        assertEquals("2025,2026,Totale\r\n45,20,65\r\n", p.toCsv(List.of(), "Totale", "importo"));
    }

    @Test
    void ilCsvSenzaColonneHaUnaSolaColonnaDiValori() throws Exception {
        PivotTable p = PivotTable.compute(ROWS, List.of(0), List.of(), 2, Aggregation.MAX);
        String csv = p.toCsv(List.of("zona"), "Totale", "importo");
        assertEquals("zona,importo\r\nNord,30\r\nSud,5\r\n\"Sud, isole\",\r\nTotale,30\r\n", csv);
    }

    @Test
    void troppeColonneNonSiCalcolano() {
        List<List<Object>> many = new ArrayList<>();
        for (int i = 0; i <= PivotTable.MAX_COLUMNS; i++) {
            many.add(List.of("r", "c" + i, 1));
        }
        assertThrows(PivotTable.TooLargeException.class,
                () -> PivotTable.compute(many, List.of(0), List.of(1), 2, Aggregation.SUM));
    }

    @Test
    void leChiaviConPiuColonneHannoLEtichettaConLaBarra() {
        assertEquals("Nord / [NULL] / 2", PivotTable.label(Arrays.asList("Nord", null, new BigDecimal("2.00"))));
    }

    /** La griglia mostra 64 byte di un binario, ma i gruppi si fanno su tutti. */
    @Test
    void dueBinariUgualiFinoAlByte64SonoDueGruppi() throws Exception {
        List<List<Object>> rows = List.of(List.of(binary(1), 10), List.of(binary(2), 20), List.of(binary(1), 5));
        assertEquals(List.of(2, 1), Grouping.group(rows, List.of(0), List.of(1)).stream().map(Grouping.Group::count)
                .toList());
        assertEquals(2, PivotTable.compute(rows, List.of(0), List.of(), 1, Aggregation.SUM).rowTotals().size());
    }

    private static ValueFormatter.Binary binary(int last) {
        byte[] b = new byte[65];
        b[64] = (byte) last;
        return new ValueFormatter.Binary(b, b.length);
    }

    /** Sedici cifre non bastano a un {@code BIGINT}: la media scendeva sotto il minimo. */
    @Test
    void laMediaTieneTutteLeCifreIntere() throws Exception {
        List<List<Object>> rows = List.of(List.of("A", 10000000000000001L), List.of("A", 10000000000000003L));
        PivotTable p = PivotTable.compute(rows, List.of(0), List.of(), 1, Aggregation.AVG);
        assertEquals(new BigDecimal("10000000000000002"), p.grandTotal());
        assertEquals(new BigDecimal("10000000000000002"), ColumnProfile.local(
                List.of(10000000000000001L, 10000000000000003L)).average());
        assertEquals(new BigDecimal("0.3333333333333333"), Accumulator.average(BigDecimal.ONE, 3));
        assertEquals(new BigDecimal("12345678901234567.1250005"),
                Accumulator.average(new BigDecimal("24691357802469134.250001"), 2));
    }
}
