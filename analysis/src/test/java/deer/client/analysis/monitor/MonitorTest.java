package deer.client.analysis.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MonitorTest {
    @Test
    void unRiavvioNonProduceAtteseNegative() {
        WaitBoard board = new WaitBoard(false);
        board.add(Map.of("Lock", 500d, "I/O", 900d), "ieri");
        board.add(Map.of("Lock", 800d, "I/O", 910d), "ieri");
        assertEquals("Lock", board.waits().getFirst().category());
        board.add(Map.of("Lock", 20d), "oggi");
        assertEquals(320d, board.waits().getFirst().interval());
        CounterRate rate = new CounterRate();
        rate.add(100, 0);
        assertEquals(Double.NaN, rate.add(5, 1_000_000_000L));
    }

    @Test
    void unSoloAvvisoAllInizioEAllaFine() {
        ThresholdWatch watch = new ThresholdWatch(new ThresholdWatch.Threshold(10, true, Duration.ofSeconds(20)));
        int[] values = {50, 50, 50, 50, 1, 1};
        StringBuilder alerts = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            watch.add(values[i], Instant.ofEpochSecond(10L * i)).ifPresent(a -> alerts.append(a.started() ? "I" : "F"));
        }
        assertEquals("IF", alerts.toString());
    }

    @Test
    void ilRapportoSiRileggeEUnControlloNonEseguitoNonRisolve() {
        HealthReport before = new HealthReport("prima", List.of(
                result("space", HealthReport.Status.FAILED, "a"), result("backup", HealthReport.Status.FAILED, "b")));
        HealthReport now = new HealthReport("dopo", List.of(
                result("space", HealthReport.Status.FAILED, "c"), result("backup", HealthReport.Status.NOT_RUN)));
        HealthReport.Change change = now.since(HealthReport.parse(before.serialize()));
        assertEquals("c", change.added().getFirst().object());
        assertEquals("a", change.resolved().getFirst().object());
        assertEquals("b", change.remaining().getFirst().object());
    }

    @Test
    void registroDifferenzeESceltePredefinite(@TempDir Path dir) throws Exception {
        var entries = LogEntries.read(List.of(List.of("2026-01-02 10:00:00.1 UTC [1] ERROR:  boom\n"
                + "2026-01-02 11:00:00 UTC [1] LOG:  ok")));
        assertEquals(1, LogEntries.filter(entries, LogEntries.Severity.ERROR, "", "2026-01-02", "BOOM").size());
        assertEquals(2, Tables.compare(Map.of("a", "1", "b", "2"), Map.of("a", "3")).size());
        assertFalse(new MonitorStore(dir).load("nuova").periodic());
    }

    private static HealthReport.Result result(String check, HealthReport.Status status, String... objects) {
        return new HealthReport.Result(check, "x", status,
                java.util.Arrays.stream(objects).map(o -> new HealthReport.Problem(o, "1")).toList(), "");
    }
}
