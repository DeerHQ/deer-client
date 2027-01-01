package deer.client.analysis.querystats;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class QueryStatsTest {
    private static final Instant T = Instant.parse("2026-01-01T00:00:00Z");

    private static List<QueryStatsStore.Read> reads(long a, double aMs, long b, double bMs) {
        return List.of(new QueryStatsStore.Read("1", "SELECT * FROM t WHERE nome = 'segretissimo'", a, aMs, 0, "", ""),
                new QueryStatsStore.Read("2", "SELECT * FROM u WHERE id = 424242", b, bMs, 0, "", ""));
    }

    private static QueryTimeline timeline(QueryStatsStore s, int from, int to) throws Exception {
        return QueryTimeline.of(s.snapshots("p", T, T.plus(Duration.ofDays(1))), Duration.ofHours(2),
                T.plus(Duration.ofHours(from)), T.plus(Duration.ofHours(to)));
    }

    @Test
    void peggiorataAzzeramentoEValoriNonSalvati(@TempDir Path dir) throws Exception {
        try (QueryStatsStore s = new QueryStatsStore(dir)) {
            s.record("p", T, 1, false, reads(10, 100, 10, 100), SqlFlavor.POSTGRESQL);
            s.record("p", T.plusSeconds(3600), 1, false, reads(20, 200, 20, 200), SqlFlavor.POSTGRESQL);
            // La prima rallenta di tre volte; la seconda è solo eseguita di più.
            s.record("p", T.plusSeconds(7200), 1, false, reads(30, 500, 70, 700), SqlFlavor.POSTGRESQL);
            // Azzeramento: contatori più piccoli.
            s.record("p", T.plusSeconds(10800), 1000, false, reads(1, 10, 1, 10), SqlFlavor.POSTGRESQL);
            QueryComparison c = QueryComparison.of(timeline(s, 0, 1), timeline(s, 1, 2));
            assertEquals(1, c.worse().size());
            assertEquals(20, c.worse().getFirst().difference(), 0.001);
            assertEquals(1, c.moreRuns().size());
            QueryTimeline after = timeline(s, 2, 3);
            assertEquals(1, after.restarts().size());
            assertTrue(after.samples().stream().allMatch(x -> x.calls() > 0 && x.totalMillis() >= 0));
            assertTrue(QueryComparison.of(timeline(s, 0, 1), after).worse().isEmpty());
            s.prune(T.plusSeconds(10800), 30, 1);
            assertTrue(s.texts("p").isEmpty());
            s.record("p", T, 1, false, reads(1, 1, 1, 1), SqlFlavor.POSTGRESQL);
        }
        String file = new String(Files.readAllBytes(dir.resolve(QueryStatsStore.FILE_NAME)),
                StandardCharsets.ISO_8859_1);
        assertFalse(file.contains("segretissimo"));
        assertFalse(file.contains("424242"));
    }

    @Test
    void costoDiUnaFotografiaConCinquemilaQuery(@TempDir Path dir) throws Exception {
        List<QueryStatsStore.Read> rows = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            rows.add(new QueryStatsStore.Read(String.valueOf(i), "SELECT * FROM t" + i + " WHERE id = " + i, 1, 1, 1,
                    "", ""));
        }
        try (QueryStatsStore s = new QueryStatsStore(dir)) {
            long start = System.nanoTime();
            s.record("p", T, 1, false, rows, SqlFlavor.POSTGRESQL);
            System.out.println("Fotografia di 5000 query: " + (System.nanoTime() - start) / 1_000_000 + " ms, "
                    + s.size() + " byte");
            assertEquals(5000, s.texts("p").size());
        }
    }
}
