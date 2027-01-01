package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ServerActivity;
import deer.client.engine.DatabaseSession;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Le query su consumi, blocchi e query costose girano sul motore vero, con le colonne dichiarate. */
@Tag(LiveEngine.TAG)
class LiveActivityTest {
    @Test
    void leLettureDelServerSiEseguono() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            var activity = s.plugin().serverActivity();
            assumeTrue(activity.isPresent(), engine.id() + ": nessuna lettura dei consumi");
            ServerActivity a = activity.get();
            var sessions = s.metadata().query(a.sessionsSql(), 100).join();
            assertEquals(7 + a.sessionColumns().size(), sessions.columns().size());
            s.metadata().query(a.sessionPlanSql(sessions.rows().getFirst().getFirst()), 100).join();
            assertEquals(5, s.metadata().query(a.blockingSql(), 100).join().columns().size());
            var costly = s.metadata().query(a.costlySql(), 10).join();
            if (!costly.rows().isEmpty()) {
                s.metadata().query(a.statementPlanSql(costly.rows().getFirst().getFirst()), 100).join();
            }
            if (a.longOperationsSql().isPresent()) {
                s.metadata().query(a.longOperationsSql().get(), 100).join();
            }
            s.metadata().query(s.plugin().locksQuery().orElseThrow(), 100).join();
        }
    }
}
