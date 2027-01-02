package deer.client.analysis.querystats;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import deer.client.analysis.querystats.MetricRegression.Reading;
import org.junit.jupiter.api.Test;

class MetricRegressionTest {
    @Test
    void peggiorateSoloQuelleCheConsumanoMoltoDiPiu() {
        var before = Map.of(1L, new Reading("a", 10, 100), 2L, new Reading("b", 10, 100));
        var after = Map.of(1L, new Reading("a", 10, 300), 2L, new Reading("b", 99, 110), 3L,
                new Reading("c", 1, 900));
        assertEquals(java.util.List.of(1L),
                MetricRegression.worse(before, after).stream().map(MetricRegression.Change::query).toList());
    }
}
