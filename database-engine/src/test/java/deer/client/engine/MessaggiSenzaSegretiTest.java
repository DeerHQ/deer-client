package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.ExplainedSQLException;
import deer.client.core.Explained;
import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Gli errori che ripetono un'istruzione non ripetono le password che contiene, e portano il motivo come
 * dato senza perdere il testo del database. Le password sono finte.
 */
class MessaggiSenzaSegretiTest {
    private static final String SECRET = "segretissima";
    private static final String FAILED_QUERY =
            "Impostazione d'avvio non riuscita (query d'avvio «SELECT * FROM manca»)";

    private static ConnectionFactory factory(Path dir) {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }

    private static ConnectionProfile sqlite(Path dir, ConnectionOptions options) {
        return new ConnectionProfile("t", "prova", "sqlite", "", 0, dir.resolve("s.db").toString(), "", "",
                Map.of(), Environment.DEV, "", false, true, false, options);
    }

    /** Il messaggio e quelli di tutte le cause, come finirebbero in un log. */
    private static String chain(Throwable error) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = error; t != null; t = t.getCause()) {
            all.append(t.getMessage()).append('\n');
        }
        return all.toString();
    }

    private static DatabaseException startupFailure(Path dir, String... queries) {
        ConnectionOptions options = ConnectionOptions.DEFAULTS.withStartup(List.of(queries), "", "");
        return assertThrows(DatabaseException.class, () -> factory(dir).open(sqlite(dir, options), null));
    }

    @Test
    void unaQueryDAvvioConUnaPasswordNonRipeteNeLaQueryNeIlTestoDelServer(@TempDir Path dir) throws Exception {
        // SQLite cita il valore da solo, senza la parola «password» davanti e senza apici nella query:
        // la maschera dei letterali non lo vedrebbe.
        String echoed = "SELECT password segretissima segretissima";
        try (DatabaseSession s = factory(dir).open(sqlite(dir, ConnectionOptions.DEFAULTS), null)) {
            CompletionException server = assertThrows(CompletionException.class,
                    () -> s.execute(echoed, ExecutionOptions.DEFAULT).join());
            assertTrue(server.getCause().getMessage().contains("near \"" + SECRET + "\""),
                    server.getCause().getMessage());
        }
        for (String query : List.of(echoed, "SELECT * FROM manca WHERE password = '" + SECRET + "'",
                "ALTER USER u IDENTIFIED BY " + SECRET, "SET PASSWORD \"" + SECRET + "\"")) {
            DatabaseException e = startupFailure(dir, "SELECT 1", query);
            assertInstanceOf(Explained.class, e);
            assertFalse(chain(e).contains(SECRET), chain(e));
            assertTrue(e.getMessage().startsWith("Impostazione d'avvio non riuscita (query d'avvio n. 2): il testo"),
                    e.getMessage());
            assertTrue(e.getMessage().endsWith("(SQLState -, codice 1)"), e.getMessage());
            assertEquals(1, e.vendorCode(), "il codice del server resta");
            assertNull(e.getCause(), "la causa ripeterebbe l'istruzione");
        }
    }

    @Test
    void dopoUnaQueryConUnaPasswordIlTestoDelServerNonSiMostra(@TempDir Path dir) {
        DatabaseException e = startupFailure(dir, "SELECT 'x' AS token", "SELECT * FROM manca");
        assertTrue(e.getMessage().startsWith(FAILED_QUERY), e.getMessage());
        assertFalse(e.getMessage().contains("no such table"), e.getMessage());
    }

    @Test
    void senzaPasswordLErroreDiUnaQueryDAvvioRestaComEra(@TempDir Path dir) {
        DatabaseException e = startupFailure(dir, "SELECT * FROM manca");
        assertTrue(e.getMessage().startsWith(FAILED_QUERY), e.getMessage());
        assertTrue(e.getMessage().contains("no such table: manca"), "il testo del database resta: " + e.getMessage());
        assertInstanceOf(java.sql.SQLException.class, e.getCause());
    }

    @Test
    void unaModificaRifiutataNonRipeteUnaPassword(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = factory(dir).open(sqlite(dir, ConnectionOptions.DEFAULTS), null)) {
            s.execute("CREATE TABLE u (id INTEGER PRIMARY KEY, password TEXT)", ExecutionOptions.DEFAULT).join();
            var update = new BoundStatement("UPDATE u SET password = '" + SECRET + "' WHERE id = 1", List.of());
            CompletionException e = assertThrows(CompletionException.class,
                    () -> s.apply(List.of(update), ExecutionOptions.DEFAULT.confirm()).join());
            assertInstanceOf(Explained.class, e.getCause());
            assertFalse(e.getCause().getMessage().contains(SECRET), e.getCause().getMessage());
            assertTrue(e.getCause().getMessage().startsWith("La modifica n. 1 ha toccato 0 righe"),
                    e.getCause().getMessage());
        }
    }

    @Test
    void ilConfrontoNonRipeteUnaQueryRifiutataCheNominaUnSegreto(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = factory(dir).open(sqlite(dir, ConnectionOptions.DEFAULTS), null)) {
            var source = new DataCompare.Source(s, "ALTER USER u IDENTIFIED BY " + SECRET);
            CompletionException e = assertThrows(CompletionException.class,
                    () -> new DataCompare().run(source, source, List.of("id")).join());
            assertEquals("Il confronto dei dati accetta solo letture: •••", e.getCause().getMessage());
        }
    }

    @Test
    void unRifiutoDelClientRestaTaleAncheDietroUnaSqlException() {
        var refused = new ExplainedSQLException(Explanation.of(EngineProblem.NO_PLAN_ROWS));
        DatabaseException e = DatabaseException.of(refused);
        assertEquals(Optional.of(refused.explanation()), Explanation.find(e));
        assertEquals("Il piano di esecuzione non ha restituito righe", e.getMessage());
        DatabaseException server = DatabaseException.of(
                new java.sql.SQLException("syntax error", "42000", 7, refused));
        assertTrue(Explanation.find(server).isEmpty(), "il messaggio del server resta il suo");
        assertEquals("syntax error", server.getMessage());
        assertEquals("42000", server.sqlState());
        assertEquals(7, server.vendorCode());
    }
}
