package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import deer.client.core.ConnectionOptions;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SensitiveScanTest {

    @Test
    void ilRisultatoNonContieneIValoriLetti(@TempDir Path dir) throws Exception {
        Path db = dir.resolve("a.db");
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + db); var st = c.createStatement()) {
            st.execute("CREATE TABLE clienti (note TEXT, foto BLOB)");
            st.execute("INSERT INTO clienti (note) VALUES ('RSSMRA80A01H501U'), ('niente')");
        }
        try (DatabaseSession session = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(TransazioniSmartTest.sqlite(db, true, ConnectionOptions.DEFAULTS), null)) {
            List<SensitiveScan.Column> out = new SensitiveScan(session)
                    .run(null, null, 100, SensitiveRules.builtIn(), t -> { }).get();
            assertFalse(out.toString().contains("RSSMRA80A01H501U"));
            assertEquals("taxCode", out.getFirst().findings().getFirst().rule());
            assertEquals(50, out.getFirst().findings().getFirst().percent());
            assertEquals(SensitiveScan.Status.UNSUPPORTED, out.get(1).status());
        }
    }
}
