package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionOptions;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Una tabella o vista cercata per nome ha il tipo del catalogo, su un SQLite vero. */
class VistaPerNomeTest {
    @Test
    void ilTipoEQuelloDelCatalogoENonQuelloChiesto(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        try (DatabaseSession s = factory.open(TransazioniSmartTest.sqlite(dir.resolve("v.db"), true,
                ConnectionOptions.DEFAULTS), null)) {
            for (String sql : List.of("CREATE TABLE ordini (id INTEGER PRIMARY KEY, importo REAL)",
                    "CREATE VIEW totali AS SELECT sum(importo) AS totale FROM ordini",
                    // «_» nel modello del driver vale qualunque carattere.
                    "CREATE TABLE ordini_a (id INTEGER)", "CREATE VIEW ordinixa AS SELECT id FROM ordini")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            assertEquals(MetaKind.VIEW, find(s, "totali").table().kind());
            assertEquals(List.of("totale"), find(s, "totali").columns().stream().map(c -> c.name()).toList());
            assertEquals(MetaKind.TABLE, find(s, "ordini").table().kind());
            assertEquals(List.of("id"), find(s, "ordini").primaryKey());
            assertEquals(MetaKind.TABLE, find(s, "ordini_a").table().kind());
            assertEquals(MetaKind.VIEW, find(s, "ordinixa").table().kind());
        }
    }

    private static TableInfo find(DatabaseSession s, String name) throws Exception {
        return s.metadata().tableOrViewInfo(new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false))
                .join();
    }
}
