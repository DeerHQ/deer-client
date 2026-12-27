package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.save.FileFermo;
import deer.client.app.save.WriteBehind;
import deer.client.app.widgets.ErNote;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Diagramma ER e chiavi virtuali con i loro file fermi. */
class DisposizioneEChiaviFermeTest {
    private static final Duration LIMIT = Duration.ofSeconds(30);

    @TempDir
    Path dir;

    private final WriteBehind writes = new WriteBehind();

    private static ErLayoutStore.Layout at(double x) {
        return new ErLayoutStore.Layout(Map.of("main.ordini", new ErLayoutStore.Point(x, 0)),
                List.of(new ErNote("n", "nota", x, 0)));
    }

    @Test
    void leTabelleTrascinateInFrettaValgonoSubitoEIlFileHaLUltima() throws Exception {
        Path file = dir.resolve(ErLayoutStore.FILE_NAME);
        try (FileFermo fermo = new FileFermo(writes, file)) {
            var loading = ErLayoutStore.loading(writes, dir);
            assertFalse(loading.isDone(), "il diagramma non aspetta il file sul suo thread");
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT));
        }
        ErLayoutStore store = ErLayoutStore.open(dir);
        try (FileFermo fermo = new FileFermo(writes, file)) {
            var first = store.saveLater(writes, "d", at(1));
            for (int x = 2; x <= 50; x++) {
                assertTrue(store.saveLater(writes, "d", at(x)) == first, "gli spostamenti in attesa si uniscono");
            }
            assertFalse(first.isDone());
            assertTimeoutPreemptively(LIMIT, () -> assertEquals(at(50), store.layout("d").orElseThrow()));
            assertFalse(Files.exists(file));
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT), "la chiusura dell'app aspetta la disposizione");
        }
        assertEquals(at(50), new ErLayoutStore(file).layout("d").orElseThrow());
    }

    @Test
    void leChiaviVirtualiValgonoSubitoInMemoriaEIlFileHaLUltimoStato() throws Exception {
        Path file = dir.resolve(VirtualKeyStore.FILE_NAME);
        VirtualKey client = new VirtualKey("", "ordini", List.of("cliente_id"), "", "clienti", List.of("id"));
        VirtualKey agent = new VirtualKey("", "ordini", List.of("agente_id"), "", "agenti", List.of("id"));
        try (FileFermo fermo = new FileFermo(writes, file)) {
            var loading = VirtualKeyFiles.loading(writes, dir);
            assertFalse(loading.isDone(), "chi chiede non aspetta il file");
            assertTrue(VirtualKeyStore.loaded(dir).isEmpty());
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT));
        }
        VirtualKeyStore store = VirtualKeyStore.loaded(dir).orElseThrow();
        assertTrue(VirtualKeyFiles.loading(writes, dir).isDone(), "già letto: non torna in coda");
        String dictionary = VirtualKeyStore.dictionaryKey("", "ordini", List.of("cliente_id"));
        try (FileFermo fermo = new FileFermo(writes, store.file())) {
            store.addInMemory("p", client);
            var first = VirtualKeyFiles.save(writes, store);
            store.addInMemory("p", agent);
            var second = VirtualKeyFiles.save(writes, store);
            store.removeInMemory("p", client);
            store.setDictionaryInMemory("p", dictionary, new VirtualKeyStore.Dictionary(true, "nome", false));
            var third = VirtualKeyFiles.save(writes, store);
            assertFalse(first.isDone() || second.isDone() || third.isDone(), "chi chiede non aspetta il file");
            assertTimeoutPreemptively(LIMIT, () -> {
                assertEquals(List.of(agent), store.keys("p"));
                assertEquals("nome", store.dictionary("p", dictionary).orElseThrow().column());
            });
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT));
        }
        VirtualKeyStore again = new VirtualKeyStore(file);
        assertEquals(List.of(agent), again.keys("p"));
        assertEquals("nome", again.dictionary("p", dictionary).orElseThrow().column());
    }

    @Test
    void leScrittureUniteDelleChiaviSiSeguonoUnaVoltaSola() throws Exception {
        VirtualKeyStore store = VirtualKeyStore.open(dir);
        try (FileFermo fermo = new FileFermo(writes, store.file())) {
            assertTrue(VirtualKeyFiles.saveToReport(writes, store).isPresent());
            for (int i = 0; i < 3; i++) {
                assertTrue(VirtualKeyFiles.saveToReport(writes, store).isEmpty(), "un solo avviso per scrittura");
            }
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT));
        }
        assertTrue(VirtualKeyFiles.saveToReport(writes, store).isPresent(), "una scrittura nuova si segue");
        assertTrue(writes.drain(LIMIT));
    }
}
