package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le letture parametrizzate della griglia sulla connessione dei metadati e i predefiniti del dialetto. */
class LettureDellaGrigliaTest {

    @Test
    void unaQueryParametrizzataSiLeggeSullaConnessioneDeiMetadati(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        try (DatabaseSession s = factory.open(TransazioniSmartTest.sqlite(dir.resolve("g.db"), true,
                ConnectionOptions.DEFAULTS), null)) {
            s.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, nome TEXT, nota TEXT)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t VALUES (1, 'a', NULL), (2, 'b', 'x'), (3, 'c', 'y')", ExecutionOptions.DEFAULT)
                    .join();
            MetadataService md = s.metadata();
            ExecutionResult.Rows r = md.select(new BoundStatement("SELECT id, nome, nota FROM t WHERE id >= ? ORDER BY id",
                    List.of(2)), 1).join();
            assertEquals(1, r.rows().size());
            assertTrue(r.hasMore(), "una riga in più c'era");
            assertEquals(Arrays.asList(2, "b", "x"), r.rows().getFirst().stream()
                    .map(v -> v instanceof Number n ? (Object) n.intValue() : v).toList());
            ExecutionResult.Rows nulls = md.select(new BoundStatement("SELECT COUNT(*) FROM t WHERE nota IS ?",
                    Arrays.asList((Object) null)), 5).join();
            assertEquals(1, ((Number) nulls.rows().getFirst().getFirst()).intValue());
            CompletionException e = assertThrows(CompletionException.class, () -> md.select(
                    new BoundStatement("UPDATE t SET nome = ?", List.of("z")), 1).join());
            assertInstanceOf(IllegalArgumentException.class, e.getCause());
            assertTrue(md.enumValues(new MetaNode(MetaKind.TABLE, "t", null, null, null, null, "", false)).join()
                    .isEmpty(), "SQLite non ha tipi enumerati");
        }
    }

    @Test
    void laQueryDelleDescrizioniPredefinitaEStandard() {
        var sqlite = PluginRegistry.load().byId("sqlite").orElseThrow();
        MetaNode t = new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "", false);
        assertEquals("SELECT \"id\", \"nome\" FROM \"clienti\" WHERE \"id\" IN (?)", sqlite.lookupQuery(t,
                List.of("id"), "nome", 1));
        assertThrows(IllegalArgumentException.class, () -> sqlite.lookupQuery(t, List.of(), "nome", 1));
    }
}
