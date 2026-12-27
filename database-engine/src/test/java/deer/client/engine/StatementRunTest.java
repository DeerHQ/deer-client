package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin.SourceDefinition;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Togliere, ricreare e, se non riesce, rimettere con le impostazioni di prima. */
class StatementRunTest {
    private static final ExecutionOptions CONFIRMED = new ExecutionOptions(100, 100, true);
    /** La prima istruzione prepara, l'ultima toglie ciò che ha preparato. */
    private static final List<String> BEFORE = List.of("CREATE TABLE prima (x)");
    private static final List<String> AFTER = List.of("DROP TABLE prima", "CREATE TABLE dopo (x)");

    private static DatabaseSession open(Path dir) throws Exception {
        var profile = new ConnectionProfile("prova", "Prova", "sqlite", "", 0, dir.resolve("a.db").toString(), "", "",
                Map.of(), Environment.DEV, "", false, true, false);
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
    }

    private static StatementRun failing(DatabaseSession s, String original) {
        s.execute("CREATE VIEW v AS SELECT 1 AS x", CONFIRMED).join();
        var run = new StatementRun(List.of("DROP VIEW v", "CREATE VIEW v AS SELEC 2"), CONFIRMED,
                new SourceDefinition(original, BEFORE, AFTER));
        assertThrows(CompletionException.class, () -> run.start(CompletableFuture.completedFuture(s)).join());
        assertEquals(1, run.executed());
        // Quelle dopo il testo partono comunque, nell'ordine.
        assertThrows(CompletionException.class, () -> s.execute("SELECT * FROM prima", CONFIRMED).join());
        s.execute("SELECT * FROM dopo", CONFIRMED).join();
        return run;
    }

    @Test
    void rimetteConLeIstruzioniIntorno(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            // Il testo usa la tabella preparata: senza, non si crea.
            var run = failing(s, "CREATE TABLE v AS SELECT * FROM prima");
            assertEquals(StatementRun.Restored.DONE, run.restored());
            s.execute("SELECT x FROM v", CONFIRMED).join();
        }
    }

    /** La definizione nuova si crea con le stesse impostazioni di quella di prima. */
    @Test
    void ancheLaNuovaDefinizioneHaLeIstruzioniIntorno(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            s.execute("CREATE VIEW v AS SELECT 1 AS x", CONFIRMED).join();
            var run = new StatementRun(List.of("DROP VIEW v", "CREATE TABLE v AS SELECT * FROM prima"), CONFIRMED,
                    new SourceDefinition("CREATE VIEW v AS SELECT 1 AS x", BEFORE, AFTER));
            assertEquals(2, run.start(CompletableFuture.completedFuture(s)).join());
            assertEquals(StatementRun.Restored.NOT_NEEDED, run.restored());
            s.execute("SELECT x FROM v", CONFIRMED).join();
            assertThrows(CompletionException.class, () -> s.execute("SELECT * FROM prima", CONFIRMED).join());
            s.execute("SELECT * FROM dopo", CONFIRMED).join();
        }
    }

    @Test
    void seLeIstruzioniDiPrimaNonRiesconoNonSiToglieNulla(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            s.execute("CREATE VIEW v AS SELECT 1 AS x", CONFIRMED).join();
            var run = new StatementRun(List.of("DROP VIEW v", "CREATE VIEW v AS SELECT 2 AS x"), CONFIRMED,
                    new SourceDefinition("CREATE VIEW v AS SELECT 1 AS x", List.of("SELEC 1"), List.of()));
            assertThrows(CompletionException.class, () -> run.start(CompletableFuture.completedFuture(s)).join());
            assertEquals(0, run.executed());
            assertEquals(StatementRun.Restored.NOT_NEEDED, run.restored());
            s.execute("SELECT x FROM v", CONFIRMED).join();
        }
    }

    /** L'oggetto nuovo c'è già quando il resto non riesce: si toglie anche lui, e di quello di prima torna tutto. */
    @Test
    void seLaNuovaDefinizioneNonSiCompletaTornaTuttaQuellaDiPrima(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            s.execute("CREATE TABLE t (x)", CONFIRMED).join();
            s.execute("CREATE INDEX i ON t (x)", CONFIRMED).join();
            var run = new StatementRun(List.of("DROP TABLE t", "CREATE TABLE t (y)", "CREATE INDEX i ON t (manca)"),
                    CONFIRMED, new SourceDefinition("CREATE TABLE t (x)", List.of("CREATE INDEX i ON t (x)"), List.of(),
                            List.of()));
            assertThrows(CompletionException.class, () -> run.start(CompletableFuture.completedFuture(s)).join());
            assertEquals(2, run.executed());
            assertEquals(StatementRun.Restored.DONE, run.restored(), () -> String.valueOf(run.restoreError()));
            s.execute("SELECT x FROM t INDEXED BY i WHERE x = 1", CONFIRMED).join();
        }
    }

    @Test
    void seIlRipristinoFallisceLaSessioneTornaComunqueComEra(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            var run = failing(s, "CREATE VIEW v AS SELEC 1");
            assertEquals(StatementRun.Restored.FAILED, run.restored());
            assertNotNull(run.restoreError());
        }
    }
}
