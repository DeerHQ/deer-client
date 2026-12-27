package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class RaggruppamentoTest {
    private static final List<List<Object>> ROWS = List.of(
            Arrays.asList("Roma", "A", 10),
            Arrays.asList("Milano", "B", 5),
            Arrays.asList("Roma", "B", 2.5),
            Arrays.asList(null, "A", null),
            Arrays.asList("Roma", "A", "3"));

    @Test
    void contaESommaPerGruppoConNullInFondo() {
        List<Grouping.Group> g = Grouping.group(ROWS, List.of(0), List.of(2));
        assertEquals(3, g.size());
        assertEquals(List.of("Milano"), g.get(0).key());
        assertEquals(1, g.get(0).count());
        assertEquals(0, new BigDecimal("5").compareTo(g.get(0).sums().get(0)));
        assertEquals(List.of("Roma"), g.get(1).key());
        assertEquals(3, g.get(1).count());
        assertEquals(0, new BigDecimal("15.5").compareTo(g.get(1).sums().get(0)));
        assertEquals(Arrays.asList((Object) null), g.get(2).key());
        assertNull(g.get(2).sums().get(0), "senza numeri la somma è vuota");
    }

    @Test
    void piuColonneDiRaggruppamento() {
        List<Grouping.Group> g = Grouping.group(ROWS, List.of(0, 1), List.of());
        assertEquals(4, g.size());
        assertEquals(List.of("Roma", "A"), g.get(1).key());
        assertEquals(2, g.get(1).count());
    }

    @Test
    void numeriUgualiFannoUnSoloGruppo() {
        List<Grouping.Group> g = Grouping.group(List.of(List.of(1), List.of(new BigDecimal("1.00")), List.of(2)),
                List.of(0), List.of());
        assertEquals(2, g.size());
        assertEquals(2, g.getFirst().count());
    }
}
