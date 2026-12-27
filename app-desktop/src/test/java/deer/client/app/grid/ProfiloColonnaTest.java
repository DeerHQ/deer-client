package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Il profilo di una colonna: sulle righe caricate e dalle risposte del server. */
class ProfiloColonnaTest {
    @Test
    void ilProfiloDeiNumeriContaNullDistintiEFaLaMedia() {
        ColumnProfile p = ColumnProfile.local(Arrays.asList(1, 2, 2, null, 10, 2.0, null));
        assertEquals(7, p.rows());
        assertEquals(2, p.nulls());
        assertEquals(3, p.distinct(), "2 e 2.0 sono lo stesso valore");
        assertEquals(1, p.min());
        assertEquals(10, p.max());
        assertEquals(0, new BigDecimal("3.4").compareTo(p.average()));
        assertTrue(p.numeric());
        assertEquals(2, ((Number) p.top().getFirst().value()).intValue());
        assertEquals(3, p.top().getFirst().count());
        assertEquals(ColumnProfile.BINS, p.histogram().size());
        assertEquals(5, p.histogram().stream().mapToLong(ColumnProfile.Bin::count).sum());
        assertEquals(1, p.histogram().getLast().count(), "il massimo cade nell'ultima classe");
        assertEquals(10.0, p.histogram().getLast().to());
    }

    @Test
    void iTestiNonHannoMediaNeIstogrammaMaIValoriPiuFrequenti() {
        List<Object> values = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            values.add("v" + (i % 12));
        }
        ColumnProfile p = ColumnProfile.local(values);
        assertFalse(p.numeric());
        assertNull(p.average());
        assertTrue(p.histogram().isEmpty());
        assertEquals(ColumnProfile.TOP, p.top().size());
        assertEquals(2, p.top().getFirst().count());
        assertEquals("v0", p.top().getFirst().value(), "a parità di conteggio, in ordine");
        assertEquals(12, p.distinct());
    }

    @Test
    void leDateHannoLIstogrammaNelTempo() {
        ColumnProfile p = ColumnProfile.local(List.of("2026-01-01", "2026-01-05", "2026-01-11"));
        assertTrue(p.temporal());
        assertEquals(ColumnProfile.BINS, p.histogram().size());
        assertEquals("2026-01-01", p.min());
    }

    @Test
    void unaColonnaVuotaOConUnSoloValoreNonSiRompe() {
        ColumnProfile empty = ColumnProfile.local(Arrays.asList(null, null));
        assertEquals(2, empty.nulls());
        assertEquals(0, empty.distinct());
        assertNull(empty.min());
        assertTrue(empty.histogram().isEmpty());
        ColumnProfile one = ColumnProfile.local(List.of(5, 5));
        assertEquals(1, one.histogram().size());
        assertEquals(2, one.histogram().getFirst().count());
    }

    @Test
    void ilProfiloDalServerUsaLeRigheDelleQueryDelPlugin() {
        ColumnProfile p = ColumnProfile.fromServer(Arrays.asList(100L, 90, 7, 1, 50, new BigDecimal("12.5")),
                List.of(Arrays.asList(3, 40L), Arrays.asList(7, 41L)),
                List.of(Arrays.asList(0, 10), Arrays.asList(9.0, 5), Arrays.asList(10, 2)));
        assertEquals(100, p.rows());
        assertEquals(10, p.nulls());
        assertEquals(7, p.distinct());
        assertEquals(0, new BigDecimal("12.5").compareTo(p.average()));
        assertEquals(7, p.top().getFirst().value(), "il più frequente per primo");
        assertEquals(ColumnProfile.BINS, p.histogram().size());
        assertEquals(10, p.histogram().getFirst().count());
        assertEquals(7, p.histogram().getLast().count(), "la classe del massimo va nell'ultima");
        assertEquals(1.0, p.histogram().getFirst().from());
        assertEquals(4.9, ColumnProfile.serverWidth(1, 50), 1e-9);
    }
}
