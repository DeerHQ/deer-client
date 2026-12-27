package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * BLOB e CLOB letti su richiesta: con {@link ExecutionOptions#lazyLobs()}
 * la pagina porta solo la dimensione dei LOB grandi, e il contenuto si rilegge
 * dalla riga, per chiave. Su H2, che dà localizzatori veri.
 */
class LobSuRichiestaTest {
    private static final ExecutionOptions LAZY = new ExecutionOptions(100, 2, false).withLazyLobs(true);

    private static ConnectionFactory factory(Path dir) {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }

    private static DatabaseSession open(Path dir) throws Exception {
        DatabaseSession s = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null);
        s.execute("CREATE TABLE doc (id INTEGER PRIMARY KEY, nota CLOB, allegato BLOB)", ExecutionOptions.DEFAULT)
                .join();
        s.execute("INSERT INTO doc VALUES (1, 'breve', X'0102')", ExecutionOptions.DEFAULT).join();
        s.execute("INSERT INTO doc VALUES (2, REPEAT('a', 100000), STRINGTOUTF8(REPEAT('b', 200000)))",
                ExecutionOptions.DEFAULT).join();
        s.execute("INSERT INTO doc VALUES (3, NULL, NULL)", ExecutionOptions.DEFAULT).join();
        s.execute("INSERT INTO doc VALUES (4, REPEAT('c', 5000), STRINGTOUTF8(REPEAT('d', 5000)))",
                ExecutionOptions.DEFAULT).join();
        return s;
    }

    @Test
    void unLobGrandeArrivaComeSegnapostoConLaDimensione(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            var page = (ExecutionResult.Rows) s.execute("SELECT id, nota, allegato FROM doc ORDER BY id", LAZY).join();
            assertEquals(2, page.rows().size());
            // Corto: intero, come sempre. La griglia lo mostra e lo modifica come prima.
            assertEquals("breve", page.rows().get(0).get(1));
            var small = assertInstanceOf(ValueFormatter.Binary.class, page.rows().get(0).get(2));
            assertEquals(2, small.length());
            assertEquals(2, small.head().length);
            // Grande: solo la dimensione.
            var text = assertInstanceOf(ValueFormatter.Lob.class, page.rows().get(1).get(1));
            assertFalse(text.binary());
            assertEquals(100_000, text.length());
            var bytes = assertInstanceOf(ValueFormatter.Lob.class, page.rows().get(1).get(2));
            assertTrue(bytes.binary());
            assertEquals(200_000, bytes.length());
            // Le pagine successive leggono allo stesso modo della prima.
            assertTrue(page.hasMore());
            var next = s.fetchMore(2).join();
            assertNull(next.rows().get(0).get(1), "NULL resta null");
            assertNull(next.rows().get(0).get(2), "NULL resta null");
            assertEquals(5000, assertInstanceOf(ValueFormatter.Lob.class, next.rows().get(1).get(1)).length());
            assertEquals(5000, assertInstanceOf(ValueFormatter.Lob.class, next.rows().get(1).get(2)).length());
        }
    }

    @Test
    void anchePerChiaveUnLobGrandeArrivaComeSegnaposto(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            // La lettura con parametri delle pagine per chiave della scheda Dati.
            var query = new BoundStatement("SELECT id, nota, allegato FROM doc WHERE id > ? ORDER BY id", List.of(1));
            var lazy = s.query(query, 1, 0, true).join();
            assertEquals(100_000, assertInstanceOf(ValueFormatter.Lob.class, lazy.rows().getFirst().get(1)).length());
            assertEquals(200_000, assertInstanceOf(ValueFormatter.Lob.class, lazy.rows().getFirst().get(2)).length());
            var eager = s.query(query, 1).join();
            assertInstanceOf(String.class, eager.rows().getFirst().get(1));
            assertInstanceOf(ValueFormatter.Binary.class, eager.rows().getFirst().get(2));
        }
    }

    @Test
    void senzaChiederloILobSiLeggonoSubitoComePrima(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            var page = (ExecutionResult.Rows) s.execute("SELECT id, nota, allegato FROM doc ORDER BY id",
                    new ExecutionOptions(100, 10, false)).join();
            String text = assertInstanceOf(String.class, page.rows().get(1).get(1));
            assertEquals(ValueFormatter.LOB_PREVIEW + 1, text.length(), "l'anteprima e i puntini");
            var bytes = assertInstanceOf(ValueFormatter.Binary.class, page.rows().get(1).get(2));
            assertEquals(ValueFormatter.LOB_PREVIEW, bytes.head().length);
            assertEquals(200_000, bytes.length());
        }
    }

    @Test
    void ilContenutoSiRileggePerChiave(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            var info = s.metadata().tableInfo(new MetaNode(MetaKind.TABLE, "DOC", null, "PUBLIC", null, null, "",
                    false)).join();
            DataEditor editor = new DataEditor(s.plugin(), info);
            BoundStatement query = editor.valueQuery("ALLEGATO", Map.of("ID", 4));
            assertEquals(List.of(4), query.params());
            var read = s.metadata().select(query, 1).join();
            var bytes = assertInstanceOf(ValueFormatter.Binary.class, read.rows().getFirst().getFirst());
            assertEquals(5000, bytes.head().length);
            assertEquals('d', bytes.head()[4999]);
            var note = s.metadata().select(editor.valueQuery("NOTA", Map.of("ID", 4)), 1).join();
            assertEquals("c".repeat(5000), note.rows().getFirst().getFirst());
            assertThrows(DatabaseException.class, () -> editor.valueQuery("NON_ESISTE", Map.of("ID", 4)));
            assertThrows(DatabaseException.class, () -> editor.valueQuery("NOTA", Map.of()));
        }
    }

    /** Per disegnare un'immagine o un PDF serve il valore intero; degli altri basta l'inizio. */
    @Test
    void unBinarioDaDisegnareSiRileggeIntero(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            var info = s.metadata().tableInfo(new MetaNode(MetaKind.TABLE, "DOC", null, "PUBLIC", null, null, "",
                    false)).join();
            BoundStatement query = new DataEditor(s.plugin(), info).valueQuery("ALLEGATO", Map.of("ID", 2));
            assertEquals(200_000, head(s, query, 200_000, true));
            assertEquals(ValueFormatter.LOB_PREVIEW, head(s, query, 199_999, true), "oltre il limite");
            assertEquals(ValueFormatter.LOB_PREVIEW, head(s, query, 200_000, false), "non si disegna");
        }
    }

    private static int head(DatabaseSession s, BoundStatement query, int limit, boolean wanted)
            throws DatabaseException {
        var read = s.metadata().selectBinary(query, limit, start -> {
            assertEquals(ValueFormatter.LOB_PREVIEW, start.length);
            return wanted;
        }).join();
        var bytes = assertInstanceOf(ValueFormatter.Binary.class, read.rows().getFirst().getFirst());
        assertEquals(200_000, bytes.length());
        return bytes.head().length;
    }

    @Test
    void unLobNonLettoNonEntraInUnaModifica(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            var info = s.metadata().tableInfo(new MetaNode(MetaKind.TABLE, "DOC", null, "PUBLIC", null, null, "",
                    false)).join();
            DataEditor editor = new DataEditor(s.plugin(), info);
            var change = new RowChange.Update(Map.of("ID", 2), Map.of("NOTA", new ValueFormatter.Lob(false, 100_000)));
            assertThrows(DatabaseException.class, () -> editor.statement(change));
        }
    }
}
