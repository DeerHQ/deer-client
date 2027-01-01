package deer.client.driver.live;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.history.PerformanceHistory;
import deer.client.db.history.PerformanceHistory.Source;
import deer.client.engine.DatabaseSession;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Le query della storia delle prestazioni sul motore vero: la fonte che non si legge (permessi, Statspack
 * non installato) si salta, e la prova lo dice. Solo letture.
 */
@Tag(LiveEngine.TAG)
class LiveHistoryTest {

    @Test
    void leFotografieDellaFonteConLicenzaSiLeggono() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            Optional<PerformanceHistory> history = s.plugin().admin().performanceHistory();
            assumeTrue(history.isPresent(), "il motore non ha una storia delle prestazioni");
            LiveEngine.rows(s, history.get().snapshotsSql(Source.LICENSED));
        }
    }
}
