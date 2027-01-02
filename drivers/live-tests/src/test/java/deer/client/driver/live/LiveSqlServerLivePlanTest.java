package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.LivePlanSource;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Il piano dal vivo di una query lenta avviata da un'altra sessione. */
@Tag(LiveEngine.TAG)
class LiveSqlServerLivePlanTest {
    @Test
    void leRigheCresconoELaQueryNonSiInterrompe() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), engine.id() + ": la prova è per le DMV di SQL Server");
        try (DatabaseSession watcher = engine.open(); DatabaseSession worker = engine.open()) {
            String session = String.valueOf(LiveEngine.rows(worker, "SELECT @@SPID").getFirst().getFirst());
            var running = worker.execute("SELECT COUNT_BIG(*) FROM sys.all_columns a CROSS JOIN sys.all_columns b "
                    + "CROSS JOIN sys.all_columns c OPTION (MAXDOP 1)", ExecutionOptions.DEFAULT);
            try {
                List<LivePlanSource.Step> first = List.of();
                for (int i = 0; i < 50 && first.isEmpty(); i++) {
                    Thread.sleep(200);
                    first = watcher.liveSteps(session).join();
                }
                assertFalse(first.isEmpty(), "nessuna operazione misurata");
                List<LivePlanSource.Step> second = first;
                // Su un server carico le prime righe possono tardare: si aspetta che crescano, non un tempo fisso.
                for (int i = 0; i < 60 && total(second) <= total(first); i++) {
                    Thread.sleep(500);
                    second = watcher.liveSteps(session).join();
                }
                assertTrue(total(second) > total(first), first + " poi " + second);
                assertFalse(running.isDone(), "la lettura non deve fermare la query");
            } finally {
                worker.cancel();
                running.handle((r, e) -> null).join();
            }
        }
    }

    private static long total(List<LivePlanSource.Step> steps) {
        return steps.stream().mapToLong(LivePlanSource.Step::rows).sum();
    }
}
