package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.Explained;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La durata massima delle istruzioni, su SQLite. */
class DurataMassimaTest {
    private static final String LUNGA = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n "
            + "WHERE i < %d) SELECT COUNT(*) FROM n";

    private static DatabaseSession open(Path dir, int seconds) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers"))).open(
                TransazioniSmartTest.sqlite(dir.resolve("s.db"), true,
                        ConnectionOptions.DEFAULTS.withStatementTimeout(seconds)), null);
    }

    private static Object code(Supplier<?> work) {
        Throwable cause = assertThrows(CompletionException.class, work::get).getCause();
        assertTrue(DatabaseSession.isTimeLimit(cause), cause.toString());
        while (!(cause instanceof Explained)) {
            cause = cause.getCause();
        }
        return ((Explained) cause).explanation().code();
    }

    @Test
    void unaQueryLungaSiFermaELaSessioneRestaUsabile(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir, 1)) {
            String senzaFine = LUNGA.formatted(Long.MAX_VALUE);
            long start = System.nanoTime();
            assertEquals(EngineProblem.TIME_LIMIT,
                    code(() -> s.execute(senzaFine, ExecutionOptions.DEFAULT).join()));
            assertTrue(System.nanoTime() - start < 10_000_000_000L, "si è fermata troppo tardi");
            s.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT).join();
            s.execute("BEGIN", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).join();
            assertEquals(EngineProblem.TIME_LIMIT_OPEN,
                    code(() -> s.execute(senzaFine, ExecutionOptions.DEFAULT).join()));
            s.execute("COMMIT", ExecutionOptions.DEFAULT).join();
            var rows = (ExecutionResult.Rows) s.execute("SELECT COUNT(*) FROM t", ExecutionOptions.DEFAULT).join();
            assertEquals(1, ((Number) rows.rows().getFirst().getFirst()).intValue());
        }
    }

    @Test
    void unAnnullamentoDellUtenteNonSembraLaDurataMassima(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir, 60)) {
            var running = s.execute(LUNGA.formatted(Long.MAX_VALUE), ExecutionOptions.DEFAULT);
            while (!running.isDone()) {
                s.cancel();
                Thread.sleep(50);
            }
            Throwable error = assertThrows(CompletionException.class, running::join).getCause();
            assertFalse(DatabaseSession.isTimeLimit(error), error.toString());
        }
    }

    @Test
    void leOpzioniDiUnaSolaEsecuzioneTolgonoIlLimite() {
        assertEquals(ExecutionOptions.CONNECTION_LIMIT, ExecutionOptions.DEFAULT.timeLimitSeconds());
        assertEquals(0, ExecutionOptions.DEFAULT.withoutTimeLimit().confirm().timeLimitSeconds());
    }
}
