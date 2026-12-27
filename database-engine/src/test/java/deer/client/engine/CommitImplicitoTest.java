package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.db.ExplainedDatabaseException;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** H2 vero conferma la transazione a ogni istruzione di schema: la sessione lo sa e lo dice. */
@Timeout(60)
class CommitImplicitoTest {
    @TempDir
    Path dir;

    private DatabaseSession open(boolean autoCommit, ConnectionOptions options) throws Exception {
        String url = "jdbc:h2:file:" + dir.resolve("t") + ";AUTO_SERVER=TRUE";
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(new ConnectionProfile("h2", "prova", "h2", "", 0, "", "sa", url, Map.of(), Environment.DEV, "",
                        false, autoCommit, false).withOptions(options), null);
    }

    private static ExecutionResult run(DatabaseSession s, String sql) {
        return s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static String nota(DatabaseSession s) {
        return String.valueOf(((ExecutionResult.Rows) run(s, "SELECT nota FROM t")).rows().getFirst().getFirst());
    }

    private static void create(DatabaseSession s) {
        run(s, "CREATE TABLE t (id INT PRIMARY KEY, nota VARCHAR(32))");
        run(s, "INSERT INTO t VALUES (1, 'prima')");
        s.commit().join();
        assertFalse(s.transactionPending());
    }

    @Test
    void dopoUnDdlRiuscitoOFallitoNonRestaNienteDaAnnullare() throws Exception {
        try (var s = open(false, ConnectionOptions.DEFAULTS); var other = open(true, ConnectionOptions.DEFAULTS)) {
            create(s);
            run(s, "UPDATE t SET nota = 'valida'");
            assertEquals("prima", nota(other));
            assertTrue(s.commitsPending("create table n (id int)"));
            assertFalse(s.commitsPending("UPDATE t SET nota = 'x'"));

            run(s, "CREATE TABLE n (id INT)");
            assertFalse(s.transactionPending());
            assertEquals(List.of(), s.transactionLog());
            assertFalse(s.commitsPending("CREATE TABLE z (id INT)"));
            s.rollback().join();
            assertEquals("valida", nota(other));

            run(s, "UPDATE t SET nota = 'fallita'");
            var e = assertThrows(CompletionException.class, () -> run(s, "CREATE TABLE n (id INT)"));
            assertTrue(e.getCause() instanceof ExplainedDatabaseException x
                    && x.explanation().code() == EngineProblem.COMMITTED_BY_DATABASE, e.toString());
            assertFalse(s.transactionPending());
            assertEquals("fallita", nota(other));
            assertFalse(s.isAutoCommit());

            // La volta dopo non c'era niente in sospeso, e l'errore è quello del database.
            e = assertThrows(CompletionException.class, () -> run(s, "CREATE TABLE n (id INT)"));
            assertFalse(e.getCause() instanceof ExplainedDatabaseException, e.toString());
        }
    }

    @Test
    void unDdlRifiutatoPrimaDiConfermareLasciaLeModificheInSospeso() throws Exception {
        try (var s = open(false, ConnectionOptions.DEFAULTS)) {
            create(s);
            run(s, "UPDATE t SET nota = 'dopo'");
            assertThrows(CompletionException.class, () -> run(s, "CREATE TABLE (id INT)"));
            assertThrows(CompletionException.class, () -> run(s, "INSERT INTO t VALUES (1, 'doppia')"));
            assertTrue(s.transactionPending());
            assertEquals(List.of("UPDATE t SET nota = 'dopo'"), s.transactionLog());
            s.rollback().join();
            assertEquals("prima", nota(s));
        }
    }

    @Test
    void inModalitaSmartDopoUnDdlTornaLAutoCommit() throws Exception {
        try (var s = open(true, ConnectionOptions.DEFAULTS.withSmartCommit(true))) {
            create(s);
            run(s, "UPDATE t SET nota = 'dopo'");
            assertFalse(s.isAutoCommit());
            run(s, "CREATE TABLE n (id INT)");
            assertTrue(s.isAutoCommit());
            assertFalse(s.transactionPending());
        }
    }
}
