package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.IsolationLevel;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.RowSink;
import deer.client.engine.DatabaseSession;
import deer.client.engine.DatabaseSession.TransactionState;
import deer.client.engine.ExecutionOptions;
import java.util.List;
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
    void laModalitaSmartLasciaInSospesoLeScrittureDelleFunzioni() throws Exception {
        LiveEngine engine = engine();
        assumeTrue(engine.id().equals("postgresql"), "verifica la modalità smart di PostgreSQL");
        var profile = engine.profile();
        String call = "SELECT transazione_smart_scrivi()";
        String count = "SELECT count(*) FROM transazione_smart_righe";
        try (DatabaseSession other = engine.open();
                DatabaseSession s = engine.open(profile.withOptions(profile.options().withSmartCommit(true)))) {
            run(other, "CREATE TABLE transazione_smart_righe (id INTEGER PRIMARY KEY)");
            run(other, """
                    CREATE FUNCTION transazione_smart_scrivi() RETURNS INTEGER LANGUAGE plpgsql AS $$
                    BEGIN
                        INSERT INTO transazione_smart_righe VALUES (1);
                        RETURN 1;
                    END;
                    $$
                    """);
            try {
                assertEquals(List.of(List.of(0L)), LiveEngine.rows(s, count));
                assertTrue(s.isAutoCommit());
                assertEquals(List.of(List.of(1)), LiveEngine.rows(s, call));
                assertEquals(TransactionState.CHANGED, s.transactionState());
                assertEquals(List.of(call), s.transactionLog());
                assertEquals(List.of(List.of(0L)), LiveEngine.rows(other, count));
                s.rollback().join();
                assertTrue(s.isAutoCommit());
                assertEquals(List.of(List.of(0L)), LiveEngine.rows(other, count));

                assertEquals(1L, s.stream(call, ExecutionOptions.DEFAULT, new RowSink() {
                    @Override public void start(List<ColumnInfo> columns) {}
                    @Override public void row(List<Object> values) { assertEquals(List.of(1), values); }
                    @Override public void end() {}
                }).join());
                assertEquals(TransactionState.CHANGED, s.transactionState());
                assertEquals(List.of(List.of(0L)), LiveEngine.rows(other, count));
                s.commit().join();
                assertTrue(s.isAutoCommit());
                assertEquals(List.of(List.of(1L)), LiveEngine.rows(other, count));
            } finally {
                s.rollback().join();
                run(other, "DROP FUNCTION transazione_smart_scrivi()");
                run(other, "DROP TABLE transazione_smart_righe");
            }
        }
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
    void unaFunzioneCheScriveRestaInSospesoInCommitManuale() throws Exception {
        LiveEngine engine = engine();
        assumeTrue(engine.id().equals("postgresql"));
        try (DatabaseSession s = engine.open()) {
            run(s, "CREATE TEMP TABLE transazione_funzione (id INT PRIMARY KEY)");
            run(s, """
                    CREATE FUNCTION pg_temp.scrivi_transazione(n INT) RETURNS INT LANGUAGE SQL AS
                    $$ INSERT INTO transazione_funzione VALUES (n) RETURNING id $$
                    """);
            s.setAutoCommit(false).join();
            String sql = "SELECT pg_temp.scrivi_transazione(10)";
            run(s, sql);
            assertEquals(TransactionState.CHANGED, s.transactionState());
            assertEquals(List.of(sql), s.transactionLog());
            assertFalse(s.autoCommitUnlessPending().join());
            s.rollback().join();
            assertEquals(TransactionState.NONE, s.transactionState());
            var rows = (ExecutionResult.Rows) run(s, "SELECT id FROM transazione_funzione");
            assertTrue(rows.rows().isEmpty());
        }
    }

    /** Come sopra, con la pagina consegnata prima del controllo. */
    @Test
    void unaFunzioneCheScriveDallEditorRestaInSospesoAncheSeSiChiudeSubito() throws Exception {
        LiveEngine engine = engine();
        assumeTrue(engine.id().equals("postgresql"));
        try (DatabaseSession s = engine.open()) {
            run(s, "CREATE TEMP TABLE transazione_editor (id INT PRIMARY KEY)");
            run(s, """
                    CREATE FUNCTION pg_temp.scrivi_editor(n INT) RETURNS INT LANGUAGE SQL AS
                    $$ INSERT INTO transazione_editor VALUES (n) RETURNING id $$
                    """);
            s.setAutoCommit(false).join();
            ExecutionOptions editor = ExecutionOptions.DEFAULT.withDeferredOrigin(true);
            s.execute("SELECT * FROM transazione_editor", editor).join();
            assertFalse(s.pendingKnown().join(), "una lettura non lascia modifiche");
            String sql = "SELECT pg_temp.scrivi_editor(10)";
            s.execute(sql, editor).join();
            assertFalse(s.autoCommitUnlessPending().join());
            assertEquals(TransactionState.CHANGED, s.transactionState());
            assertEquals(List.of(sql), s.transactionLog());
            s.rollback().join();
            var rows = (ExecutionResult.Rows) run(s, "SELECT id FROM transazione_editor");
            assertTrue(rows.rows().isEmpty());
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
