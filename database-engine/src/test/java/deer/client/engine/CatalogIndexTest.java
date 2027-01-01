package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CatalogIndexTest {
    private static CatalogIndex.Snapshot snapshot() {
        MetaNode node = new MetaNode(MetaKind.TABLE, "clienti", null, "public", null, null, "", false);
        ColumnDef column = new ColumnDef("codice_cliente", "text", 12, 0, 0, true, "'segreto'", false,
                "commento riservato", 1, false, "");
        TableInfo table = new TableInfo(node, List.of(column), List.of(), List.of(), List.of(), "riservato");
        return new CatalogIndex.Snapshot(5, true,
                List.of(new CatalogIndex.Schema(null, "public", "1", List.of(table), List.of())));
    }

    @Test
    void siRileggeSoloConLaStessaImpronta(@TempDir Path dir) throws Exception {
        CatalogIndex index = new CatalogIndex(dir);
        index.save("a", "utente1", snapshot(), 1 << 20);
        assertEquals("codice_cliente", index.load("a", "utente1").orElseThrow().schemas().getFirst().tables()
                .getFirst().columns().getFirst().name());
        assertTrue(index.load("a", "utente2").isEmpty());
        assertFalse(Files.exists(dir.resolve("a.idx")));
    }

    @Test
    void unFileRovinatoSiButta(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("a.idx"), "non è un indice");
        assertTrue(new CatalogIndex(dir).load("a", "x").isEmpty());
        assertFalse(Files.exists(dir.resolve("a.idx")));
    }

    @Test
    void nonContieneValoriNeCommenti(@TempDir Path dir) throws Exception {
        new CatalogIndex(dir).save("a", "x", snapshot(), 1 << 20);
        try (var in = new GZIPInputStream(Files.newInputStream(dir.resolve("a.idx")))) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertFalse(text.contains("segreto"));
            assertFalse(text.contains("riservato"));
        }
    }

    @Test
    void oltreLoSpazioSiDiceIncompleto(@TempDir Path dir) throws Exception {
        assertFalse(new CatalogIndex(dir).save("a", "x", snapshot(), 1).complete());
    }
}
