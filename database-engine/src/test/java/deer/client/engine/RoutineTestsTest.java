package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.RoutineTests.Case;
import deer.client.engine.RoutineTests.Check;
import deer.client.engine.RoutineTests.CheckKind;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifiche, annullamento e rifiuti dei test delle routine, su SQLite. */
class RoutineTestsTest {

    private static DatabaseSession open(Path dir, Environment env) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers"))).open(
                new ConnectionProfile("t", "prova", "sqlite", "", 0, dir.resolve("r.db").toString(), "", "",
                        Map.of(), env, "", false, true, false, ConnectionOptions.DEFAULTS), null);
    }

    private static Case test(String call, Check... checks) {
        return new Case("caso", "", "", "INSERT INTO t VALUES (${v});", call, "", Map.of("v", "7"), List.of(),
                List.of(checks));
    }

    @Test
    void leVerifichePassanoOFallisconoEIDatiRestanoComePrima(@TempDir Path dir) throws Exception {
        try (var s = open(dir, Environment.DEV)) {
            s.execute("CREATE TABLE t (v INTEGER)", ExecutionOptions.DEFAULT).join();
            var passed = RoutineTests.run(s, test("SELECT sum(v) AS totale FROM t",
                    new Check(CheckKind.VALUE, "totale", "7"), new Check(CheckKind.ROWS, "1", "7"),
                    new Check(CheckKind.TABLE, "SELECT v FROM t", "7")), Map.of(), false).join();
            assertEquals(RoutineTests.Status.PASSED, passed.status());
            var failed = RoutineTests.run(s, test("SELECT sum(v) AS totale FROM t",
                    new Check(CheckKind.VALUE, "totale", "8")), Map.of(), false).join();
            assertEquals(RoutineTests.Status.FAILED, failed.status());
            assertEquals("7", failed.failures().getFirst().actual());
            var error = RoutineTests.run(s, test("SELECT * FROM assente",
                    new Check(CheckKind.ERROR, "", "assente")), Map.of(), false).join();
            assertEquals(RoutineTests.Status.PASSED, error.status());
            var left = RoutineTests.run(s, new Case("vuota", "", "", "", "SELECT count(*) AS n FROM t", "", Map.of(),
                    List.of(), List.of(new Check(CheckKind.VALUE, "n", "0"))), Map.of(), false).join();
            assertEquals(RoutineTests.Status.PASSED, left.status());
        }
    }

    @Test
    void inProduzioneSenzaSceltaEConUnCommitNonParte(@TempDir Path dir) throws Exception {
        try (var s = open(dir, Environment.PROD)) {
            var refused = RoutineTests.run(s, test("SELECT 1"), Map.of(), false).join();
            assertEquals(RoutineTests.Refusal.PRODUCTION, refused.refusal());
            assertEquals(RoutineTests.Refusal.TRANSACTION,
                    RoutineTests.run(s, test("COMMIT"), Map.of(), true).join().refusal());
        }
    }
}
