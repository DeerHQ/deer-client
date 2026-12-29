package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.widgets.ErNote;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I file del navigator e dei diagrammi: segnalibri, filtri e disposizioni salvate. */
class StoresTest {
    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, "public", null, null, "", false);
    }

    @Test
    void iSegnalibriSiSalvanoSenzaDoppioniESiRileggono(@TempDir Path dir) throws Exception {
        Path file = dir.resolve(NavigatorStore.FILE_NAME);
        NavigatorStore store = new NavigatorStore(file);
        store.addBookmark("p1", table("clienti"));
        store.addBookmark("p1", new MetaNode(MetaKind.TABLE, "clienti", null, "public", null, null, "commento",
                false));
        store.addBookmark("p2", table("ordini"));
        assertEquals(2, store.bookmarks().size());
        NavigatorStore again = new NavigatorStore(file);
        assertTrue(again.isBookmarked("p1", table("clienti")));
        assertFalse(again.isBookmarked("p2", table("clienti")));
        again.removeBookmark("p1", table("clienti"));
        assertEquals(List.of("ordini"), new NavigatorStore(file).bookmarks().stream().map(b -> b.node().name())
                .toList());
        assertFalse(Files.readString(file).contains("password"));
    }

    @Test
    void iSegnalibriDiTriggerOmonimiConservanoLeTabelle(@TempDir Path dir) throws Exception {
        Path file = dir.resolve(NavigatorStore.FILE_NAME);
        NavigatorStore store = new NavigatorStore(file);
        MetaNode first = new MetaNode(MetaKind.TRIGGER, "verifica", null, "test_b", null, null, "prima", true);
        MetaNode second = new MetaNode(MetaKind.TRIGGER, "verifica", null, "test_b", null, null, "seconda", true);
        store.addBookmark("p1", first);
        store.addBookmark("p1", second);

        NavigatorStore read = new NavigatorStore(file);
        assertEquals(List.of("prima", "seconda"), read.bookmarks().stream().map(b -> b.node().table()).toList());
        assertTrue(read.isBookmarked("p1", first));
        read.removeBookmark("p1", first);
        assertFalse(read.isBookmarked("p1", first));
        assertTrue(read.isBookmarked("p1", second));
    }

    @Test
    void iFiltriSonoPerProfiloEUnoVuotoSiToglie(@TempDir Path dir) throws Exception {
        Path file = dir.resolve(NavigatorStore.FILE_NAME);
        NavigatorStore store = new NavigatorStore(file);
        ConnectionFilter f = new ConnectionFilter("vend*", "", "", "tmp_*");
        store.setFilter("p1", f);
        assertEquals(f, new NavigatorStore(file).filter("p1"));
        assertEquals(ConnectionFilter.NONE, new NavigatorStore(file).filter("p2"));
        store.setFilter("p1", ConnectionFilter.NONE);
        assertTrue(new NavigatorStore(file).filter("p1").isEmpty());
        store.addBookmark("p1", table("t"));
        store.setFilter("p1", f);
        store.forgetProfile("p1");
        NavigatorStore last = new NavigatorStore(file);
        assertTrue(last.bookmarks().isEmpty());
        assertTrue(last.filter("p1").isEmpty());
    }

    @Test
    void unFileIllegibileValeComeVuoto(@TempDir Path dir) throws Exception {
        Path file = dir.resolve(NavigatorStore.FILE_NAME);
        Files.writeString(file, "{ non è json");
        assertTrue(new NavigatorStore(file).bookmarks().isEmpty());
        Path er = dir.resolve(ErLayoutStore.FILE_NAME);
        Files.writeString(er, "[");
        assertTrue(new ErLayoutStore(er).layout("x").isEmpty());
    }

    @Test
    void laDisposizioneErSiSalvaPerSchemaESiRipristina(@TempDir Path dir) throws Exception {
        Path file = dir.resolve(ErLayoutStore.FILE_NAME);
        ErLayoutStore store = new ErLayoutStore(file);
        String key = ErLayoutStore.key("p1", null, "vendite");
        assertEquals("p1||vendite", key);
        ErLayoutStore.Layout layout = new ErLayoutStore.Layout(Map.of("vendite.ordini",
                new ErLayoutStore.Point(120, 40.5)), List.of(new ErNote("n1", "Da rivedere\nentro marzo", 10, 20)));
        store.save(key, layout);
        ErLayoutStore.Layout read = new ErLayoutStore(file).layout(key).orElseThrow();
        assertEquals(layout, read);
        assertTrue(new ErLayoutStore(file).layout(ErLayoutStore.key("p1", null, "altro")).isEmpty());
        store.reset(key);
        assertTrue(new ErLayoutStore(file).layout(key).isEmpty());
    }

    @Test
    void lApreturaCondivideLoStessoFile(@TempDir Path dir) {
        assertTrue(NavigatorStore.open(dir) == NavigatorStore.open(dir));
        assertTrue(ErLayoutStore.open(dir) == ErLayoutStore.open(dir.resolve(".")));
    }
}
