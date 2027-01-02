package deer.client.engine.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class LoadRunnerTest {
    @Test
    void scenarioPesiEPercentili() {
        LoadScenario s = LoadScenario.parse("utenti=2,4\nmassimo=900\n--- a peso=80\nSELECT 1\n--- b peso=20\nSELECT 2");
        assertEquals(LoadScenario.HARD_LIMIT, s.maxSessions());
        assertEquals("a", s.pick(79).name());
        assertEquals("b", s.pick(80).name());
        assertThrows(IllegalArgumentException.class, () -> LoadScenario.parse("utenti=0\n--- a\nSELECT 1"));

        var histogram = new LoadRunner.Histogram();
        for (int i = 1; i <= 100; i++) {
            histogram.add(i * 1000L);
        }
        assertEquals(95, histogram.percentile(95), 2);
        var report = new LoadReport(java.util.Map.of("users", "2"), 10,
                java.util.Map.of(LoadReport.ALL, histogram.figures()), java.util.Map.of("X", 1L), 0);
        assertEquals(report, LoadReport.read(report.save()));
    }
}
