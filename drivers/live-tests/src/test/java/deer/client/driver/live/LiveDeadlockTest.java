package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.analysis.deadlock.Deadlocks;
import deer.client.db.deadlock.DeadlockDialect;
import deer.client.db.deadlock.DeadlockReport;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.sql.Connection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Tre deadlock veri: il server li ricorda, con sessione annullata e tabelle, e fanno un gruppo solo. */
@Tag(LiveEngine.TAG)
class LiveDeadlockTest {
    private static final String A = "deadlock_prove_a";
    private static final String B = "deadlock_prove_b";

    private static void run(DatabaseSession s, String sql) throws Exception {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).get(60, TimeUnit.SECONDS);
    }

    private static void provoke(DatabaseSession one, DatabaseSession two) throws Exception {
        run(one, "UPDATE " + A + " SET v = v + 1 WHERE id = 1");
        run(two, "UPDATE " + B + " SET v = v + 1 WHERE id = 1");
        CompletableFuture<?> first = one.execute("UPDATE " + B + " SET v = v + 1 WHERE id = 1",
                ExecutionOptions.DEFAULT.confirm());
        Thread.sleep(1000);
        CompletableFuture<?> second = two.execute("UPDATE " + A + " SET v = v + 1 WHERE id = 1",
                ExecutionOptions.DEFAULT.confirm());
        int failed = 0;
        for (CompletableFuture<?> f : List.of(first, second)) {
            try {
                f.get(60, TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException e) {
                failed++;
            }
        }
        assertEquals(1, failed, "il server annulla una sola delle due");
        for (DatabaseSession s : List.of(one, two)) {
            try {
                s.rollback().get(30, TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException e) {
                // La transazione annullata dal server non c'è già più.
            }
        }
    }

    @Test
    void treDeadlockUgualiSiLeggonoDalServerEFannoUnGruppo() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession admin = engine.open()) {
            assumeTrue(admin.plugin().deadlocks().isPresent(), "il motore non dà rapporti di deadlock");
            DeadlockDialect dialect = admin.plugin().deadlocks().orElseThrow();
            for (String table : List.of(A, B)) {
                LiveEngine.attempt(admin, "DROP TABLE " + table);
            }
            try (DatabaseSession one = engine.open(engine.profile(false));
                    DatabaseSession two = engine.open(engine.profile(false))) {
                for (String table : List.of(A, B)) {
                    run(admin, "CREATE TABLE " + table + " (id INTEGER PRIMARY KEY, v INTEGER)");
                    run(admin, "INSERT INTO " + table + " VALUES (1, 0)");
                }
                for (int i = 0; i < 3; i++) {
                    provoke(one, two);
                }
                List<DeadlockReport> mine = List.of();
                // Il server scrive gli eventi con un ritardo che arriva a 120 secondi.
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
                while (mine.size() < 3 && System.nanoTime() < end) {
                    Thread.sleep(3000);
                    mine = admin.metadata().read((Connection c) -> dialect.read(c).stream()
                            .flatMap(d -> dialect.resolve(c, dialect.parse(d)).stream())
                            .filter(r -> r.document().toLowerCase(Locale.ROOT).contains(A)).toList())
                            .get(30, TimeUnit.SECONDS);
                }
                assertTrue(mine.size() >= 3, "deadlock trovati: " + mine.size());
                var latest = mine.getFirst();
                assertTrue(!latest.time().isEmpty() && latest.victims().size() == 1, latest.document());
                String objects = latest.objects().toString().toLowerCase(Locale.ROOT);
                assertTrue(objects.contains(A) && objects.contains(B), objects);
                assertTrue(latest.processes().stream().allMatch(p -> p.statement().contains("deadlock_prove")),
                        latest.document());
                assertEquals(1, Deadlocks.group(mine.subList(0, 3)).size());
            } finally {
                for (String table : List.of(A, B)) {
                    LiveEngine.attempt(admin, "DROP TABLE " + table);
                }
            }
        }
    }
}
