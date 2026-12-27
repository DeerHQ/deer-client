package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ConfrontoRigheTest {

    private static List<Object> row(Object... v) {
        return Arrays.asList(v);
    }

    @Test
    void dueRigheSiConfrontanoColonnaPerColonna() {
        assertEquals(Set.of(1, 3), RowComparison.differing(row(1, "Ada", 10, null), row(1, "Grace", 10, "x")));
        assertTrue(RowComparison.differing(row(1, new BigDecimal("10.0")), row(1, 10)).isEmpty(),
                "i numeri si confrontano come numeri");
    }

    @Test
    void dueRisultatiSiAccoppianoPerChiaveAncheConColonneInAltroOrdine() {
        List<String> left = List.of("id", "nome", "citta");
        List<String> right = List.of("CITTA", "ID", "NOME");
        List<List<Object>> a = List.of(row(1, "Ada", "Londra"), row(2, "Grace", "Boston"), row(3, "Alan", null));
        List<List<Object>> b = List.of(row("Londra", 1, "Ada"), row("New York", 2, "Grace"), row("Roma", 9, "Ugo"));
        assertTrue(RowComparison.sameColumns(left, right));
        RowComparison.Result r = RowComparison.compare(left, a, right, b, List.of("id"));
        assertEquals(1, r.count(RowComparison.Status.SAME));
        assertEquals(1, r.count(RowComparison.Status.DIFFERENT));
        assertEquals(1, r.count(RowComparison.Status.ONLY_LEFT));
        assertEquals(1, r.count(RowComparison.Status.ONLY_RIGHT));
        RowComparison.Pair grace = r.pairs().get(1);
        assertEquals(Set.of(2), grace.differing());
        assertEquals(RowComparison.Status.ONLY_LEFT, r.pairs().get(2).status());
        assertNull(r.pairs().get(3).left());
        assertEquals(List.of(1, 2, 0), r.rightIndex());
    }

    @Test
    void senzaChiaviSiConfrontaPerPosizioneEUnaChiaveMancanteSiRifiuta() {
        RowComparison.Result r = RowComparison.compare(List.of("a"), List.of(row(1), row(2)), List.of("a"),
                List.of(row(1)), List.of());
        assertEquals(1, r.count(RowComparison.Status.SAME));
        assertEquals(1, r.count(RowComparison.Status.ONLY_LEFT));
        assertThrows(IllegalArgumentException.class, () -> RowComparison.compare(List.of("a"), List.of(),
                List.of("b"), List.of(), List.of("a")));
        assertFalse(RowComparison.sameColumns(List.of("a"), List.of("a", "b")));
    }

    @Test
    void lerigheConLaStessaChiaveSiAccoppianoInOrdine() {
        RowComparison.Result r = RowComparison.compare(List.of("k", "v"), List.of(row(1, "a"), row(1, "b")),
                List.of("k", "v"), List.of(row(1, "a"), row(1, "c")), List.of("k"));
        assertEquals(1, r.count(RowComparison.Status.SAME));
        assertEquals(1, r.count(RowComparison.Status.DIFFERENT));
    }
}
