package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Un'istruzione oltre la durata massima si ferma sul motore vero, e la sessione si usa ancora. */
@Tag(LiveEngine.TAG)
class LiveDurataMassimaTest {
    private static final Map<String, String> DORME = Map.of(
            "postgresql", "SELECT pg_sleep(40)",
            "mysql", "SELECT BENCHMARK(100000000000, MD5('a'))",
            "mariadb", "SELECT BENCHMARK(100000000000, MD5('a'))",
            "sqlserver", "WAITFOR DELAY '00:00:40'",
            "oracle", "BEGIN DBMS_SESSION.SLEEP(40); END;");

    @Test
    void siFermaEntroSetteSecondi() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String sql = DORME.get(engine.id());
        assumeTrue(sql != null, engine.id() + ": nessuna istruzione lunga per la prova");
        ConnectionProfile p = engine.profile();
        try (DatabaseSession s = engine.open(p.withOptions(p.options().withStatementTimeout(5)))) {
            long start = System.nanoTime();
            Throwable error = assertThrows(CompletionException.class,
                    () -> s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join()).getCause();
            Duration took = Duration.ofNanos(System.nanoTime() - start);
            assertTrue(DatabaseSession.isTimeLimit(error), error.toString());
            assertTrue(took.compareTo(Duration.ofSeconds(7)) < 0, took.toString());
            s.execute(engine.id().equals("oracle") ? "SELECT 1 FROM dual" : "SELECT 1", ExecutionOptions.DEFAULT)
                    .join();
        }
    }
}
