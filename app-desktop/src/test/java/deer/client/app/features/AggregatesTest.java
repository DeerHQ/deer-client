package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.Aggregates.Result;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class AggregatesTest {
    @Test
    void numeriDiTipiDiversiSiSommanoInBigDecimalSenzaErroriDiArrotondamento() {
        Result r = Aggregates.compute(Arrays.asList(0.1, 0.2, 1, 2L, new BigDecimal("3.50"), null,
                BigInteger.TEN));
        assertEquals(7, r.count());
        assertEquals(1, r.nulls());
        assertEquals(6, r.distinct());
        assertEquals(0, new BigDecimal("16.8").compareTo(r.sum().orElseThrow()));
        assertEquals("2.8", Aggregates.format(r.average().orElseThrow()));
        assertEquals(Optional.of(0.1), r.min());
        assertEquals(Optional.of(BigInteger.TEN), r.max());
    }

    @Test
    void conUnTestoNonCiSonoSommaEMediaMaMinimoEMassimoSi() {
        Result r = Aggregates.compute(List.of("pera", "Mela", "arancia", "pera"));
        assertEquals(4, r.count());
        assertEquals(3, r.distinct());
        assertTrue(r.sum().isEmpty());
        assertTrue(r.average().isEmpty());
        assertEquals(Optional.of("Mela"), r.min());
        assertEquals(Optional.of("pera"), r.max());
    }

    @Test
    void leDateSiConfrontanoComeDate() {
        Result r = Aggregates.compute(List.of(LocalDate.of(2026, 3, 1), LocalDate.of(2025, 12, 31),
                LocalDate.of(2026, 1, 15)));
        assertEquals(Optional.of(LocalDate.of(2025, 12, 31)), r.min());
        assertEquals(Optional.of(LocalDate.of(2026, 3, 1)), r.max());
    }

    @Test
    void valoriMistiSiConfrontanoComeTesto() {
        Result r = Aggregates.compute(List.of(10, "9", LocalDate.of(2026, 1, 1)));
        assertTrue(r.sum().isEmpty());
        assertEquals(Optional.of(10), r.min());
        assertEquals(Optional.of("9"), r.max());
    }

    @Test
    void soloNullONienteNonDaStatistiche() {
        Result r = Aggregates.compute(Arrays.asList(null, null));
        assertEquals(2, r.count());
        assertEquals(2, r.nulls());
        assertEquals(0, r.distinct());
        assertTrue(r.sum().isEmpty());
        assertTrue(r.min().isEmpty());
        assertEquals(Result.EMPTY, Aggregates.compute(List.of()));
    }

    @Test
    void iByteUgualiContanoUnaVoltaSolaTraIDistinti() {
        Result r = Aggregates.compute(List.of(new byte[] {1, 2}, new byte[] {1, 2}, new byte[] {3}));
        assertEquals(2, r.distinct());
    }

    @Test
    void nanNonEUnNumeroDaSommare() {
        assertTrue(Aggregates.compute(List.of(1.0, Double.NaN)).sum().isEmpty());
    }

    @Test
    void laMediaSiMostraAlPiuConDieciDecimaliSenzaZeriInutili() {
        Result r = Aggregates.compute(List.of(1, 1, 2));
        assertEquals("1.3333333333", Aggregates.format(r.average().orElseThrow()));
        assertEquals("100", Aggregates.format(new BigDecimal("1E+2")));
        assertEquals("2.5", Aggregates.format(new BigDecimal("2.500")));
    }
}
