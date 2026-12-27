package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Explanation;
import deer.client.db.ExecutionResult;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.EngineProblem;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Il commit manuale su DuckDB: un errore annulla tutto, e la sessione lo dice. */
class DuckDbTransazioniTest {
    private static final ExecutionOptions OPTIONS = ExecutionOptions.DEFAULT.confirm();

    @TempDir
    Path dir;

    @BeforeEach
    void libreriaNativa() {
        assumeTrue(DuckDbConformanceTest.nativeHere(), "DuckDB non ha la libreria nativa per questa piattaforma");
    }

    private DatabaseSession open() throws Exception {
        var profile = new ConnectionProfile("id-tx", "prova", "duckdb", "", 0, dir.resolve("tx.duckdb").toString(),
                "", "", Map.of(), Environment.DEV, "", false, true, false);
        return new ConnectionFactory(PluginRegistry.load(), DuckDbConformanceTest.library(dir)).open(profile, null);
    }

    /** Una tabella con una riga «prima», e il commit manuale. */
    private DatabaseSession manual() throws Exception {
        DatabaseSession s = open();
        run(s, "CREATE TABLE persistenza(id INTEGER PRIMARY KEY, nota VARCHAR)");
        run(s, "INSERT INTO persistenza VALUES (1, 'prima')");
        s.setAutoCommit(false).join();
        return s;
    }

    private static ExecutionResult run(DatabaseSession s, String sql) {
        return s.execute(sql, OPTIONS).join();
    }

    private static String note(DatabaseSession s) {
        return ((ExecutionResult.Rows) run(s, "SELECT nota FROM persistenza WHERE id = 1")).rows().getFirst()
                .getFirst().toString();
    }

    private static void update(DatabaseSession s, String note) {
        run(s, "UPDATE persistenza SET nota = '" + note + "' WHERE id = 1");
    }

    private static void refused(EngineProblem expected, CompletableFuture<?> work) {
        CompletionException e = assertThrows(CompletionException.class, work::join);
        assertEquals(Optional.of(expected), Explanation.find(e.getCause()).map(Explanation::code),
                () -> "errore: " + e.getCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSERT INTO persistenza VALUES (1, 'duplicato')", "SELECT * FROM sconosciuta",
        "SELECT CAST('x' AS INTEGER)", "SELECT * FROM WHERE"})
    void ilCommitDopoUnErroreDiceCheTuttoEAnnullato(String wrong) throws Exception {
        try (DatabaseSession s = manual()) {
            update(s, "dopo");
            assertEquals("dopo", note(s));
            assertThrows(CompletionException.class, () -> run(s, wrong));
            assertTrue(s.transactionPending(), "decide l'utente");
            refused(EngineProblem.TRANSACTION_FAILED, s.execute("SELECT 1", OPTIONS));
            refused(EngineProblem.COMMIT_ROLLED_BACK, s.commit());
            assertFalse(s.transactionPending());
            assertEquals("prima", note(s));
            update(s, "ripreso");
            s.commit().join();
        }
        try (DatabaseSession s = open()) {
            assertEquals("ripreso", note(s), "la transazione dopo si conferma davvero");
        }
    }

    @Test
    void ancheIlCommitScrittoELAutoCommitRiaccesoLoDicono() throws Exception {
        try (DatabaseSession s = manual()) {
            update(s, "dopo");
            assertThrows(CompletionException.class, () -> run(s, "SELECT * FROM sconosciuta"));
            refused(EngineProblem.COMMIT_ROLLED_BACK, s.execute("COMMIT", OPTIONS));
            assertEquals("prima", note(s));
            update(s, "dopo");
            assertThrows(CompletionException.class, () -> run(s, "SELECT * FROM sconosciuta"));
            refused(EngineProblem.COMMIT_ROLLED_BACK, s.setAutoCommit(true));
            assertTrue(s.isAutoCommit());
            assertEquals("prima", note(s));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMMIT", "END", "ROLLBACK"})
    void dopoLaFineScrittaAManoLeModificheRestanoInSospeso(String end) throws Exception {
        try (DatabaseSession s = manual()) {
            update(s, "uno");
            run(s, end);
            String kept = note(s);
            update(s, "due");
            assertTrue(s.transactionPending());
            s.rollback().join();
            assertEquals(kept, note(s), "il rollback annulla la modifica dopo " + end);
            update(s, "tre");
            s.commit().join();
            assertEquals("tre", note(s));
        }
    }

    @Test
    void unaTransazioneApertaAManoRestaQuella() throws Exception {
        try (DatabaseSession s = manual()) {
            run(s, "COMMIT");
            update(s, "dopo");
            s.setAutoCommit(true).join();
            run(s, "BEGIN");
            update(s, "in sospeso");
            run(s, "ROLLBACK");
            assertEquals("dopo", note(s));
        }
    }
}
