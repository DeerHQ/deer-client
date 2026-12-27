package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.Explanation;
import deer.client.db.ExecutionResult;
import deer.client.engine.BoundStatement;
import deer.client.engine.DatabaseSession;
import deer.client.engine.EngineProblem;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Il commit dopo un'istruzione fallita, sul motore vero. Dove un errore
 * fa fallire tutta la transazione il server risponde ROLLBACK al COMMIT, e
 * l'applicazione lo deve dire; dove l'errore riguarda solo la sua istruzione
 * il commit conferma le altre, come sempre.
 */
@Tag(LiveEngine.TAG)
class LiveFailedTransactionTest {
    private static final String TABLE = "transazione_fallita";

    private static LiveEngine engine(boolean failing) {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.hasTransactions(), "il motore non ha transazioni di più istruzioni");
        assumeTrue(!failing || engine.errorFailsTransaction(), "un errore non fa fallire la transazione");
        return engine;
    }

    private static DatabaseSession open(LiveEngine engine) throws Exception {
        DatabaseSession s = engine.open(engine.profile(true));
        LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
        run(s, engine.ddl("CREATE TABLE \"" + TABLE + "\" (\"id\" INTEGER PRIMARY KEY)"));
        s.setAutoCommit(false).join();
        return s;
    }

    private static ExecutionResult run(DatabaseSession s, String sql) {
        return s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static void insert(DatabaseSession s, int id) {
        run(s, "INSERT INTO \"" + TABLE + "\" (\"id\") VALUES (" + id + ")");
    }

    private static void fail(DatabaseSession s) {
        assertThrows(CompletionException.class, () -> run(s, "SELECT * FROM \"tabella_che_non_esiste\""));
    }

    private static long rows(DatabaseSession s) {
        var result = (ExecutionResult.Rows) run(s, "SELECT COUNT(*) FROM \"" + TABLE + "\"");
        return Long.parseLong(result.rows().getFirst().getFirst().toString());
    }

    private static void refused(EngineProblem expected, CompletableFuture<?> work) {
        CompletionException e = assertThrows(CompletionException.class, work::join);
        assertEquals(Optional.of(expected), Explanation.find(e.getCause()).map(Explanation::code),
                () -> "errore: " + e.getCause());
    }

    private static void drop(DatabaseSession s) {
        s.rollback().join();
        run(s, "DROP TABLE \"" + TABLE + "\"");
        s.commit().join();
    }

    @Test
    void il_commit_dopo_un_errore_dice_se_il_server_ha_annullato_tutto() throws Exception {
        LiveEngine engine = engine(false);
        try (DatabaseSession s = open(engine)) {
            insert(s, 1);
            insert(s, 2);
            fail(s);
            if (engine.errorFailsTransaction()) {
                refused(EngineProblem.COMMIT_ROLLED_BACK, s.commit());
                assertFalse(s.transactionPending());
                assertEquals(List.of(), s.transactionLog());
                assertEquals(0, rows(s));
            } else {
                s.commit().join();
                assertEquals(2, rows(s));
            }
            // La transazione dopo è buona, qualunque cosa sia successa prima.
            insert(s, 3);
            s.commit().join();
            assertEquals(engine.errorFailsTransaction() ? 1 : 3, rows(s));
            drop(s);
        }
    }

    @Test
    void riaccendere_l_auto_commit_dopo_un_errore_dice_che_le_modifiche_non_ci_sono() throws Exception {
        try (DatabaseSession s = open(engine(true))) {
            insert(s, 1);
            fail(s);
            refused(EngineProblem.COMMIT_ROLLED_BACK, s.setAutoCommit(true));
            assertTrue(s.isAutoCommit());
            assertFalse(s.transactionPending());
            assertEquals(0, rows(s));
            insert(s, 2);
            assertEquals(1, rows(s));
            drop(s);
        }
    }

    /** Chi mostra quelle righe le rilegge: contengono modifiche che il server ha tolto. */
    @Test
    void ogni_commit_annullato_avvisa_che_le_modifiche_non_ci_sono() throws Exception {
        try (DatabaseSession s = open(engine(true))) {
            List<DatabaseSession.TransactionChange> told = new java.util.concurrent.CopyOnWriteArrayList<>();
            s.onTransactionChange(told::add);
            List<java.util.function.Supplier<CompletableFuture<?>>> ways = List.of(s::commit,
                    () -> s.execute("COMMIT", ExecutionOptions.DEFAULT.confirm()), () -> s.setAutoCommit(true));
            for (var way : ways) {
                insert(s, 1);
                fail(s);
                told.clear();
                refused(EngineProblem.COMMIT_ROLLED_BACK, way.get());
                assertEquals(0, rows(s));
                assertTrue(told.contains(DatabaseSession.TransactionChange.UNDONE), told.toString());
            }
            s.setAutoCommit(false).join();
            drop(s);
        }
    }

    @Test
    void anche_il_commit_scritto_nell_editor_dice_che_il_server_ha_annullato() throws Exception {
        try (DatabaseSession s = open(engine(true))) {
            for (String commit : List.of("COMMIT", "-- fine\nEND")) {
                insert(s, 1);
                fail(s);
                refused(EngineProblem.COMMIT_ROLLED_BACK,
                        s.execute(commit, ExecutionOptions.DEFAULT.confirm()));
                assertFalse(s.transactionPending());
                assertEquals(0, rows(s));
                s.commit().join();
            }
            insert(s, 1);
            fail(s);
            run(s, "ROLLBACK");
            assertEquals(0, rows(s));
            drop(s);
        }
    }

    @Test
    void dopo_un_errore_ogni_istruzione_dice_che_serve_un_rollback() throws Exception {
        try (DatabaseSession s = open(engine(true))) {
            insert(s, 1);
            fail(s);
            refused(EngineProblem.TRANSACTION_FAILED, s.execute("SELECT 1", ExecutionOptions.DEFAULT));
            refused(EngineProblem.TRANSACTION_FAILED, s.apply(List.of(new BoundStatement(
                    "INSERT INTO \"" + TABLE + "\" (\"id\") VALUES (2)", List.of())),
                    ExecutionOptions.DEFAULT.confirm()));
            assertTrue(s.transactionPending());
            s.rollback().join();
            assertEquals(0, rows(s));
            drop(s);
        }
    }

    @Test
    void dopo_il_ritorno_al_savepoint_il_commit_conferma() throws Exception {
        try (DatabaseSession s = open(engine(true))) {
            insert(s, 1);
            run(s, "SAVEPOINT prima");
            fail(s);
            run(s, "ROLLBACK TO SAVEPOINT prima");
            insert(s, 2);
            s.commit().join();
            assertEquals(2, rows(s));
            drop(s);
        }
    }

    @Test
    void in_modalita_smart_il_commit_rifiutato_torna_all_auto_commit() throws Exception {
        LiveEngine engine = engine(true);
        try (DatabaseSession s = open(engine)) {
            s.setAutoCommit(true).join();
            var profile = engine.profile(true);
            try (DatabaseSession smart = engine.open(
                    profile.withOptions(profile.options().withSmartCommit(true)))) {
                insert(smart, 1);
                fail(smart);
                refused(EngineProblem.COMMIT_ROLLED_BACK, smart.commit());
                assertTrue(smart.isAutoCommit());
                assertEquals(0, rows(smart));
            }
            drop(s);
        }
    }

    @Test
    void la_modifica_tenuta_in_sospeso_non_comincia_in_una_transazione_fallita() throws Exception {
        try (DatabaseSession s = open(engine(true))) {
            insert(s, 1);
            fail(s);
            refused(EngineProblem.TRANSACTION_FAILED, s.executeHeld(
                    "INSERT INTO \"" + TABLE + "\" (\"id\") VALUES (2)", ExecutionOptions.DEFAULT.confirm()));
            assertFalse(s.hasHeldChange());
            drop(s);
        }
    }
}
