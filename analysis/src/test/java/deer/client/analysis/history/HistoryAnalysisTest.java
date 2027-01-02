package deer.client.analysis.history;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.analysis.history.HistoryAnalysis.Gap;
import deer.client.analysis.history.HistoryAnalysis.PlanChange;
import deer.client.analysis.history.HistoryAnalysis.Point;
import deer.client.analysis.history.HistoryAnalysis.Use;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class HistoryAnalysisTest {
    private static Instant at(long seconds) {
        return Instant.ofEpochSecond(seconds);
    }

    @Test
    void unTrattoSenzaRaccoltaSiVede() {
        var points = List.of(new Point(at(10), at(20), 1), new Point(at(20), at(30), 2), new Point(at(50), at(60), 3));
        assertEquals(List.of(new Gap(at(0), at(10)), new Gap(at(30), at(50)), new Gap(at(60), at(90))),
                HistoryAnalysis.gaps(points, at(0), at(90)));
        assertEquals(2, HistoryAnalysis.segments(points).size());
    }

    @Test
    void ilCambioDiPianoHaIlSuoMomento() {
        var uses = List.of(new Use(at(0), 1, 10), new Use(at(60), 1, 2), new Use(at(60), 2, 8),
                new Use(at(120), 2, 5), new Use(at(180), 1, 5));
        assertEquals(List.of(new PlanChange(at(60), 1, 2), new PlanChange(at(180), 2, 1)),
                HistoryAnalysis.planChanges(uses));
    }
}
