package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Il piano misurato raccolto insieme all'esecuzione. */
@Tag(LiveEngine.TAG)
class LiveSqlServerMeasuredPlanTest {
    @Test
    void unPianoPerIstruzioneDelLotto() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), engine.id() + ": la prova è per SQL Server");
        try (DatabaseSession session = engine.open()) {
            var result = session.execute("SELECT 1; SELECT 2", ExecutionOptions.DEFAULT.withMeasuredPlan(true)).join();
            assertEquals(3, result.following().size(), "due risultati e due piani");
        }
    }
}
