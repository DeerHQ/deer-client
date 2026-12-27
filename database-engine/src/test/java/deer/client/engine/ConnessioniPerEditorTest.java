package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Una connessione per editor (ADR 0007): due sessioni aperte sullo stesso
 * profilo hanno ognuna la sua transazione, e chiuderne una non tocca l'altra.
 */
class ConnessioniPerEditorTest {

    private static long count(DatabaseSession s, String sql) {
        var r = (deer.client.db.ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return ((Number) r.rows().getFirst().getFirst()).longValue();
    }

    @Test
    void dueSessioniDelloStessoProfiloHannoTransazioniSeparate(@TempDir Path dir) {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        ConnectionProfile profile = TransazioniSmartTest.h2(dir, false,
                ConnectionOptions.DEFAULTS.withEditorConnection(ConnectionOptions.EditorConnection.PER_EDITOR));
        assertEquals(ConnectionOptions.EditorConnection.PER_EDITOR, profile.options().editorConnection());
        try (var second = factory.open(profile, null, null)) {
            var first = factory.open(profile, null, null);
            first.execute("CREATE TABLE t (id INT)", ExecutionOptions.DEFAULT).join();
            first.commit().join();
            first.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).join();
            assertTrue(first.transactionPending());
            assertFalse(second.transactionPending(), "la transazione del primo editor non è del secondo");
            assertEquals(0, count(second, "SELECT COUNT(*) FROM t"), "il secondo non vede ciò che non è confermato");
            second.execute("INSERT INTO t VALUES (2)", ExecutionOptions.DEFAULT).join();
            second.rollback().join();
            assertFalse(second.transactionPending());
            assertTrue(first.transactionPending(), "il rollback del secondo non tocca il primo");
            first.commit().join();
            assertEquals(1, count(second, "SELECT COUNT(*) FROM t"));
            first.close();
            assertEquals(1, count(second, "SELECT COUNT(*) FROM t"), "chiuso il primo, il secondo resta aperto");
        } catch (deer.client.db.DatabaseException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void leOpzioniScritteSenzaLeNuoveSceltePrendonoIPredefiniti() {
        var o = new ConnectionOptions(null, null, null, null, null, null, 0, false, null, false, null, null);
        assertEquals(0, o.connectTimeoutSeconds());
        assertEquals(ConnectionOptions.EditorConnection.DEFAULT, o.editorConnection());
        assertEquals(15, o.withConnectTimeout(15).withSmartCommit(true).connectTimeoutSeconds(),
                "le copie tengono il tempo d'apertura");
    }
}
