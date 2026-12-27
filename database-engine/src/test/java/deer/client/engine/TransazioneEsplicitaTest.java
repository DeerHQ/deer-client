package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Un BEGIN scritto nell'editor con il commit automatico iniziale. */
class TransazioneEsplicitaTest {
    private static final String UPDATE = "UPDATE vendite SET totale=50 WHERE id=1";

    @TempDir
    Path dir;

    private DatabaseSession open() throws Exception {
        return open(ConnectionOptions.DEFAULTS);
    }

    private DatabaseSession open(ConnectionOptions options) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(TransazioniSmartTest.sqlite(dir.resolve("prova.db"), true, options), null);
    }

    private static ExecutionResult run(DatabaseSession s, String sql) {
        return s.execute(sql, ExecutionOptions.DEFAULT).join();
    }

    private static int total(DatabaseSession s) {
        var result = (ExecutionResult.Rows) run(s, "SELECT totale FROM vendite WHERE id=1");
        return ((Number) result.rows().getFirst().getFirst()).intValue();
    }

    private static void prepare(DatabaseSession s) {
        run(s, "CREATE TABLE vendite (id INTEGER PRIMARY KEY, totale INTEGER)");
        run(s, "INSERT INTO vendite VALUES (1,25)");
        assertFalse(s.hasOpenTransaction());
    }

    @Test
    void ilCommitDelClientSalvaLeModificheDopoBegin() throws Exception {
        try (var s = open(); var other = open()) {
            prepare(s);
            run(s, "/* editor */ BEGIN;");
            run(s, UPDATE);
            assertEquals(50, total(s));
            assertEquals(25, total(other));
            assertTrue(s.transactionPending(), "alla disconnessione serve la domanda");
            assertEquals(DatabaseSession.TransactionState.CHANGED, s.transactionState());
            assertEquals(List.of(UPDATE), s.transactionLog());
            assertFalse(s.isAutoCommit());
            assertFalse(s.autoCommitUnlessPending().join());
            s.commit().join();
            assertTrue(s.isAutoCommit());
            assertFalse(s.hasOpenTransaction());
            assertTrue(s.transactionLog().isEmpty());
            assertEquals(50, total(other));
        }
    }

    @Test
    void ilRollbackDelClientAnnullaESiTornaAlCommitAutomatico() throws Exception {
        try (var s = open(); var other = open()) {
            prepare(s);
            run(s, "BEGIN IMMEDIATE");
            assertEquals(DatabaseSession.TransactionState.UNCHANGED, s.transactionState());
            assertThrows(CompletionException.class, () -> run(s, "BEGIN"));
            run(s, UPDATE);
            s.rollback().join();
            assertFalse(s.hasOpenTransaction());
            assertTrue(s.isAutoCommit());
            assertEquals(25, total(s));
            run(s, UPDATE);
            assertEquals(50, total(other));
            assertFalse(s.transactionPending());
        }
    }

    @Test
    void commitERollbackScrittiChiudonoAncheIlRegistro() throws Exception {
        try (var s = open(); var other = open()) {
            prepare(s);
            for (String end : List.of("ROLLBACK", "COMMIT")) {
                run(s, "BEGIN TRANSACTION");
                run(s, UPDATE);
                assertTrue(s.transactionPending());
                run(s, end);
                assertTrue(s.isAutoCommit());
                assertFalse(s.hasOpenTransaction());
                assertTrue(s.transactionLog().isEmpty());
                assertEquals(end.equals("COMMIT") ? 50 : 25, total(other));
            }
        }
    }

    @Test
    void ilTipoDiBloccoSceltoNelBeginRestaInVigore() throws Exception {
        try (var s = open(); var other = open()) {
            prepare(s);
            run(s, "BEGIN IMMEDIATE TRANSACTION");
            assertEquals(DatabaseSession.TransactionState.UNCHANGED, s.transactionState());
            assertTrue(s.transactionLog().isEmpty());
            run(other, "PRAGMA busy_timeout = 1");
            assertThrows(CompletionException.class, () -> run(other, UPDATE));
            run(s, UPDATE);
            assertEquals(List.of(UPDATE), s.transactionLog());
            run(s, "END TRANSACTION");
            assertTrue(s.isAutoCommit());
            assertEquals(50, total(other));
        }
    }

    @Test
    void ilRilascioDelleLettureNonChiudeIlBeginEUnaModificaAnnullataDalDatabaseLoChiude() throws Exception {
        try (var s = open(); var other = open()) {
            prepare(s);
            run(s, "BEGIN");
            assertEquals(25, total(s));
            assertTrue(s.releaseReads().join());
            assertTrue(s.hasOpenTransaction());
            run(s, UPDATE);
            assertThrows(CompletionException.class,
                    () -> run(s, "INSERT OR ROLLBACK INTO vendite VALUES (1, 100)"));
            assertFalse(s.hasOpenTransaction());
            assertTrue(s.isAutoCommit());
            assertTrue(s.transactionLog().isEmpty());
            assertEquals(25, total(other));
        }
    }

    @Test
    void ilCommitDiUnaModificaTenutaPerConfermaChiudeAncheIlBegin() throws Exception {
        try (var s = open(); var other = open()) {
            prepare(s);
            run(s, "BEGIN");
            s.executeHeld(UPDATE, ExecutionOptions.DEFAULT).join();
            assertEquals(25, total(other));
            s.endHeld(true).join();
            assertTrue(s.isAutoCommit());
            assertFalse(s.hasOpenTransaction());
            assertEquals(50, total(other));
        }
    }

    @Test
    void cadutaLaConnessioneDopoBeginNonSiScriveInCommitAutomatico() throws Exception {
        try (var s = open(ConnectionOptions.DEFAULTS.withKeepAlive(0, true)); var other = open()) {
            prepare(s);
            run(s, "BEGIN");
            s.onConnection(c -> {
                c.close();
                return null;
            }).join();
            var failure = assertThrows(CompletionException.class, () -> run(s, UPDATE));
            assertTrue(failure.getCause().getMessage().contains("non è stata eseguita"));
            assertTrue(s.isAutoCommit());
            assertFalse(s.hasOpenTransaction());
            assertEquals(25, total(other));
        }
    }

    @Test
    void ilCambioDiModalitaConfermaSoloQuandoSiSceglieIlCommitAutomatico() throws Exception {
        try (var s = open(); var other = open()) {
            prepare(s);
            run(s, "BEGIN");
            run(s, UPDATE);
            s.setAutoCommit(false).join();
            assertTrue(s.transactionPending());
            assertEquals(25, total(other));
            s.setAutoCommit(true).join();
            assertTrue(s.isAutoCommit());
            assertFalse(s.hasOpenTransaction());
            assertEquals(50, total(other));
        }
    }
}
