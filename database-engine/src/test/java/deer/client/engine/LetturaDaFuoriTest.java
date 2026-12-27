package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionOptions;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link MetadataService#readOnlyQuery}: un'istruzione che arriva da un agente
 * esterno e che scrive, sfuggita alla classificazione del testo, non lascia
 * traccia. Su SQLite la sola lettura non si cambia a connessione aperta:
 * qui conta il rollback.
 */
class LetturaDaFuoriTest {

    private static long count(DatabaseSession s) {
        var rows = ((ExecutionResult.Rows) s.execute("SELECT COUNT(*) FROM t", ExecutionOptions.DEFAULT).join()).rows();
        return ((Number) rows.getFirst().getFirst()).longValue();
    }

    @Test
    void unaScritturaConRighePassaPerLetturaMaNonResta(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        try (var s = factory.open(TransazioniSmartTest.sqlite(dir.resolve("t.db"), true, ConnectionOptions.DEFAULTS),
                null)) {
            s.execute("CREATE TABLE t (x INTEGER)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t VALUES (1), (2)", ExecutionOptions.DEFAULT).join();
            // DELETE … RETURNING restituisce righe come una query: executeQuery lo accetta.
            var read = s.metadata().readOnlyQuery("DELETE FROM t RETURNING x", 10).join();
            assertEquals(2, read.rows().size());
            assertEquals(2, count(s), "il rollback toglie la cancellazione");
            // La connessione dei metadati torna in auto-commit per lock e statistiche.
            assertEquals(1, s.metadata().query("SELECT 1", 1).join().rows().size());
        }
    }
}
