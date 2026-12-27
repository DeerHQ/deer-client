package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** SQLite vero che chiude da solo la transazione dopo un errore: la sessione se ne accorge e lo dice. */
@Timeout(60)
class TransazioneChiusaDalDatabaseTest {
    private static final String ENDLESS =
            "WITH RECURSIVE r(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM r WHERE n < 900000000) SELECT ";
    private static final String ENDLESS_INSERT = "INSERT INTO t " + ENDLESS + "n FROM r";
    private static final String ENDLESS_SELECT = ENDLESS + "count(*) FROM r";

    @TempDir
    Path dir;

    private DatabaseSession open(boolean autoCommit, ConnectionOptions options) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(TransazioniSmartTest.sqlite(dir.resolve("t.db"), autoCommit, options), null);
    }

    /** Commit manuale, una tabella confermata con la riga 1 e una riga 2 ancora in sospeso. */
    private DatabaseSession pending() throws Exception {
        DatabaseSession s = open(false, ConnectionOptions.DEFAULTS);
        run(s, "CREATE TABLE t (x)");
        run(s, "INSERT INTO t VALUES (1)");
        s.commit().join();
        run(s, "INSERT INTO t VALUES (2)");
        assertTrue(s.hasOpenTransaction());
        return s;
    }

    private static ExecutionResult run(DatabaseSession s, String sql) {
        return s.execute(sql, new ExecutionOptions(500, 200, true)).join();
    }

    private static long count(DatabaseSession s) {
        var rows = (ExecutionResult.Rows) run(s, "SELECT count(*) FROM t");
        return ((Number) rows.rows().getFirst().getFirst()).longValue();
    }

    /** Le righe che vede un'altra connessione: solo quelle confermate. */
    private long committed() throws Exception {
        try (var other = open(true, ConnectionOptions.DEFAULTS)) {
            return count(other);
        }
    }

    private static DatabaseException failure(CompletableFuture<?> work) {
        return (DatabaseException) assertThrows(CompletionException.class, work::join).getCause();
    }

    private static DatabaseException cancelled(DatabaseSession s, CompletableFuture<?> work) throws Exception {
        Thread.sleep(400);
        assertFalse(work.isDone(), "l'istruzione è finita prima dell'annullamento");
        s.cancel();
        return failure(work);
    }

    private static void saysLost(DatabaseException e) {
        assertTrue(e instanceof ExplainedDatabaseException x
                && x.explanation().code() == EngineProblem.ROLLED_BACK_BY_DATABASE, e.toString());
    }

    @Test
    void fermareUnaScritturaDiceCheLeModificheSonoPerseERimetteLoStatoVero() throws Exception {
        try (var s = pending()) {
            var heard = new CopyOnWriteArrayList<DatabaseSession.TransactionChange>();
            s.onTransactionChange(heard::add);
            DatabaseException e = cancelled(s, s.execute(ENDLESS_INSERT, ExecutionOptions.DEFAULT));
            saysLost(e);
            assertTrue(e.getMessage().contains("SQLITE_INTERRUPT"), e.getMessage());
            assertFalse(s.hasOpenTransaction());
            assertEquals(List.of(), s.transactionLog());
            assertEquals(List.of(DatabaseSession.TransactionChange.UNDONE), heard, "tutte le schede lo sanno");
            assertEquals(1, count(s));
        }
    }

    @Test
    void dopoSiPuoConfermareAnnullareEContinuareInCommitManuale() throws Exception {
        for (boolean commit : new boolean[] {true, false}) {
            try (var s = pending()) {
                cancelled(s, s.execute(ENDLESS_INSERT, ExecutionOptions.DEFAULT));
                (commit ? s.commit() : s.rollback()).join();
                assertFalse(s.hasOpenTransaction());
                run(s, "INSERT INTO t VALUES (3)");
                assertTrue(s.hasOpenTransaction());
                assertEquals(1, committed(), "la modifica nuova aspetta il commit");
                s.rollback().join();
                assertEquals(1, count(s));
                run(s, "DROP TABLE t");
                s.commit().join();
            }
        }
    }

    @Test
    void fermareUnaLetturaNonCambiaNiente() throws Exception {
        try (var s = pending()) {
            DatabaseException e = cancelled(s, s.execute(ENDLESS_SELECT, ExecutionOptions.DEFAULT));
            assertFalse(e instanceof ExplainedDatabaseException, e.toString());
            assertTrue(s.hasOpenTransaction());
            assertEquals(2, count(s));
            s.commit().join();
            assertEquals(2, committed());
        }
    }

    @Test
    void unErroreQualunqueLasciaVivaLaTransazione() throws Exception {
        try (var s = pending()) {
            failure(s.execute("INSERT INTO manca VALUES (1)", ExecutionOptions.DEFAULT));
            assertTrue(s.hasOpenTransaction());
            assertEquals(2, count(s));
        }
    }

    @Test
    void ancheIlDiscoPienoEUnConflittoCheAnnullaTutto() throws Exception {
        try (var s = pending()) {
            run(s, "PRAGMA max_page_count = 5");
            DatabaseException e = failure(s.execute("INSERT INTO t VALUES (zeroblob(1000000))",
                    ExecutionOptions.DEFAULT));
            assertTrue(e.getMessage().contains("SQLITE_FULL"), e.getMessage());
            saysLost(e);
            assertFalse(s.hasOpenTransaction());
            assertEquals(1, count(s));
            run(s, "PRAGMA max_page_count = 1000");
            run(s, "CREATE UNIQUE INDEX u ON t (x)");
            saysLost(failure(s.execute("INSERT OR ROLLBACK INTO t VALUES (1)", ExecutionOptions.DEFAULT)));
            assertFalse(s.hasOpenTransaction());
        }
    }

    @Test
    void conUnCursoreApertoLoStatoSiRiconosceLoStesso() throws Exception {
        try (var s = pending()) {
            var first = (ExecutionResult.Rows) s.execute("SELECT x FROM t UNION ALL SELECT x FROM t",
                    new ExecutionOptions(500, 1, false)).join();
            assertTrue(first.hasMore());
            saysLost(cancelled(s, s.apply(List.of(new BoundStatement(ENDLESS_INSERT, List.of())),
                    ExecutionOptions.DEFAULT)));
            assertFalse(s.hasOpenTransaction());
            assertEquals(1, count(s), "l'annullamento non resta addosso alle istruzioni dopo");
        }
    }

    @Test
    void inAutoCommitUnaModificaFermataNonLasciaIlDriverInCommitManuale() throws Exception {
        try (var s = open(true, ConnectionOptions.DEFAULTS)) {
            run(s, "CREATE TABLE t (x)");
            DatabaseException e = cancelled(s, s.apply(List.of(new BoundStatement(ENDLESS_INSERT, List.of())),
                    ExecutionOptions.DEFAULT));
            assertFalse(e instanceof ExplainedDatabaseException, "niente era in sospeso: " + e);
            assertTrue(e.getMessage().contains("SQLITE_INTERRUPT"), e.getMessage());
            run(s, "INSERT INTO t VALUES (1)");
            assertEquals(1, committed());
        }
    }

    @Test
    void laModificaTenutaInSospesoELaProvaFermateDiconoIlVero() throws Exception {
        try (var s = pending()) {
            saysLost(cancelled(s, s.executeHeld(ENDLESS_INSERT, ExecutionOptions.DEFAULT)));
            assertFalse(s.hasOpenTransaction());
            assertFalse(s.hasHeldChange());
            run(s, "INSERT INTO t VALUES (2)");
            saysLost(cancelled(s, DryRun.run(s, List.of(ENDLESS_INSERT))));
            assertFalse(s.hasOpenTransaction());
            assertEquals(1, count(s));
        }
    }

    @Test
    void ancheInModalitaSmart() throws Exception {
        try (var s = open(true, ConnectionOptions.DEFAULTS.withSmartCommit(true))) {
            run(s, "CREATE TABLE t (x)");
            s.commit().join();
            for (int i = 0; i < 2; i++) {
                boolean held = i == 1;
                run(s, "INSERT INTO t VALUES (1)");
                saysLost(cancelled(s, held ? s.executeHeld(ENDLESS_INSERT, ExecutionOptions.DEFAULT)
                        : s.execute(ENDLESS_INSERT, ExecutionOptions.DEFAULT)));
                assertFalse(s.hasOpenTransaction());
                assertTrue(s.isAutoCommit());
            }
            cancelled(s, s.execute(ENDLESS_INSERT, ExecutionOptions.DEFAULT));
            assertTrue(s.isAutoCommit(), "anche se è la prima modifica");
            assertEquals(0, count(s));
        }
    }

    @Test
    void dopoUnCommitScrittoAManoUnErroreNonParlaDiModifichePerse() throws Exception {
        try (var s = pending()) {
            run(s, "COMMIT");
            assertEquals(2, committed());
            run(s, "INSERT INTO t VALUES (3)");
            failure(s.execute("SELECT * FROM manca", ExecutionOptions.DEFAULT));
            assertTrue(s.hasOpenTransaction());
            assertEquals(2, committed(), "la modifica nuova aspetta il commit");
            s.rollback().join();
            assertEquals(2, count(s));
        }
    }

    @Test
    void unImportazioneSenzaSpazioDiceCheLaTransazioneEPersa() throws Exception {
        try (var s = pending()) {
            run(s, "PRAGMA max_page_count = 5");
            Iterator<List<Object>> rows = Stream.<List<Object>>generate(() -> List.of("x".repeat(500)))
                    .limit(1000).iterator();
            DatabaseException e = failure(s.insertBatch(
                    new MetaNode(MetaKind.TABLE, "t", null, null, null, null, "", false), List.of("x"), rows, 100,
                    ExecutionOptions.DEFAULT));
            assertTrue(e.getMessage().contains("SQLITE_FULL"), e.getMessage());
            // Qui SQLite può annullare la sola istruzione: conta che la sessione dica ciò che è successo.
            assertEquals(s.hasOpenTransaction() ? 2 : 1, count(s));
        }
    }
}
