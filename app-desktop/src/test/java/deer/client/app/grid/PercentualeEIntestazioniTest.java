package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import java.math.BigDecimal;
import java.sql.Types;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** La percentuale del totale nel raggruppamento, e i testi delle intestazioni delle colonne. */
class PercentualeEIntestazioniTest {
    @Test
    void laPercentualeDelTotaleHaDueDecimaliENienteSeIlTotaleEZero() {
        assertEquals(new BigDecimal("33.33"), Grouping.percent(BigDecimal.ONE, BigDecimal.valueOf(3)));
        assertEquals(new BigDecimal("100.00"), Grouping.percent(BigDecimal.TEN, BigDecimal.TEN));
        assertNull(Grouping.percent(BigDecimal.ONE, BigDecimal.ZERO));
        assertNull(Grouping.percent(null, BigDecimal.TEN));
    }

    @Test
    void ilTotaleDiUnaColonnaSommaIGruppiConINumeri() {
        List<Grouping.Group> g = Grouping.group(List.of(Arrays.asList("a", 10), Arrays.asList("b", null),
                Arrays.asList("a", 5), Arrays.asList("c", 25)), List.of(0), List.of(1));
        BigDecimal total = Grouping.total(g, 0);
        assertEquals(0, new BigDecimal("40").compareTo(total));
        assertEquals(new BigDecimal("37.50"), Grouping.percent(g.getFirst().sums().getFirst(), total));
    }

    @Test
    void lIntestazioneMostraIlTipoSoloSeRichiesto() {
        ColumnInfo c = new ColumnInfo("importo", "NUMERIC", Types.NUMERIC, "vendite.ordini");
        assertEquals("importo", ColumnHeaders.text(c, false));
        assertEquals("importo\nnumeric", ColumnHeaders.text(c, true));
        assertEquals("x", ColumnHeaders.text(new ColumnInfo("x", "", Types.OTHER), true));
    }

    @Test
    void ilSuggerimentoDiceLaTabellaDOrigineQuandoSiSa() {
        String tip = ColumnHeaders.tooltip(new ColumnInfo("importo", "NUMERIC", Types.NUMERIC, "vendite.ordini"), false);
        assertTrue(tip.startsWith("NUMERIC\n"));
        assertTrue(tip.contains("vendite.ordini"));
        String none = ColumnHeaders.tooltip(new ColumnInfo("somma", "NUMERIC", Types.NUMERIC), false);
        assertEquals("NUMERIC", none);
        assertFalse(new ColumnInfo("a", "t", 1, null).sourceTable() == null);
    }
}
