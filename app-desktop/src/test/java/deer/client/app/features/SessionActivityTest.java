package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class SessionActivityTest {
    @Test
    void leDifferenzeNonSonoMaiNegative() {
        assertEquals(BigDecimal.ZERO, SessionActivity.delta(BigDecimal.TEN, BigDecimal.ONE));
        assertEquals(new BigDecimal("9"), SessionActivity.delta(BigDecimal.ONE, BigDecimal.TEN));
        assertNull(SessionActivity.delta(null, BigDecimal.TEN), "senza una lettura precedente non è zero");
    }

    @Test
    void iGruppiSommanoSoloIDatiChePresenti() {
        List<List<Object>> rows = List.of(List.of("psql", "5"), List.of("psql", "x"), List.of("app", "x"));
        assertEquals(List.of(Arrays.asList("psql", 2, new BigDecimal("5")), Arrays.asList("app", 1, null)),
                SessionActivity.group(rows, 0, List.of(1)));
    }

    @Test
    void laTestaDellaCatenaContaAncheChiAspettaIndirettamente() {
        var blockers = SessionActivity.blockers(List.of(Arrays.asList("1", null, "a", "p", "30"),
                Arrays.asList("2", "1", "b", "p", "10"), Arrays.asList("3", "2", "c", "p", null)));
        assertEquals(List.of("1", "2"), blockers.stream().map(SessionActivity.Blocker::id).toList());
        assertEquals(2, blockers.getFirst().stopped());
        assertEquals(List.of(true, false), blockers.stream().map(SessionActivity.Blocker::head).toList());
    }
}
