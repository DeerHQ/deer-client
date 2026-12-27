package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Connessioni e annullamento con la latenza simulata: apertura
 * di una connessione, venti aperte insieme, prima query dopo una pausa con e
 * senza keep-alive, annullamento di una query lunga. Il motore sta dietro
 * {@code scripts/latency-proxy.py}; lo avvia {@code scripts/live-latency.sh}:
 *
 * <pre>scripts/live-engine.sh postgresql-17 -- scripts/live-latency.sh 20</pre>
 *
 * Senza {@code DEER_CLIENT_TEST_LATENCY_RTT} la prova si salta. Con {@code 0}
 * va dritta al motore, senza proxy: è la misura «locale» del criterio della
 * issue, annullamento su PostgreSQL sotto 200 ms al 95° percentile, l'unico
 * limite stretto verificato qui. Le righe {@code MISURA} danno i tempi.
 */
@Tag(LiveEngine.TAG)
class LiveLatencyTest {
    /** Oltre la soglia di inattività (15 s) dopo cui la sessione prova la connessione prima di usarla. */
    private static final long PAUSE_MS = 16_000;
    private static final int CANCEL_RUNS = Integer.getInteger("latenza.annullamenti", 25);
    private static final int OPEN_RUNS = Integer.getInteger("latenza.aperture", 15);
    private static final int PAUSE_RUNS = Integer.getInteger("latenza.pause", 4);

    private static LiveEngine engine;
    private static int rtt;
    private static String label;

    @BeforeAll
    static void configura() throws Exception {
        String configured = System.getenv("DEER_CLIENT_TEST_LATENCY_RTT");
        assumeTrue(configured != null && !configured.isBlank(), "DEER_CLIENT_TEST_LATENCY_RTT non impostato");
        engine = LiveEngine.require();
        rtt = Integer.parseInt(configured.strip());
        label = String.format(Locale.ROOT, "motore=%s rtt=%d",
                System.getenv().getOrDefault("DEER_CLIENT_TEST_ENGINE_LABEL", engine.id()), rtt);
        // Il driver si scarica e le classi si caricano fuori dalle misure.
        try (DatabaseSession s = open(0, false)) {
            assertEquals(1, quick(s));
        }
    }

    /** Il profilo del motore, sulla porta del proxy se c'è. */
    private static ConnectionProfile profile(int keepAliveSeconds, boolean autoReconnect) {
        ConnectionProfile p = engine.profile();
        String port = System.getenv("DEER_CLIENT_TEST_LATENCY_PORT");
        if (rtt > 0) {
            assertTrue(port != null && !port.isBlank(), "con la latenza serve DEER_CLIENT_TEST_LATENCY_PORT");
            p = p.withEndpoint("127.0.0.1", Integer.parseInt(port.strip()));
        }
        return p.withOptions(ConnectionOptions.DEFAULTS.withKeepAlive(keepAliveSeconds, autoReconnect));
    }

    private static DatabaseSession open(int keepAliveSeconds, boolean autoReconnect) throws Exception {
        return engine.open(profile(keepAliveSeconds, autoReconnect));
    }

    private static int quick(DatabaseSession s) throws Exception {
        String sql = engine.id().equals("oracle") ? "SELECT 1 FROM DUAL" : "SELECT 1";
        var r = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).get(60, TimeUnit.SECONDS);
        return r.rows().size();
    }

    private static double timedQuick(DatabaseSession s) throws Exception {
        long start = System.nanoTime();
        assertEquals(1, quick(s));
        return (System.nanoTime() - start) / 1e6;
    }

    /** Il percentile con il rango più vicino: su 25 valori il 95° è il 24° in ordine. */
    private static double percentile(List<Double> values, int percent) {
        double[] sorted = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        int rank = (int) Math.ceil(percent / 100.0 * sorted.length);
        return sorted[Math.max(0, rank - 1)];
    }

    private static void report(String what, List<Double> ms) {
        double[] sorted = ms.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        System.out.println(String.format(Locale.ROOT, "MISURA %s %s n=%d min=%.1f p50=%.1f p95=%.1f max=%.1f ms", what,
                label, sorted.length, sorted[0], percentile(ms, 50), percentile(ms, 95), sorted[sorted.length - 1]));
        System.out.println("MISURA " + what + " " + label + " valori=" + Arrays.toString(Arrays.stream(sorted)
                .mapToObj(v -> String.format(Locale.ROOT, "%.1f", v)).toArray()));
    }

    @Test
    void aperturaDiUnaConnessione() throws Exception {
        List<Double> ms = new ArrayList<>();
        for (int i = 0; i < OPEN_RUNS; i++) {
            long start = System.nanoTime();
            DatabaseSession s = open(0, false);
            ms.add((System.nanoTime() - start) / 1e6);
            s.close();
        }
        report("apertura-connessione", ms);
    }

    @Test
    void ventiConnessioniAperteInsieme() throws Exception {
        int count = 20;
        try (var pool = Executors.newFixedThreadPool(count)) {
            for (int round = 0; round < 3; round++) {
                CountDownLatch go = new CountDownLatch(1);
                List<Future<Double>> opening = new ArrayList<>();
                List<DatabaseSession> sessions = java.util.Collections.synchronizedList(new ArrayList<>());
                for (int i = 0; i < count; i++) {
                    opening.add(pool.submit(() -> {
                        go.await();
                        long start = System.nanoTime();
                        sessions.add(open(0, false));
                        return (System.nanoTime() - start) / 1e6;
                    }));
                }
                long start = System.nanoTime();
                go.countDown();
                List<Double> each = new ArrayList<>();
                for (Future<Double> f : opening) {
                    each.add(f.get(120, TimeUnit.SECONDS));
                }
                double total = (System.nanoTime() - start) / 1e6;
                System.out.println(String.format(Locale.ROOT,
                        "MISURA venti-connessioni-insieme %s giro=%d totale=%.1f ms", label, round, total));
                report("venti-connessioni-insieme-ognuna-giro-" + round, each);
                assertEquals(count, sessions.size());
                for (DatabaseSession s : sessions) {
                    assertEquals(1, quick(s));
                }
                sessions.forEach(DatabaseSession::close);
            }
        }
    }

    /**
     * Tre casi sulla stessa pausa, con la riconnessione automatica accesa: una
     * query subito dopo un'altra (il riferimento), la prima dopo la pausa
     * senza keep-alive (paga la prova della connessione), la prima dopo la
     * pausa con il keep-alive ogni cinque secondi (non la paga).
     */
    @Test
    void primaQueryDopoUnaPausaConESenzaKeepAlive() throws Exception {
        List<Double> next = new ArrayList<>();
        List<Double> without = new ArrayList<>();
        List<Double> with = new ArrayList<>();
        try (DatabaseSession plain = open(0, true); DatabaseSession kept = open(5, true)) {
            quick(plain);
            quick(kept);
            for (int i = 0; i < PAUSE_RUNS; i++) {
                Thread.sleep(PAUSE_MS);
                without.add(timedQuick(plain));
                with.add(timedQuick(kept));
                next.add(timedQuick(plain));
                next.add(timedQuick(kept));
            }
        }
        report("query-subito-dopo-un-altra", next);
        report("prima-query-dopo-pausa-senza-keepalive", without);
        report("prima-query-dopo-pausa-con-keepalive", with);
    }

    @Test
    void annullamentoDiUnaQueryLunga() throws Exception {
        String sql = LiveCancelTest.longQuery(engine.id());
        assumeTrue(sql != null, "nessuna query lunga nota per " + engine.id());
        List<Double> ms = new ArrayList<>();
        List<Double> after = new ArrayList<>();
        try (DatabaseSession s = open(0, false)) {
            // Una corsa in più all'inizio, fuori dalla misura: carica le classi dell'annullamento.
            for (int i = 0; i <= CANCEL_RUNS; i++) {
                CompletableFuture<?> running = s.execute(sql, ExecutionOptions.DEFAULT);
                Thread.sleep(400 + 2L * rtt);
                assertFalse(running.isDone(), "la query è finita prima dell'annullamento: " + running);
                long start = System.nanoTime();
                s.cancel();
                boolean failed = false;
                try {
                    running.get(60, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    failed = true;
                }
                double took = (System.nanoTime() - start) / 1e6;
                assertTrue(failed, "la query annullata deve finire con un errore");
                double quick = timedQuick(s);
                if (i > 0) {
                    ms.add(took);
                    after.add(quick);
                }
            }
        }
        report("annullamento", ms);
        report("query-dopo-annullamento", after);
        double p95 = percentile(ms, 95);
        if (rtt == 0 && engine.id().equals("postgresql")) {
            assertTrue(p95 < 200, "annullamento su PostgreSQL locale: p95 " + p95 + " ms, il criterio è < 200");
        } else {
            assertTrue(p95 < 10_000, "annullamento: p95 " + p95 + " ms");
        }
    }
}
