package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.Aggregates.Result;
import deer.client.engine.ValueFormatter;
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

    /** Il tipo del numero e l'array che porta i byte non fanno un valore diverso. */
    @Test
    void iDistintiSiContanoSulValore() {
        assertEquals(1, Aggregates.compute(List.of(1, 1.0, 1L, new BigDecimal("1.00"))).distinct());
        assertEquals(2, Aggregates.compute(List.of(1, "1")).distinct());
        assertEquals(1, Aggregates.compute(List.of(binary(2, 1, 2), binary(2, 1, 2), new byte[] {1, 2})).distinct());
        assertEquals(2, Aggregates.compute(List.of(binary(2, 1, 2), binary(2, 1, 3))).distinct());
        assertEquals(2, Aggregates.compute(List.of(binary(9, 1, 2), binary(9, 1, 2))).distinct(), "letti in parte");
    }

    private static ValueFormatter.Binary binary(long length, int... head) {
        byte[] b = new byte[head.length];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) head[i];
        }
        return new ValueFormatter.Binary(b, length);
    }

    /** Il limite dei decimali è della sola media, e non fa zero una media piccola. */
    @Test
    void iValoriPiccoliNonDiventanoZero() {
        Aggregates.Result r = Aggregates.compute(List.of(new BigDecimal("0.000000000001"),
                new BigDecimal("0.000000000002")));
        assertEquals("0.000000000003", Aggregates.format(r.sum().orElseThrow()));
        assertEquals("0.000000000001", Aggregates.format(r.min().orElseThrow()));
        assertEquals("0.000000000002", Aggregates.format(r.max().orElseThrow()));
        assertEquals("0.0000000000015", Aggregates.format(r.average().orElseThrow()));
        Aggregates.Result third = Aggregates.compute(List.of(new BigDecimal("0.000000000001"), 0, 0));
        assertEquals("0.0000000000003333333333", Aggregates.format(third.average().orElseThrow()));
    }
}
