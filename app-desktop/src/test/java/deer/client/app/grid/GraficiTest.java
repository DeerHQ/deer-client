package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.Aggregation;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TimeZone;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** I dati dei grafici calcolati dalle righe: aggregazioni, categorie, punti, tempo. */
class GraficiTest {
    private static final List<List<Object>> ROWS = List.of(
            Arrays.asList("Roma", 10, "2026-01-02"),
            Arrays.asList("Milano", 5, "2026-01-01"),
            Arrays.asList("Roma", 2.5, "2026-01-02 12:00:00"),
            Arrays.asList(null, 7, "non è una data"),
            Arrays.asList("Roma", null, "2026-01-01T00:00"));

    @Test
    void lAccumulatoreFaComeIlDatabaseConINull() {
        Accumulator sum = new Accumulator(Aggregation.SUM);
        Accumulator count = new Accumulator(Aggregation.COUNT);
        Accumulator avg = new Accumulator(Aggregation.AVG);
        Accumulator min = new Accumulator(Aggregation.MIN);
        Accumulator max = new Accumulator(Aggregation.MAX);
        for (Object v : Arrays.asList(4, null, "6", 2.0)) {
            for (Accumulator a : List.of(sum, count, avg, min, max)) {
                a.add(v);
            }
        }
        assertEquals(0, new BigDecimal("12").compareTo((BigDecimal) sum.result()));
        assertEquals(3L, count.result());
        assertEquals(4.0, avg.doubleResult(), 1e-9);
        assertEquals(2.0, min.result());
        assertEquals("6", max.result());
        assertNull(new Accumulator(Aggregation.AVG).result(), "senza numeri la media non c'è");
        Accumulator text = new Accumulator(Aggregation.MAX);
        text.add("pera");
        text.add("Mela");
        assertEquals("pera", text.result());
    }

    @Test
    void leCategorieRaggruppanoAggreganoEOrdinanoConNullInFondo() {
        ChartModel.Categories c = ChartModel.categories(ROWS, 0, List.of(1), List.of("Somma"), Aggregation.SUM, "Righe");
        assertEquals(List.of("Milano", "Roma", "[NULL]"), c.categories());
        assertEquals(List.of(5.0, 12.5, 7.0), c.series().getFirst().values());
        assertFalse(c.truncated());
        ChartModel.Categories avg = ChartModel.categories(ROWS, 0, List.of(1), List.of("Media"), Aggregation.AVG, "R");
        assertEquals(6.25, avg.series().getFirst().values().get(1), 1e-9);
    }

    @Test
    void senzaColonneYIlConteggioContaLeRighe() {
        ChartModel.Categories c = ChartModel.categories(ROWS, 0, List.of(), List.of(), Aggregation.COUNT, "Righe");
        assertEquals("Righe", c.series().getFirst().name());
        assertEquals(List.of(1.0, 3.0, 1.0), c.series().getFirst().values());
    }

    @Test
    void troppeCategorieSiFermanoAlLimite() {
        List<List<Object>> many = new ArrayList<>();
        for (int i = 0; i < ChartModel.MAX_CATEGORIES + 5; i++) {
            many.add(List.of("c" + i, 1));
        }
        ChartModel.Categories c = ChartModel.categories(many, 0, List.of(1), List.of("y"), Aggregation.SUM, "R");
        assertTrue(c.truncated());
        assertEquals(ChartModel.MAX_CATEGORIES, c.categories().size());
    }

    @Test
    void laTortaTieneGliSpicchiPiuGrandiESommaGliAltri() {
        ChartModel.Categories c = new ChartModel.Categories(List.of("a", "b", "c", "d", "e", "f"),
                List.of(new ChartModel.Series("y", Arrays.asList(1.0, 9.0, null, 2.0, -4.0, 5.0))), false);
        assertEquals(List.of(new ChartModel.Slice("a", 1), new ChartModel.Slice("b", 9), new ChartModel.Slice("d", 2),
                new ChartModel.Slice("f", 5)), ChartModel.slices(c, 4, n -> "altre " + n));
        assertEquals(List.of(new ChartModel.Slice("b", 9), new ChartModel.Slice("f", 5),
                new ChartModel.Slice("altre 2", 3)), ChartModel.slices(c, 3, n -> "altre " + n),
                "restano nell'ordine delle categorie, e la somma della torta non cambia");
    }

    @Test
    void laDispersioneTieneSoloLeCoppieDiNumeri() {
        List<ChartModel.Points> p = ChartModel.scatter(ROWS, 1, List.of(1), List.of("y"));
        assertEquals(4, p.getFirst().size());
    }

    @Test
    void laSerieTemporaleLeggeLeDateEAggregaPerIstante() {
        List<ChartModel.Points> p = ChartModel.timeSeries(ROWS, 2, List.of(1), List.of("y"), Aggregation.SUM, "R");
        ChartModel.Points s = p.getFirst();
        // 2026-01-01 (5, poi NULL: solo 5), 2026-01-02 (10), 2026-01-02 12:00 (2.5); la riga senza data salta.
        assertEquals(3, s.size());
        assertEquals((long) AnalysisValues.epochMillis("2026-01-01"), (long) s.x()[0]);
        assertEquals(5.0, s.y()[0]);
        assertEquals(10.0, s.y()[1]);
        assertEquals(2.5, s.y()[2]);
        assertTrue(ChartModel.looksTemporal(ROWS, 2));
        assertFalse(ChartModel.looksTemporal(ROWS, 0));
    }

    @Test
    void leRigheGiaAggregateDalServerDiventanoCategorie() {
        ChartModel.Categories c = ChartModel.aggregated(List.of(Arrays.asList("a", 3, null), Arrays.asList(null, 1, 2)),
                List.of("s1", "s2"));
        assertEquals(List.of("a", "[NULL]"), c.categories());
        assertEquals(Arrays.asList(3.0, 1.0), c.series().get(0).values());
        assertEquals(Arrays.asList(null, 2.0), c.series().get(1).values());
    }

    /** Un {@code timestamptz} di PostgreSQL è nel fuso del computer, e il grafico dice le stesse ore. */
    @Test
    void lAsseDelTempoDiceLeOreDellaGriglia() {
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Rome"));
        try {
            String cell = "2026-07-01 00:00:00.0+02:00";
            ZoneId zone = AnalysisValues.zone(Stream.of("infinity", cell));
            assertEquals("2026-07-01", AnalysisValues.formatMillis(AnalysisValues.epochMillis(cell), zone));
            assertEquals(ZoneId.of("Europe/Rome"),
                    AnalysisValues.zone(Stream.of("2000-01-01 00:59:59.999999999999+01:00")));
            assertEquals(ZoneOffset.UTC, AnalysisValues.zone(Stream.of("2026-07-01 00:00:00.0")));
            assertEquals(ZoneOffset.UTC, AnalysisValues.zone(Stream.of("2026-07-01T00:00Z", cell)));
            assertEquals(ZoneOffset.UTC, AnalysisValues.zone(Stream.of((Object) null)));
        } finally {
            TimeZone.setDefault(before);
        }
    }

    @Test
    void leDateSiLeggonoInMoltiFormati() {
        long day = 1_767_225_600_000L; // 2026-01-01T00:00Z
        assertEquals(day, AnalysisValues.epochMillis("2026-01-01"));
        assertEquals(day + 999, AnalysisValues.epochMillis("2026-01-01 00:00:00.999999999999"));
        assertEquals(day + 999, AnalysisValues.epochMillis("2026-01-01 01:00:00.999999999999+01:00"));
        assertEquals(day + 3_600_000, AnalysisValues.epochMillis("2026-01-01 01:00:00"));
        assertEquals(day + 3_600_000, AnalysisValues.epochMillis("2026-01-01T01:00"));
        assertEquals(day, AnalysisValues.epochMillis("2026-01-01T01:00+01"));
        assertEquals(day, AnalysisValues.epochMillis("2026-01-01T01:00:00+0100"));
        assertEquals(day, AnalysisValues.epochMillis("2026-01-01T00:00:00Z"));
        assertEquals(day, AnalysisValues.epochMillis(java.time.LocalDate.of(2026, 1, 1)));
        assertEquals(day, AnalysisValues.epochMillis(new java.util.Date(day)));
        assertNull(AnalysisValues.epochMillis("2026-13-45"));
        assertNull(AnalysisValues.epochMillis("ciao"));
        assertNull(AnalysisValues.epochMillis(42));
        assertEquals("2026-01-01", AnalysisValues.formatMillis(day));
        assertEquals("2026-01-01 01:00", AnalysisValues.formatMillis(day + 3_600_000));
    }

    @Test
    void lIdentitaUnisceINumeriUgualiETieneDistintoIlNull() {
        assertEquals(AnalysisValues.identity(1), AnalysisValues.identity(new BigDecimal("1.00")));
        assertFalse(AnalysisValues.identity(null).equals(AnalysisValues.identity("null")));
        assertNotNull(AnalysisValues.number("3.5"));
        assertNull(AnalysisValues.number(true));
    }

    /** Due categorie con la stessa etichetta starebbero nello stesso posto dell'asse, e una coprirebbe l'altra. */
    @Test
    void ogniCategoriaHaUnEtichettaSua() {
        String lungo = "x".repeat(90);
        List<List<Object>> rows = List.of(Arrays.asList(null, 4), List.of("[NULL]", 6), List.of(lungo + "a", 1),
                List.of(lungo + "b", 2));
        String shortened = "x".repeat(79) + "…";
        List<String> labels = List.of("\"[NULL]\"", shortened, shortened + " (2)", "[NULL]");
        ChartModel.Categories local = ChartModel.categories(rows, 0, List.of(1), List.of("importo"), Aggregation.SUM, "");
        assertEquals(labels, local.categories());
        assertEquals(List.of(6.0, 1.0, 2.0, 4.0), local.series().getFirst().values());
        ChartModel.Categories server = ChartModel.aggregated(rows, List.of("importo"));
        assertEquals(List.of("[NULL]", "\"[NULL]\"", shortened, shortened + " (2)"), server.categories());
        assertEquals(List.of(4.0, 6.0, 1.0, 2.0), server.series().getFirst().values());
    }

    /** Una torta non mostra un saldo negativo: il pannello deve sapere quante categorie mancano. */
    @Test
    void laTortaContaLeCategorieNegative() {
        ChartModel.Categories c = ChartModel.aggregated(List.of(List.of("A", -5), List.of("B", 10), List.of("C", 0),
                java.util.Arrays.asList("D", null)), List.of("importo"));
        assertEquals(1, ChartModel.negatives(c));
        assertEquals(List.of(new ChartModel.Slice("B", 10)), ChartModel.slices(c, 4, n -> "altre " + n));
    }
}
