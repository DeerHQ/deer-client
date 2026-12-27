package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.InstanceComparison;
import deer.client.engine.InstanceComparison.Verdict;
import deer.client.engine.InstanceQuery;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * La stessa query su due connessioni insieme, sul motore vero: i due
 * risultati si confrontano, oltre il limite si sa che ci sono altre righe, e
 * la connessione dell'editor resta com'era.
 */
@Tag(LiveEngine.TAG)
class LiveInstanceQueryTest {
    private static final String TABLE = "istanze_prove";
    private static final String SELECT = "SELECT \"id\", \"testo\" FROM \"" + TABLE + "\"";

    @Test
    void dueConnessioniInsiemeDannoLoStessoRisultato() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession a = engine.open(); DatabaseSession b = engine.open()) {
            LiveEngine.attempt(a, "DROP TABLE \"" + TABLE + "\"");
            a.execute(engine.ddl("CREATE TABLE \"" + TABLE + "\" (\"id\" INTEGER PRIMARY KEY, \"testo\" VARCHAR(50))"),
                    ExecutionOptions.DEFAULT.confirm()).join();
            for (int i = 1; i <= 3; i++) {
                a.execute("INSERT INTO \"" + TABLE + "\" VALUES (" + i + ", 'riga " + i + "')",
                        ExecutionOptions.DEFAULT.confirm()).join();
            }
            if (!a.isAutoCommit()) {
                a.commit().join();
            }
            CompletableFuture<InstanceQuery.Rows> first = new InstanceQuery(SELECT, null, 100).run(a);
            CompletableFuture<InstanceQuery.Rows> second = new InstanceQuery(SELECT, null, 100).run(b);
            InstanceQuery.Rows left = first.get(60, TimeUnit.SECONDS);
            assertEquals(3, left.rows().size());
            assertFalse(left.more());
            assertEquals(Verdict.EQUAL, InstanceComparison.of(left, second.get(60, TimeUnit.SECONDS)).verdict());

            InstanceQuery.Rows part = new InstanceQuery(SELECT, null, 2).run(b).get(60, TimeUnit.SECONDS);
            assertEquals(2, part.rows().size());
            assertTrue(part.more(), "la terza riga c'è");
            assertEquals(Verdict.DIFFERENT, InstanceComparison.of(left, part).verdict());
            // Il limite era di quella lettura: la prossima sulla stessa connessione le legge tutte.
            assertEquals(3, new InstanceQuery(SELECT, null, 100).run(b).get(60, TimeUnit.SECONDS).rows().size());
            assertFalse(a.transactionPending());
            assertFalse(b.transactionPending());
            LiveEngine.attempt(a, "DROP TABLE \"" + TABLE + "\"");
        }
    }

    /** Su PostgreSQL: l'annullamento arriva al server, e una funzione che scrive è rifiutata, anche se muove una sequenza. */
    @Test
    void suPostgresFermarlaLaFermaSulServer() throws Exception {
        LiveEngine engine = LiveEngine.require();
        org.junit.jupiter.api.Assumptions.assumeTrue(engine.id().startsWith("postgresql"), "solo PostgreSQL");
        try (DatabaseSession s = engine.open(); DatabaseSession other = engine.open()) {
            InstanceQuery slow = new InstanceQuery("SELECT pg_sleep(50) AS dormi_istanza", null, 10);
            CompletableFuture<InstanceQuery.Rows> waiting = slow.run(s);
            String active = "SELECT 1 FROM pg_stat_activity WHERE state = 'active' AND query LIKE 'SELECT pg_sleep%'";
            assertTrue(becomes(other, active, 1), "la query lunga non è partita");
            slow.cancel();
            assertTrue(waiting.isCompletedExceptionally(), "chi aspetta lo sa subito");
            assertTrue(becomes(other, active, 0), "sul server la query gira ancora");

            other.execute("CREATE TABLE IF NOT EXISTS istanze_scritte (n int)", ExecutionOptions.DEFAULT.confirm())
                    .join();
            other.execute("CREATE OR REPLACE FUNCTION istanze_scrive() RETURNS int LANGUAGE sql AS "
                    + "'INSERT INTO istanze_scritte VALUES (1) RETURNING n'", ExecutionOptions.DEFAULT.confirm()).join();
            other.execute("CREATE SEQUENCE IF NOT EXISTS istanze_seq", ExecutionOptions.DEFAULT.confirm()).join();
            if (!other.isAutoCommit()) {
                other.commit().join();
            }
            for (String writes : List.of("SELECT istanze_scrive()", "SELECT nextval('istanze_seq')",
                    "SELECT setval('istanze_seq', 40)")) {
                assertTrue(InstanceQuery.accepts(writes), "dal testo è una lettura: " + writes);
                var refused = assertThrows(ExecutionException.class,
                        () -> new InstanceQuery(writes, null, 10).run(s).get(20, TimeUnit.SECONDS));
                assertTrue(refused.getCause().getMessage().contains("read-only"), refused.getCause().getMessage());
            }
            assertEquals(List.of(List.of(false)), new InstanceQuery("SELECT is_called FROM istanze_seq", null, 10)
                    .run(s).get(20, TimeUnit.SECONDS).rows(), "la sequenza non si è mossa");
            assertEquals(0, new InstanceQuery("SELECT * FROM istanze_scritte", null, 10).run(s)
                    .get(20, TimeUnit.SECONDS).rows().size(), "la scrittura nascosta nella funzione non c'è");
            LiveEngine.attempt(other, "DROP SEQUENCE istanze_seq");
            LiveEngine.attempt(other, "DROP FUNCTION istanze_scrive()");
            LiveEngine.attempt(other, "DROP TABLE istanze_scritte");
        }
    }

    private static boolean becomes(DatabaseSession s, String sql, int rows) throws Exception {
        for (int i = 0; i < 100; i++) {
            if (new InstanceQuery(sql, null, 10).run(s).get(20, TimeUnit.SECONDS).rows().size() == rows) {
                return true;
            }
            Thread.sleep(100);
        }
        return false;
    }
}
