package deer.client.driver.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code :memory:}: tutte le connessioni dello stesso profilo vedono lo stesso database. */
class SqliteInMemoriaTest {
    private static ConnectionProfile profile(String id, boolean readOnly) {
        return new ConnectionProfile(id, "prova", "sqlite", "", 0, ":memory:", "", "", Map.of(),
                Environment.DEV, "", readOnly, true, false);
    }

    private static List<String> tables(DatabaseSession s) throws Exception {
        return rows(s, "SELECT name FROM sqlite_master").stream().map(List::getFirst).toList();
    }

    private static List<List<String>> rows(DatabaseSession s, String sql) throws Exception {
        return s.metadata().query(sql, 10).join().rows();
    }

    @Test
    void leConnessioniDelloStessoProfiloVedonoLoStessoDatabase(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir));
        try (var editor = factory.open(profile("uno", false), null);
                var altro = factory.open(profile("due", false), null)) {
            editor.execute("CREATE TABLE note (id INTEGER PRIMARY KEY, testo TEXT)", ExecutionOptions.DEFAULT).join();
            // Una connessione in più, come quella di un'attività: scrive e si chiude.
            try (var attivita = factory.open(profile("uno", false), null)) {
                attivita.execute("INSERT INTO note VALUES (1, 'a')", ExecutionOptions.DEFAULT).join();
            }
            assertEquals(List.of("note"), tables(editor));
            assertEquals(List.of(List.of("1", "a")), rows(editor, "SELECT id, testo FROM note"));
            assertEquals(List.of(), tables(altro), "un altro profilo ha un database suo");
        }
        try (var riaperta = factory.open(profile("uno", false), null)) {
            assertEquals(List.of(), tables(riaperta), "chiuse tutte le connessioni il database sparisce");
        }
    }

    @Test
    void inSolaLetturaSiApre(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir));
        try (var s = factory.open(profile("tre", true), null)) {
            assertEquals(List.of(), tables(s));
        }
    }
}
