package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.engine.BlockingSnapshot;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Due sessioni in conflitto sul motore vero: chi aspetta vede chi lo blocca, e viceversa. */
@Tag(LiveEngine.TAG)
class LiveBlockingTest {
    private static final String TABLE = "deer_attese";

    private static void run(DatabaseSession s, String sql) throws Exception {
        s.execute(sql, ExecutionOptions.DEFAULT).get(60, TimeUnit.SECONDS);
    }

    @Test
    void chiAspettaVedeLaSessioneCheBlocca() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession holder = engine.open(); DatabaseSession waiter = engine.open()) {
            assumeTrue(holder.reportsWaits(), engine.id() + " non dice le attese");
            run(holder, "CREATE TABLE " + TABLE + " (id integer PRIMARY KEY, n integer)");
            try {
                run(holder, "INSERT INTO " + TABLE + " VALUES (1, 0)");
                holder.setAutoCommit(false).get(20, TimeUnit.SECONDS);
                run(holder, "UPDATE " + TABLE + " SET n = 1 WHERE id = 1");
                CompletableFuture<?> blocked = waiter.execute("UPDATE " + TABLE + " SET n = 2 WHERE id = 1",
                        ExecutionOptions.DEFAULT);
                Thread.sleep(1000);
                BlockingSnapshot seen = waiter.blocking(true).get(3, TimeUnit.SECONDS);
                assertEquals("", seen.denied());
                BlockingSnapshot held = holder.blocking(false).get(3, TimeUnit.SECONDS);
                assertTrue(seen.graph().waitOf(seen.self()).map(w -> w.blocker().equals(held.self())).orElse(false),
                        "attese: " + seen.graph().waits());
                assertTrue(held.graph().blockedBy(held.self()).contains(seen.self()));
                holder.rollback().get(20, TimeUnit.SECONDS);
                blocked.get(60, TimeUnit.SECONDS);
            } finally {
                holder.rollback().get(20, TimeUnit.SECONDS);
                holder.setAutoCommit(true).get(20, TimeUnit.SECONDS);
                // Il DROP chiede conferma: senza, la tabella resta nel database di prova.
                holder.execute("DROP TABLE " + TABLE, ExecutionOptions.DEFAULT.confirm()).get(60, TimeUnit.SECONDS);
            }
        }
    }
}
