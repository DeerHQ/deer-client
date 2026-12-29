package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Un'istruzione fallita può lasciare le righe scritte prima dell'errore: restano in sospeso e si vedono. */
class ScritturaParzialeTest {
    @TempDir
    Path dir;

    private DatabaseSession open(boolean autoCommit, ConnectionOptions options) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(TransazioniSmartTest.sqlite(dir.resolve("incassi.db"), autoCommit, options), null);
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT).join();
    }

    private static void fails(DatabaseSession s, String sql) {
        var e = assertThrows(CompletionException.class, () -> run(s, sql), sql);
        assertTrue(e.getMessage().contains("failed") || e.getMessage().contains("SQLITE_ERROR"), e.getMessage());
    }

    private static String count(DatabaseSession s) {
        return ((ExecutionResult.Rows) s.execute("SELECT COUNT(*) FROM incassi", ExecutionOptions.DEFAULT).join())
                .rows().getFirst().getFirst().toString();
    }

    @BeforeEach
    void prepara() throws Exception {
        try (var s = open(true, ConnectionOptions.DEFAULTS)) {
            run(s, "CREATE TABLE incassi (id INTEGER PRIMARY KEY)");
            run(s, "INSERT INTO incassi VALUES (2)");
            run(s, "CREATE TABLE rigida (id INTEGER PRIMARY KEY ON CONFLICT FAIL)");
            run(s, "INSERT INTO rigida VALUES (2)");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSERT OR FAIL INTO incassi VALUES (1), (2), (3)", "INSERT INTO rigida VALUES (1), (2)",
        "UPDATE OR FAIL incassi SET id = 7 WHERE id > 0"})
    void inCommitManualeLeRigheScrittePrimaDellErroreRestanoInSospeso(String sql) throws Exception {
        try (var s = open(true, ConnectionOptions.DEFAULTS); var other = open(true, ConnectionOptions.DEFAULTS)) {
            run(s, "INSERT INTO incassi VALUES (5)");
            s.setAutoCommit(false).join();
            fails(s, sql);
            assertTrue(s.transactionPending());
            assertEquals(1, s.transactionLog().size());
            assertEquals("2", count(other));
            s.rollback().join();
            assertFalse(s.transactionPending());
            assertEquals("2", count(s));
        }
    }

    @Test
    void unErroreCheNonLasciaNienteNonApreUnaTransazione() throws Exception {
        try (var s = open(false, ConnectionOptions.DEFAULTS)) {
            for (String sql : new String[] {"INSERT INTO incassi VALUES (1), (2)", "INSERT INTO nessuna VALUES (1)",
                "INSERT OR FAIL INTO incassi VALUES (2), (3)", "INSER INTO incassi VALUES (1)"}) {
                fails(s, sql);
                assertFalse(s.transactionPending(), sql);
            }
            run(s, "INSERT INTO incassi VALUES (1)");
            fails(s, "INSERT INTO incassi VALUES (9), (1)");
            assertEquals(1, s.transactionLog().size(), "resta in sospeso solo quella riuscita");
        }
    }

    @Test
    void inModalitaSmartLaScritturaParzialeAspettaCommitORollback() throws Exception {
        try (var s = open(true, ConnectionOptions.DEFAULTS.withSmartCommit(true))) {
            fails(s, "INSERT OR FAIL INTO incassi VALUES (1), (2)");
            assertTrue(s.transactionPending());
            assertFalse(s.isAutoCommit());
            s.commit().join();
            assertEquals("2", count(s));
            assertTrue(s.isAutoCommit());
        }
    }

    @Test
    void inAutoCommitNonRestaNienteInSospeso() throws Exception {
        try (var s = open(true, ConnectionOptions.DEFAULTS)) {
            fails(s, "INSERT OR FAIL INTO incassi VALUES (1), (2)");
            assertFalse(s.transactionPending());
            assertEquals("2", count(s));
        }
    }
}
