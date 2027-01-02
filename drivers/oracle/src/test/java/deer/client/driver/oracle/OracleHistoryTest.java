package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.db.history.Comparison;
import deer.client.db.history.Interval;
import deer.client.db.history.PerformanceHistory.Dimension;
import deer.client.db.history.PerformanceHistory.Source;
import deer.client.db.history.Snapshot;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class OracleHistoryTest {
    private final OracleHistory history = new OracleHistory(s -> "'" + s + "'");
    private final LocalDateTime start = LocalDateTime.of(2026, 1, 1, 8, 0);
    private final Snapshot a = new Snapshot(1, 7, 1, start.plusHours(1), start, 0);
    private final Snapshot b = new Snapshot(2, 7, 1, start.plusHours(2), start, 1);

    @Test
    void laFonteLiberaNonLeggeNullaConLicenza() {
        Interval i = new Interval(a, b);
        String sent = String.join("\\n", history.snapshotsSql(Source.FREE), history.metricsSql(Source.FREE, i),
                history.reportSql(Source.FREE, i), history.createSnapshot(Source.FREE)).toLowerCase(Locale.ROOT);
        for (String name : history.licensedNames()) {
            assertFalse(sent.contains(name), name);
        }
        assertThrows(UnsupportedOperationException.class,
                () -> history.activitySql(Source.FREE, i, Dimension.WAIT, Map.of()));
        assertThrows(UnsupportedOperationException.class, () -> history.findingsSql(Source.FREE, i));
    }

    @Test
    void unIntervalloACavalloDiUnRiavvioSiRifiuta() {
        Snapshot after = new Snapshot(3, 7, 1, start.plusHours(3), start.plusHours(2), 0);
        Assertions.assertTrue(Interval.of(b, after).isEmpty());
    }

    @Test
    void ilConfrontoMetteInTestaIlCarico() {
        var out = Comparison.of(List.of(List.of("TIME", "DB time", "10"), List.of("LOAD", "user commits", "1")), 100,
                List.of(List.of("TIME", "DB time", "500"), List.of("LOAD", "user commits", "900")), 100);
        Assertions.assertEquals("DB time", out.getFirst().name());
    }
}
