package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * L'annullamento sul motore vero: una query lunga parte, dopo un
 * secondo e mezzo si chiama {@link DatabaseSession#cancel()} e si misura il
 * tempo fino a quando l'esecuzione restituisce l'errore. Poi la stessa
 * sessione esegue un'altra query. La riga {@code MISURA annullamento} dà il
 * tempo per motore; il limite verificato è largo.
 */
@Tag(LiveEngine.TAG)
class LiveCancelTest {
    /** Quanto aspettare prima di annullare: la query deve essere già sul server. */
    private static final long RUNNING_MS = 1500;

    /** Una query che dura almeno trenta secondi su questo motore, o null se non se ne conosce una. */
    static String longQuery(String engine) {
        return switch (engine) {
            case "postgresql", "cockroachdb" -> "SELECT pg_sleep(30)";
            // SLEEP() interrotto su MySQL restituisce 1 invece di un errore: un calcolo lungo invece.
            case "mysql" -> "SELECT COUNT(*) FROM information_schema.columns a, information_schema.columns b, information_schema.columns c";
            case "mariadb" -> "SELECT SLEEP(30)";
            case "sqlserver" -> "WAITFOR DELAY '00:00:30'";
            // DBMS_SESSION.SLEEP non si interrompe: il break arriva solo alla fine (28,5 s misurati).
            case "oracle" -> "SELECT COUNT(*) FROM all_objects a, all_objects b, all_objects c";
            // sleep() è limitato a 3 secondi per blocco: una somma lunga invece.
            case "clickhouse" -> "SELECT sum(number) FROM numbers(200000000000)";
            case "trino" -> "SELECT count(*) FROM UNNEST(sequence(1, 10000)) a CROSS JOIN UNNEST(sequence(1, 10000)) b"
                    + " CROSS JOIN UNNEST(sequence(1, 1000)) c";
            default -> null;
        };
    }

    private static String quickQuery(String engine) {
        return engine.equals("oracle") ? "SELECT 1 FROM DUAL" : "SELECT 1";
    }

    @Test
    void unaQueryLungaSiAnnullaEntroPochiSecondi() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String sql = longQuery(engine.id());
        assumeTrue(sql != null, "nessuna query lunga nota per " + engine.id());
        try (DatabaseSession s = engine.open()) {
            CompletableFuture<?> running = s.execute(sql, ExecutionOptions.DEFAULT);
            Thread.sleep(RUNNING_MS);
            assertFalse(running.isDone(), "la query è finita prima dell'annullamento: " + running);
            long start = System.nanoTime();
            s.cancel();
            boolean failed = false;
            try {
                running.get(60, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                failed = true;
            }
            double ms = (System.nanoTime() - start) / 1e6;
            System.out.println(String.format(Locale.ROOT, "MISURA annullamento motore=%s ms=%.1f errore=%s",
                    System.getenv().getOrDefault("DEER_CLIENT_TEST_ENGINE_LABEL", engine.id()), ms, failed));
            assertTrue(failed, "la query annullata deve finire con un errore");
            assertTrue(ms < 10_000, "annullamento in " + ms + " ms");

            long after = System.nanoTime();
            var r = (ExecutionResult.Rows) s.execute(quickQuery(engine.id()), ExecutionOptions.DEFAULT)
                    .get(60, TimeUnit.SECONDS);
            System.out.println(String.format(Locale.ROOT, "MISURA dopo-annullamento motore=%s ms=%.1f",
                    System.getenv().getOrDefault("DEER_CLIENT_TEST_ENGINE_LABEL", engine.id()),
                    (System.nanoTime() - after) / 1e6));
            assertTrue(r.rows().size() == 1, "la sessione risponde dopo l'annullamento");
        }
    }

    /**
     * Un'istruzione che su questo motore non ascolta l'annullamento, o null se
     * non se ne conosce una: su Oracle {@code DBMS_SESSION.SLEEP} finisce da
     * sola, il break arriva solo dopo.
     */
    static String deafStatement(String engine) {
        return engine.equals("oracle") ? "BEGIN DBMS_SESSION.SLEEP(60); END;" : null;
    }

    /**
     * La chiusura forzata: dove c'è un'istruzione che non ascolta
     * l'annullamento si annulla, si aspetta e si vede che gira ancora; poi
     * {@link DatabaseSession#forceClose()} la interrompe. Sugli altri motori
     * si chiude la query lunga senza annullarla prima. In tutti i casi
     * l'errore dice che la connessione è stata riaperta e la stessa sessione
     * esegue un'altra query.
     */
    @Test
    void laChiusuraForzataInterrompeELaSessioneSiRiapre() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String label = System.getenv().getOrDefault("DEER_CLIENT_TEST_ENGINE_LABEL", engine.id());
        String deaf = deafStatement(engine.id());
        String sql = deaf != null ? deaf : longQuery(engine.id());
        assumeTrue(sql != null, "nessuna query lunga nota per " + engine.id());
        try (DatabaseSession s = engine.open()) {
            CompletableFuture<?> running = s.execute(sql, ExecutionOptions.DEFAULT);
            Thread.sleep(RUNNING_MS);
            assertFalse(running.isDone(), "l'istruzione è finita prima della chiusura: " + running);
            if (deaf != null) {
                s.cancel();
                Thread.sleep(3000);
                System.out.println(String.format(Locale.ROOT,
                        "MISURA annullamento-ignorato motore=%s dopo-ms=3000 ancora-in-corso=%s", label,
                        !running.isDone()));
                assertFalse(running.isDone(), "l'istruzione doveva ignorare l'annullamento");
            }
            long start = System.nanoTime();
            CompletableFuture<Void> reopened = s.forceClose();
            String error = null;
            try {
                running.get(60, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                error = String.valueOf(e.getCause().getMessage());
            }
            double ms = (System.nanoTime() - start) / 1e6;
            reopened.get(60, TimeUnit.SECONDS);
            System.out.println(String.format(Locale.ROOT,
                    "MISURA chiusura-forzata motore=%s ms=%.1f riaperta-dopo-ms=%.1f errore=%s", label, ms,
                    (System.nanoTime() - start) / 1e6, error != null));
            assertTrue(error != null, "l'istruzione interrotta deve finire con un errore");
            assertTrue(error.contains("chiusa su richiesta ed è stata riaperta"), error);
            assertTrue(ms < 10_000, "chiusura forzata in " + ms + " ms");

            long after = System.nanoTime();
            var r = (ExecutionResult.Rows) s.execute(quickQuery(engine.id()), ExecutionOptions.DEFAULT)
                    .get(60, TimeUnit.SECONDS);
            System.out.println(String.format(Locale.ROOT, "MISURA dopo-chiusura-forzata motore=%s ms=%.1f", label,
                    (System.nanoTime() - after) / 1e6));
            assertTrue(r.rows().size() == 1, "la sessione risponde dopo la chiusura forzata");
        }
    }
}
