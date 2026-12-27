package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * La transazione di lettura della sessione su PostgreSQL vero, guardata da
 * una seconda connessione: che cosa vede il server mentre il risultato è
 * aperto e dopo, e che le istruzioni che scrivono non cambiano significato.
 */
@Tag(LiveEngine.TAG)
class LiveReadTransactionTest {
    private static final int ROWS = 20_000;
    private static final ExecutionOptions EDITOR = ExecutionOptions.DEFAULT.withDeferredOrigin(true);

    private static LiveEngine engine;

    @BeforeAll
    static void prepara() throws Exception {
        engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "solo PostgreSQL legge così");
        try (DatabaseSession s = engine.open()) {
            drop(s);
            run(s, "CREATE TABLE lettura_tx (id integer PRIMARY KEY, testo text)");
            // Righe larghe: sotto i 32 MiB stimati la sessione non apre la transazione. PLAIN perché
            // compresse le righe risulterebbero strette anche nella stima.
            run(s, "ALTER TABLE lettura_tx ALTER COLUMN testo SET STORAGE PLAIN");
            run(s, "INSERT INTO lettura_tx SELECT g, 'riga ' || g || repeat(' ', 2000) FROM generate_series(1, "
                    + ROWS + ") g");
            run(s, "ANALYZE lettura_tx");
            assertAboveThreshold(s, "SELECT * FROM lettura_tx ORDER BY id");
            run(s, "CREATE TABLE lettura_tx_log (id integer)");
            // Statistiche ferme a prima della cancellazione: il piano stima più righe di una pagina, ne
            // tornano meno, e la lettura apre la transazione e la conferma subito dopo la prima pagina.
            run(s, "CREATE TABLE lettura_tx_stima (id integer PRIMARY KEY, testo text) WITH (autovacuum_enabled = false)");
            run(s, "ALTER TABLE lettura_tx_stima ALTER COLUMN testo SET STORAGE PLAIN");
            run(s, "INSERT INTO lettura_tx_stima SELECT g, repeat('x', 7000) FROM generate_series(1, 5000) g");
            run(s, "ANALYZE lettura_tx_stima");
            run(s, "DELETE FROM lettura_tx_stima WHERE id > 500");
            assertAboveThreshold(s, "SELECT * FROM lettura_tx_stima ORDER BY id");
            run(s, "CREATE FUNCTION lettura_tx_scrive(n integer) RETURNS integer LANGUAGE sql AS "
                    + "'INSERT INTO lettura_tx_log VALUES (n) RETURNING id'");
            run(s, "CREATE VIEW lettura_tx_vista AS SELECT lettura_tx_scrive(id) AS id FROM lettura_tx "
                    + "WHERE id <= 500");
            run(s, "CREATE FUNCTION lettura_tx_registra(n integer) RETURNS integer LANGUAGE plpgsql AS $$ "
                    + "BEGIN IF n > 500 OR n < 0 THEN BEGIN INSERT INTO lettura_tx_log VALUES (abs(n)); "
                    + "EXCEPTION WHEN OTHERS THEN NULL; END; END IF; RETURN n; END $$");
            // La prima vista ingoia l'errore della sola lettura, la seconda scrive solo da una certa riga.
            run(s, "CREATE VIEW lettura_tx_zitta AS SELECT lettura_tx_registra(-id) AS id FROM lettura_tx "
                    + "WHERE id <= 1000");
            run(s, "CREATE VIEW lettura_tx_tardi AS SELECT lettura_tx_registra(id) AS id FROM lettura_tx "
                    + "WHERE id <= 1000");
            run(s, "CREATE FUNCTION h(lettura_tx) RETURNS integer LANGUAGE sql AS "
                    + "'INSERT INTO lettura_tx_log VALUES ($1.id) RETURNING id'");
        }
    }

    /**
     * Senza questo una prova su ciò che non si legge a blocchi passerebbe per
     * la sola soglia: il piano stima almeno 32 MiB e non è parallelo.
     */
    private static void assertAboveThreshold(DatabaseSession s, String sql) throws Exception {
        String plan = LiveEngine.rows(s, "EXPLAIN " + sql).toString();
        var top = java.util.regex.Pattern.compile("rows=(\\d+) width=(\\d+)").matcher(plan);
        assertTrue(top.find() && !plan.contains("Gather"), plan);
        assertTrue(Long.parseLong(top.group(1)) * Long.parseLong(top.group(2)) >= 32L * 1024 * 1024, plan);
    }

    @AfterAll
    static void togli() throws Exception {
        if (engine == null || !engine.id().equals("postgresql")) {
            return;
        }
        try (DatabaseSession s = engine.open()) {
            drop(s);
        }
    }

    private static void drop(DatabaseSession s) {
        LiveEngine.attempt(s, "DROP VIEW lettura_tx_vista");
        LiveEngine.attempt(s, "DROP VIEW lettura_tx_zitta");
        LiveEngine.attempt(s, "DROP VIEW lettura_tx_tardi");
        LiveEngine.attempt(s, "DROP FUNCTION lettura_tx_registra(integer)");
        LiveEngine.attempt(s, "DROP FUNCTION h(lettura_tx)");
        LiveEngine.attempt(s, "DROP TABLE lettura_tx_grande");
        LiveEngine.attempt(s, "DROP TABLE lettura_tx_stima");
        LiveEngine.attempt(s, "DROP FUNCTION lettura_tx_scrive(integer)");
        LiveEngine.attempt(s, "DROP TABLE lettura_tx_log");
        LiveEngine.attempt(s, "DROP TABLE lettura_tx");
    }

    private static void run(DatabaseSession s, String sql) throws Exception {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).get(120, TimeUnit.SECONDS);
    }

    private static ExecutionResult.Rows read(DatabaseSession s, String sql) throws Exception {
        return (ExecutionResult.Rows) s.execute(sql, EDITOR).get(120, TimeUnit.SECONDS);
    }

    private static long number(DatabaseSession s, String sql) throws Exception {
        return ((Number) LiveEngine.rows(s, sql).getFirst().getFirst()).longValue();
    }

    private static String state(DatabaseSession observer, long pid) throws Exception {
        return String.valueOf(LiveEngine.rows(observer, "SELECT state FROM pg_stat_activity WHERE pid = " + pid)
                .getFirst().getFirst());
    }

    private static void readRest(DatabaseSession s, ExecutionResult.Rows first) throws Exception {
        long next = 1;
        ExecutionResult.Rows page = first;
        while (true) {
            for (List<Object> row : page.rows()) {
                assertEquals(next++, ((Number) row.getFirst()).longValue(), "nessuna riga persa o ripetuta");
            }
            if (!page.hasMore()) {
                break;
            }
            page = s.fetchMore(first.cursor(), 200, 0).get(120, TimeUnit.SECONDS);
        }
        assertEquals(ROWS + 1, next);
    }

    @Test
    void unRisultatoFermoNonLasciaIlServerInTransazione() throws Exception {
        try (DatabaseSession s = engine.open(); DatabaseSession observer = engine.open()) {
            long pid = number(s, "SELECT pg_backend_pid()");
            ExecutionResult.Rows first = read(s, "SELECT * FROM lettura_tx ORDER BY id");
            assertTrue(s.isAutoCommit());
            assertFalse(s.transactionPending());
            assertFalse(s.driverHoldsWholeResult(first.cursor()), "il driver legge a blocchi");
            // La lettura dei metadati delle colonne gira subito dopo la prima pagina.
            first.fullColumns().get(30, TimeUnit.SECONDS);
            assertEquals("idle in transaction", state(observer, pid), "il portale è aperto");
            s.wholeResultLoaded(first.cursor()).get(30, TimeUnit.SECONDS);
            assertEquals("idle", state(observer, pid));
            assertTrue(s.driverHoldsWholeResult(first.cursor()));
            // Il portale non c'è più: tutte le righe che seguono vengono dal client.
            readRest(s, first);
        }
    }

    @Test
    void dopoUnaLetturaLeModificheSiConfermanoELaSolaLetturaNonResta() throws Exception {
        try (DatabaseSession s = engine.open(); DatabaseSession observer = engine.open()) {
            long pid = number(s, "SELECT pg_backend_pid()");
            read(s, "SELECT * FROM lettura_tx ORDER BY id");
            run(s, "UPDATE lettura_tx SET testo = testo WHERE id = 1");
            assertEquals("idle", state(observer, pid));
            run(s, "INSERT INTO lettura_tx_log VALUES (-1)");
            assertEquals(1, number(observer, "SELECT COUNT(*) FROM lettura_tx_log WHERE id = -1"));
            run(s, "DELETE FROM lettura_tx_log WHERE id = -1");
        }
    }

    @Test
    void unaVistaCheScriveSiEsegueComeSempre() throws Exception {
        try (DatabaseSession s = engine.open(); DatabaseSession observer = engine.open()) {
            run(s, "DELETE FROM lettura_tx_log");
            ExecutionResult.Rows first = read(s, "SELECT * FROM lettura_tx_vista");
            assertEquals(200, first.rows().size());
            assertTrue(s.driverHoldsWholeResult(first.cursor()), "una vista si legge come sempre");
            assertEquals(500, number(observer, "SELECT COUNT(*) FROM lettura_tx_log"),
                    "la vista ha scritto una volta per riga, come in auto-commit");
        }
    }

    @Test
    void laChiusuraForzataConUnRisultatoApertoLasciaLaSessioneUsabile() throws Exception {
        try (DatabaseSession s = engine.open()) {
            read(s, "SELECT * FROM lettura_tx ORDER BY id");
            s.forceClose().get(60, TimeUnit.SECONDS);
            assertEquals(ROWS, number(s, "SELECT COUNT(*) FROM lettura_tx"));
            assertTrue(s.isAutoCommit());
        }
    }

    private static long written(DatabaseSession s, String sql) throws Exception {
        try (DatabaseSession observer = engine.open()) {
            run(observer, "DELETE FROM lettura_tx_log");
            ExecutionResult.Rows page = read(s, sql);
            while (page.hasMore()) {
                page = s.fetchMore(200).get(120, TimeUnit.SECONDS);
            }
            long count = number(observer, "SELECT COUNT(*) FROM lettura_tx_log");
            run(observer, "DELETE FROM lettura_tx_log");
            return count;
        }
    }

    @Test
    void visteEFunzioniScritteComeColonneScrivonoComeInAutoCommit() throws Exception {
        try (DatabaseSession s = engine.open()) {
            assertEquals(1000, written(s, "SELECT * FROM lettura_tx_zitta"));
            assertEquals(500, written(s, "SELECT * FROM lettura_tx_tardi"));
            assertEquals(1000, written(s, "SELECT t.h FROM lettura_tx t WHERE t.id <= 1000"));
        }
    }

    @Test
    void dentroUnBeginScrittoAManoLaLetturaNonToccaLaTransazione() throws Exception {
        try (DatabaseSession s = engine.open(); DatabaseSession observer = engine.open()) {
            String value = "SELECT testo FROM lettura_tx WHERE id = 2";
            for (String end : new String[] {"COMMIT", "ROLLBACK"}) {
                run(s, "UPDATE lettura_tx SET testo = 'prima' WHERE id = 2");
                run(s, "BEGIN");
                run(s, "UPDATE lettura_tx SET testo = 'dopo' WHERE id = 2");
                ExecutionResult.Rows first = read(s, "SELECT * FROM lettura_tx ORDER BY id");
                readRest(s, first);
                assertEquals("prima", LiveEngine.rows(observer, value).getFirst().getFirst(), "non confermata");
                run(s, end);
                assertEquals(end.equals("COMMIT") ? "dopo" : "prima",
                        LiveEngine.rows(observer, value).getFirst().getFirst());
            }
        }
    }

    @Test
    void lasciareOSostituireUnRisultatoGrandeMentreSiLeggeIlResto() throws Exception {
        try (DatabaseSession s = engine.open(); DatabaseSession observer = engine.open()) {
            run(s, "CREATE TABLE lettura_tx_grande AS SELECT g AS id, repeat('x', 100) AS testo "
                    + "FROM generate_series(1, 1000000) g");
            run(s, "ANALYZE lettura_tx_grande");
            long pid = number(s, "SELECT pg_backend_pid()");
            for (boolean release : new boolean[] {true, false}) {
                ExecutionResult.Rows first = read(s, "SELECT * FROM lettura_tx_grande");
                assertFalse(s.driverHoldsWholeResult(first.cursor()), "il driver legge a blocchi");
                // Un'operazione che vuole il risultato intero fa partire la lettura del resto.
                var isolation = s.currentIsolation();
                Thread.sleep(100);
                if (release) {
                    s.releaseCursor(first.cursor()).get(120, TimeUnit.SECONDS);
                } else {
                    assertEquals(ROWS, number(s, "SELECT COUNT(*) FROM lettura_tx"));
                }
                isolation.get(120, TimeUnit.SECONDS);
                assertTrue(s.isAutoCommit());
                assertEquals("idle", state(observer, pid));
                assertEquals(ROWS, number(s, "SELECT COUNT(*) FROM lettura_tx"));
            }
        }
    }

    @Test
    void dueLettureInCodaInsiemeSiLeggonoFinoInFondo() throws Exception {
        try (DatabaseSession s = engine.open()) {
            for (int i = 0; i < 3; i++) {
                var one = s.execute("SELECT * FROM lettura_tx_stima ORDER BY id",
                        new ExecutionOptions(500, 1000, false));
                var many = s.execute("SELECT * FROM lettura_tx ORDER BY id", EDITOR);
                assertFalse(((ExecutionResult.Rows) one.get(120, TimeUnit.SECONDS)).hasMore());
                readRest(s, (ExecutionResult.Rows) many.get(120, TimeUnit.SECONDS));
                // La prima, che sta in una pagina, la prossima volta si leggerebbe come sempre.
                run(s, "UPDATE lettura_tx SET testo = testo WHERE id = 1");
            }
        }
    }

    @Test
    void conUnPianoParalleloSiLeggeComeSempre() throws Exception {
        try (DatabaseSession s = engine.open(); DatabaseSession observer = engine.open()) {
            // Un risultato sopra la soglia il server non lo parallelizza da solo, perché passare le righe
            // tra processi costa: qui si azzerano quei costi, solo per questa sessione.
            run(s, "SET parallel_setup_cost = 0");
            run(s, "SET parallel_tuple_cost = 0");
            run(s, "SET min_parallel_table_scan_size = 0");
            long pid = number(s, "SELECT pg_backend_pid()");
            for (String sql : new String[] {"SELECT * FROM lettura_tx ORDER BY testo LIMIT 19000",
                    "SELECT * FROM lettura_tx WHERE id > 0"}) {
                // La stessa lettura senza processi paralleli va a blocchi: a fermarla è solo il Gather.
                run(s, "SET max_parallel_workers_per_gather = 0");
                assertAboveThreshold(s, sql);
                ExecutionResult.Rows serial = read(s, sql);
                assertFalse(s.driverHoldsWholeResult(serial.cursor()), sql);
                s.releaseCursor(serial.cursor()).get(120, TimeUnit.SECONDS);
                run(s, "SET max_parallel_workers_per_gather = 2");
                String plan = LiveEngine.rows(s, "EXPLAIN " + sql).toString();
                assertTrue(plan.contains("Gather"), plan);
                ExecutionResult.Rows first = read(s, sql);
                assertTrue(s.driverHoldsWholeResult(first.cursor()), sql);
                assertEquals("idle", state(observer, pid));
                s.releaseCursor(first.cursor()).get(120, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void fermandosiDopoAlcunePagineLaTransazioneSiChiude() throws Exception {
        try (DatabaseSession s = engine.open(); DatabaseSession observer = engine.open()) {
            long pid = number(s, "SELECT pg_backend_pid()");
            ExecutionResult.Rows first = read(s, "SELECT * FROM lettura_tx ORDER BY id");
            assertFalse(s.driverHoldsWholeResult(first.cursor()), "il driver legge a blocchi");
            s.fetchMore(first.cursor(), 200, 0).get(120, TimeUnit.SECONDS);
            s.wholeResultLoaded(first.cursor()).get(30, TimeUnit.SECONDS);
            assertEquals("idle", state(observer, pid));
        }
    }

    @Test
    void unaConnessioneUccisaNonSiRiapreELaModificaDopoNonTocaUnAltraTabella() throws Exception {
        try (DatabaseSession s = engine.open(); DatabaseSession observer = engine.open()) {
            run(observer, "CREATE SCHEMA lettura_tx_altro");
            try {
                run(observer, "CREATE TABLE lettura_tx_altro.lettura_tx_log (id integer)");
                run(observer, "INSERT INTO lettura_tx_log VALUES (-2)");
                run(s, "SET search_path = lettura_tx_altro");
                long pid = number(s, "SELECT pg_backend_pid()");
                read(s, "SELECT * FROM public.lettura_tx ORDER BY id");
                LiveEngine.rows(observer, "SELECT pg_terminate_backend(" + pid + ")");
                // Oltre il tempo dopo cui un risultato fermo si porta nel client.
                Thread.sleep(3_500);
                var delete = s.execute("DELETE FROM lettura_tx_log", ExecutionOptions.DEFAULT.confirm());
                assertTrue(delete.handle((r, e) -> e != null).get(120, TimeUnit.SECONDS), "errore, non un'altra sessione");
                assertEquals(1, number(observer, "SELECT COUNT(*) FROM public.lettura_tx_log WHERE id = -2"));
            } finally {
                LiveEngine.attempt(observer, "DELETE FROM public.lettura_tx_log WHERE id = -2");
                LiveEngine.attempt(observer, "DROP SCHEMA lettura_tx_altro CASCADE");
            }
        }
    }

    @Test
    void conUnTempoLimiteBreveDelleTransazioniSiLeggeComeSempre() throws Exception {
        try (DatabaseSession s = engine.open()) {
            run(s, "SET idle_in_transaction_session_timeout = '1s'");
            ExecutionResult.Rows first = read(s, "SELECT * FROM lettura_tx ORDER BY id");
            assertTrue(s.driverHoldsWholeResult(first.cursor()));
            readRest(s, first);
        }
    }
}
