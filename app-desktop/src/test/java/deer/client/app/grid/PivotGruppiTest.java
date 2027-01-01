package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.Aggregation;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class PivotGruppiTest {
    private static final List<List<Object>> ROWS = List.of(List.of("a", "x", 1), List.of("a", "y", 2),
            List.of("b", "x", 4), List.of("a", "x", 8));

    @Test
    void iGruppiDelDatabaseDannoLaStessaPivotDelleRighe() throws Exception {
        PivotTable local = PivotTable.compute(ROWS, List.of(0), List.of(1), 2, Aggregation.SUM);
        PivotTable server = PivotTable.fromGroups(
                List.of(List.of("a", "x", sum(9)), List.of("a", "y", sum(2)), List.of("b", "x", sum(4))),
                List.of(List.of("a", sum(11)), List.of("b", sum(4))),
                List.of(List.of("x", sum(13)), List.of("y", sum(2))), List.of(sum(15)), 1, 1, 0);
        assertEquals(local, server);
    }

    @Test
    void leRigheDiUnaCellaSommateDannoIlSuoValore() {
        assertEquals(List.of(ROWS.get(0), ROWS.get(3)), PivotPanel.rowsOf(ROWS, List.of(0, 1), List.of("a", "x")));
    }

    @Test
    void laDefinizioneSalvataSiRiapreUguale() throws Exception {
        PivotSpec spec = new PivotSpec(List.of("città"), List.of("anno = 1"), List.of(
                new PivotSpec.Measure("importo", Aggregation.SUM), new PivotSpec.Measure(null, Aggregation.COUNT)),
                true);
        assertEquals(spec, PivotSpec.read(spec.write()));
    }

    private static BigDecimal sum(int value) {
        return BigDecimal.valueOf(value);
    }
}
