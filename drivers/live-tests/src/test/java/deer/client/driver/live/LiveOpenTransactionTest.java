package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.IsolationLevel;
import deer.client.db.ExecutionResult;
import deer.client.db.ExplainedDatabaseException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.DatabaseSession.TransactionState;
import deer.client.engine.ExecutionOptions;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Una transazione senza modifiche, o fallita subito, si vede e si chiude. */
@Tag(LiveEngine.TAG)
class LiveOpenTransactionTest {
    private static final String TABLE = "transazione_aperta";

    private static LiveEngine engine() {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql") || engine.id().equals("cockroachdb"),
                "il driver non sa se il server è in una transazione");
        return engine;
    }

    private static ExecutionResult run(DatabaseSession s, String sql) {
        return s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void unLockSenzaModificheSiVedeESiRilasciaConIlRollback() throws Exception {
        LiveEngine engine = engine();
        try (DatabaseSession s = engine.open(); DatabaseSession other = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            run(s, "CREATE TABLE " + TABLE + " (id INT PRIMARY KEY, nota TEXT)");
            try {
                run(s, "INSERT INTO " + TABLE + " VALUES (2, 'seconda')");
                s.setAutoCommit(false).join();
                assertEquals(TransactionState.NONE, s.transactionState());
                run(s, "SELECT * FROM " + TABLE + " WHERE id = 2 FOR UPDATE");
                assertEquals(TransactionState.UNCHANGED, s.transactionState());
                assertTrue(s.hasOpenTransaction());
                assertFalse(s.transactionPending(), "non ci sono modifiche da confermare");

                var blocked = other.execute("UPDATE " + TABLE + " SET nota = 'altra' WHERE id = 2",
                        ExecutionOptions.DEFAULT);
                assertThrows(java.util.concurrent.TimeoutException.class, () -> blocked.get(1, TimeUnit.SECONDS));
                s.rollback().join();
                blocked.get(20, TimeUnit.SECONDS);
                assertEquals(TransactionState.NONE, s.transactionState());

                run(s, "UPDATE " + TABLE + " SET nota = 'mia' WHERE id = 2");
                assertEquals(TransactionState.CHANGED, s.transactionState());
                s.commit().join();
                assertEquals(TransactionState.NONE, s.transactionState());
            } finally {
                s.rollback().join();
                s.setAutoCommit(true).join();
                LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            }
        }
    }

    @Test
    void unaTransazioneFallitaAllaPrimaIstruzioneSiVedeESiAnnulla() throws Exception {
        try (DatabaseSession s = engine().open()) {
            s.setAutoCommit(false).join();
            assertThrows(CompletionException.class, () -> run(s, "SELECT 1 / 0"));
            assertEquals(TransactionState.FAILED, s.transactionState());
            assertFalse(s.transactionPending());
            s.rollback().join();
            assertEquals(TransactionState.NONE, s.transactionState());
            var rows = (ExecutionResult.Rows) run(s, "SELECT 42");
            assertEquals("42", String.valueOf(rows.rows().getFirst().getFirst()));

            // Tornare all'auto-commit chiude anche una transazione fallita senza modifiche.
            s.rollback().join();
            assertThrows(CompletionException.class, () -> run(s, "SELECT 1 / 0"));
            assertTrue(s.autoCommitUnlessPending().join());
            assertEquals(TransactionState.NONE, s.transactionState());
            run(s, "SELECT 42");
        }
    }

    @Test
    void lIsolamentoNonSiCambiaDentroUnaTransazioneCheHaSoloLetto() throws Exception {
        try (DatabaseSession s = engine().open()) {
            s.setAutoCommit(false).join();
            run(s, "SELECT 42");
            var e = assertThrows(CompletionException.class,
                    () -> s.setIsolation(IsolationLevel.SERIALIZABLE).join());
            assertInstanceOf(ExplainedDatabaseException.class, e.getCause());
            s.rollback().join();
            s.setIsolation(IsolationLevel.SERIALIZABLE).join();
            assertEquals(IsolationLevel.SERIALIZABLE, s.currentIsolation().join());
            assertEquals(TransactionState.NONE, s.transactionState(), "chiedere il livello non apre niente");
        }
    }

    @Test
    void ilKeepAliveNonApreUnaTransazione() throws Exception {
        try (DatabaseSession s = engine().open()) {
            s.setAutoCommit(false).join();
            s.ping().join();
            assertEquals(TransactionState.NONE, s.transactionState());
            run(s, "SELECT 42");
            s.ping().join();
            assertEquals(TransactionState.UNCHANGED, s.transactionState(), "quella dell'utente resta");
        }
    }
}
