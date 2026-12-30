package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.QueryTrial.Measure;
import deer.client.engine.QueryTrial.Result;
import deer.client.engine.QueryTrial.State;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class QueryTrialTest {
    private static final String ENDLESS = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n) "
            + "SELECT count(*) AS id FROM n";
    private static final Duration LONG = Duration.ofSeconds(20);

    private static DatabaseSession sqlite(Path dir) throws Exception {
        DatabaseSession s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(TransazioniSmartTest.sqlite(dir.resolve("a.db"), true, ConnectionOptions.DEFAULTS), null);
        s.execute("CREATE TABLE t (id INTEGER, nome TEXT)", ExecutionOptions.DEFAULT).join();
        s.execute("INSERT INTO t VALUES (1, 'a'), (2, 'b'), (3, 'b')", ExecutionOptions.DEFAULT).join();
        return s;
    }

    private static List<Measure> run(DatabaseSession s, int rounds, Duration limit, String... queries)
            throws Exception {
        return new QueryTrial(List.of(queries), null, rounds, limit, m -> {}).run(s).get(60, TimeUnit.SECONDS);
    }

    private static List<Result> results(List<Measure> all) {
        return all.stream().skip(1).map(Measure::result).toList();
    }

    @Test
    void ogniVersioneHaTuttiIGiriEIlConfrontoConLaPrima(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = sqlite(dir)) {
            List<Measure> all = run(s, 3, LONG, "SELECT id, nome FROM t", "SELECT id, nome FROM t ORDER BY id DESC",
                    "SELECT id, nome FROM t WHERE id < 3", "SELECT id, upper(nome) AS nome FROM t",
                    "SELECT id FROM t");
            all.forEach(m -> assertEquals(3, m.times().size()));
            assertEquals(3, all.getFirst().rows());
            // Senza ORDER BY nella prima, un altro ordine è lo stesso risultato.
            assertEquals(List.of(Result.EQUAL, Result.DIFFERENT, Result.DIFFERENT, Result.DIFFERENT), results(all));
        }
    }

    @Test
    void lOrdineContaSoloSeLaPrimaLoChiede(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = sqlite(dir)) {
            assertEquals(List.of(Result.OTHER_ORDER, Result.EQUAL), results(run(s, 2, LONG,
                    "SELECT id FROM t ORDER BY id", "SELECT id FROM t ORDER BY id DESC", "SELECT id FROM t ORDER BY 1")));
        }
        assertTrue(QueryTrial.ordered("SELECT 1 order by 1", SqlFlavor.SQLITE));
        assertFalse(QueryTrial.ordered("SELECT * FROM (SELECT 1 ORDER BY 1) x -- order by", SqlFlavor.SQLITE));
    }

    @Test
    void seLaPrimaCambiaDaSolaNonSiDiceCheLAltraEDiversa(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = sqlite(dir)) {
            assertEquals(List.of(Result.UNDECIDED), results(run(s, 2, LONG, "SELECT random() AS n FROM t",
                    "SELECT random() AS n FROM t WHERE 1 = 1")));
        }
    }

    @Test
    void chiSuperaIlTempoMassimoSiFermaELeAltreVannoAvanti(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = sqlite(dir)) {
            List<Measure> all = run(s, 2, Duration.ofSeconds(1), "SELECT id FROM t", ENDLESS, "SELECT manca FROM t",
                    "SELECT t.id FROM t");
            assertEquals(List.of(State.MEASURED, State.TIMED_OUT, State.FAILED, State.MEASURED),
                    all.stream().map(Measure::state).toList());
            assertTrue(all.get(2).error().getMessage().contains("manca"), String.valueOf(all.get(2).error()));
            assertEquals(2, all.get(3).times().size());
            assertEquals(Result.EQUAL, all.get(3).result());
        }
    }

    @Test
    void annullareTieneLeMisureGiaPrese(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = sqlite(dir)) {
            AtomicReference<QueryTrial> trial = new AtomicReference<>();
            trial.set(new QueryTrial(List.of("SELECT id FROM t", ENDLESS, "SELECT t.id FROM t"), null, 3, LONG,
                    m -> Thread.ofVirtual().start(() -> {
                        try {
                            Thread.sleep(200);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        trial.get().cancel();
                    })));
            List<Measure> all = trial.get().run(s).get(15, TimeUnit.SECONDS);
            assertTrue(trial.get().isCancelled());
            assertEquals(1, all.getFirst().times().size());
            assertEquals(List.of(State.WAITING, State.WAITING), all.stream().skip(1).map(Measure::state).toList());
        }
    }

    @Test
    void cioCheScriveOBloccaNonParte(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = sqlite(dir)) {
            List<Measure> all = run(s, 1, LONG, "SELECT id FROM t", "DELETE FROM t", "SELECT 1; DELETE FROM t",
                    "SELECT 1 AS begin, 2; DROP TABLE t", "INSERT INTO t VALUES (9, 'x') RETURNING id");
            assertEquals(1, all.getFirst().times().size());
            all.stream().skip(1).forEach(m -> assertEquals(State.FAILED, m.state()));
            assertEquals(3, run(s, 1, LONG, "SELECT id FROM t").getFirst().rows());
        }
        for (String sql : List.of("SELECT * FROM t FOR UPDATE", "SELECT * FROM t FOR NO KEY UPDATE",
                "SELECT * FROM (SELECT * FROM t FOR SHARE) x", "SELECT * FROM t LOCK IN SHARE MODE",
                "SELECT * FROM t WITH (UPDLOCK)", "SELECT s.NEXTVAL FROM dual", "SELECT nextval('s')",
                "SELECT \"nextval\"('s')", "SELECT NEXT VALUE FOR dbo.s", "SELECT pg_advisory_lock(1)",
                "SELECT pg_try_advisory_lock(1)", "SELECT get_lock('a', 1)")) {
            assertFalse(QueryTrial.accepts(sql, SqlFlavor.POSTGRESQL), sql);
        }
        assertTrue(QueryTrial.accepts("SELECT 'for update', substring(a for 3) FROM t",
                SqlFlavor.POSTGRESQL));
        assertTrue(QueryTrial.accepts("SELECT substring(a for 3) FROM t -- righe", SqlFlavor.POSTGRESQL));
        // Una parola che scrive dentro un commento si rifiuta: non tutti i dialetti lo leggono come commento.
        assertFalse(QueryTrial.accepts("SELECT a FROM t -- for update", SqlFlavor.POSTGRESQL));
    }

    @Test
    void ogniGiroSiConfrontaEVinceLEsitoPeggiore(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = sqlite(dir)) {
            // Uguale solo quando random() è pari: in venti giri capita quasi certamente anche il contrario.
            assertEquals(List.of(Result.DIFFERENT), results(run(s, 20, LONG, "SELECT 0 AS n",
                    "SELECT abs(random() % 2) AS n")));
        }
    }

    @Test
    void seLOrdineDellaPrimaNonEStabileUnAltroOrdineNonSiDiceUguale() {
        assertEquals(Result.UNDECIDED, QueryTrial.judged(Result.OTHER_ORDER, Result.OTHER_ORDER));
        assertEquals(Result.DIFFERENT, QueryTrial.judged(Result.DIFFERENT, Result.OTHER_ORDER));
        assertEquals(Result.OTHER_ORDER, QueryTrial.judged(Result.OTHER_ORDER, Result.EQUAL));
        assertEquals(Result.EQUAL, QueryTrial.judged(Result.EQUAL, Result.DIFFERENT));
    }

    @Test
    void laMedianaNonSiSpostaPerUnGiroLento() {
        Measure m = new Measure(State.MEASURED, List.of(Duration.ofMillis(900), Duration.ofMillis(10),
                Duration.ofMillis(12)), 0, false, Optional.empty(), Result.UNKNOWN, null);
        assertEquals(Duration.ofMillis(12), m.median().orElseThrow());
        assertEquals(Optional.empty(), Measure.NONE.median());
    }
}
