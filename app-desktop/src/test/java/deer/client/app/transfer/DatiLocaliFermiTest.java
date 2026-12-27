package deer.client.app.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.FileFermo;
import deer.client.app.save.WriteBehind;
import deer.client.connections.ConnectionStore;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import javafx.scene.control.MenuItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Menu della connessione, file di dati e query federate con {@code local-data.json} fermo. */
class DatiLocaliFermiTest {
    private static final Duration LIMIT = Duration.ofSeconds(30);

    @TempDir
    Path dir;

    private final WriteBehind writes = new WriteBehind();

    private static ConnectionProfile profile(String id) {
        return new ConnectionProfile(id, "Federata", "duckdb", "", 0, "federata.db", "", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    private static List<MenuItem> voices() {
        return List.of(new MenuItem(), new MenuItem(), new MenuItem(), new MenuItem());
    }

    private static List<Boolean> visible(List<MenuItem> items) {
        return items.stream().map(MenuItem::isVisible).toList();
    }

    @Test
    void ilMenuSiCompletaQuandoIlFileArrivaELeLettureNonSiAccumulano() throws Exception {
        Path file = dir.resolve("local-data.json");
        Files.writeString(file, "{\"dataFiles\":[{\"profileId\":\"f\",\"files\":[],\"folder\":\"\"}]}");
        try (FileFermo fermo = new FileFermo(writes, file)) {
            List<MenuItem> items = voices();
            assertTimeoutPreemptively(LIMIT, () -> DataMenu.complete(items, writes, file, "f", Runnable::run));
            assertEquals(List.of(false, false, false, false), visible(items), "il menu non aspetta il file");
            var first = LocalDataStore.loading(writes, file);
            assertTrue(first == LocalDataStore.loading(writes, file), "un secondo clic destro non rilegge");
            assertFalse(first.isDone());
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT));
            assertEquals(List.of(false, false, true, true), visible(items), "il menu si completa da solo");
        }
        assertTrue(LocalDataStore.known(file).isPresent());
    }

    @Test
    void laQueryFederataSiCreaInCodaEUnaLetturaDopoLaVede() throws Exception {
        Path file = dir.resolve("local-data.json");
        ConnectionStore connections = new ConnectionStore(dir);
        try (FileFermo fermo = new FileFermo(writes, file)) {
            var made = LocalDataStore.changing(writes, file, () -> {
                LocalDataStore.addFederation(connections, file, profile("q"), List.of("a", "b"));
                return null;
            });
            var read = LocalDataStore.loading(writes, file);
            assertFalse(made.isDone() || read.isDone(), "chi chiede non aspetta il file");
            assertTrue(connections.byId("q").isEmpty());
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT), "la chiusura dell'app aspetta la creazione");
            assertEquals(List.of("a", "b"), read.join().federation("q").orElseThrow().sources());
        }
        List<MenuItem> items = voices();
        DataMenu.show(items, LocalDataStore.known(file).orElseThrow(), "q");
        assertEquals(List.of(true, true, false, true), visible(items));
        assertTrue(connections.byId("q").isPresent());
    }

    @Test
    void seLaFederataNonSiRicordaNonRestaLaConnessione() throws Exception {
        // Un file al posto della cartella: la scrittura non riesce.
        Path file = Files.writeString(dir.resolve("occupata"), "").resolve("local-data.json");
        ConnectionStore connections = new ConnectionStore(dir);
        assertThrows(IOException.class,
                () -> LocalDataStore.addFederation(connections, file, profile("q"), List.of("a", "b")));
        assertTrue(connections.byId("q").isEmpty());
        ConnectionStore again = new ConnectionStore(dir);
        again.load();
        assertTrue(again.byId("q").isEmpty());
    }

    @Test
    void unFileCheNonSiLeggeRestaComEraENonRestaLaConnessione() throws Exception {
        Path file = dir.resolve("local-data.json");
        String broken = "{\"federations\":[{\"profileId\":\"vecchia\"";
        Files.writeString(file, broken);
        ConnectionStore connections = new ConnectionStore(dir);
        assertThrows(IOException.class,
                () -> LocalDataStore.addFederation(connections, file, profile("q"), List.of("a", "b")));
        assertEquals(broken, Files.readString(file));
        ConnectionStore again = new ConnectionStore(dir);
        again.load();
        assertTrue(again.byId("q").isEmpty());
        assertTrue(LocalDataStore.load(file).federations().isEmpty(), "per i menu vale vuoto");
    }

    @Test
    void seIFileDiDatiNonSiRicordanoNonRestaIlDatabase() throws Exception {
        Path file = Files.writeString(dir.resolve("local-data.json"), "{\"dataFiles\":[");
        Path database = Files.writeString(dir.resolve("q.db"), "righe");
        Path wal = Files.writeString(dir.resolve("q.db.wal"), "registro");
        ConnectionStore connections = new ConnectionStore(dir);
        assertThrows(CompletionException.class, () -> DataFilesDialog.register(writes, connections, file,
                profile("q"), s -> s, database));
        assertTrue(connections.byId("q").isEmpty());
        assertFalse(Files.exists(database), "il database orfano si cancella");
        assertFalse(Files.exists(wal));
    }

    @Test
    void seLaConnessioneNonSiToglieIlDatabaseResta() throws Exception {
        Path file = dir.resolve("local-data.json");
        Path database = Files.writeString(dir.resolve("q.db"), "righe");
        ConnectionStore connections = new ConnectionStore(dir);
        // Dopo il salvataggio del profilo, connections.json diventa una cartella piena: toglierlo non riesce.
        assertThrows(CompletionException.class, () -> DataFilesDialog.register(writes, connections, file,
                profile("q"), s -> {
                    try {
                        Path saved = dir.resolve("connections.json");
                        Files.delete(saved);
                        Files.writeString(Files.createDirectory(saved).resolve("occupata"), "");
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    throw new IllegalStateException("non si ricorda");
                }, database));
        assertTrue(connections.byId("q").isPresent());
        assertTrue(Files.exists(database), "alla connessione rimasta il database serve");
    }

    @Test
    void rileggereImportareECopieLocaliNonAspettanoIlFile() throws Exception {
        Path file = dir.resolve("local-data.json");
        Files.writeString(file, "{\"dataFiles\":[{\"profileId\":\"f\",\"files\":[],\"folder\":\"\"}]}");
        List<LocalDataStore> got = new ArrayList<>();
        List<Throwable> errors = new ArrayList<>();
        try (FileFermo fermo = new FileFermo(writes, file)) {
            assertTimeoutPreemptively(LIMIT,
                    () -> DataMenu.withStore(writes, file, Runnable::run, got::add, errors::add));
            assertTrue(got.isEmpty(), "l'azione parte dopo la lettura");
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT));
        }
        assertTrue(errors.isEmpty());
        assertEquals(1, got.size(), "una volta sola");
        assertTrue(got.getFirst().dataFiles("f").isPresent());
    }

    @Test
    void lElencoDellaCartellaNonSiFaSulThreadDiChiLoChiede() throws Exception {
        Files.writeString(dir.resolve("dati.csv"), "a\n1\n");
        List<Runnable> waiting = new ArrayList<>();
        var listed = DataFilesDialog.listing(dir, waiting::add);
        assertFalse(listed.isDone());
        waiting.forEach(Runnable::run);
        assertEquals(List.of(dir.resolve("dati.csv")), listed.join());
    }
}
