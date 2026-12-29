package deer.client.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class ConnectionStoreTest {
    @Test
    void iProfiliSopravvivonoAlRiavvio(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir);
        store.load();
        var p = ConnectionProfile.create("Locale", "sqlite");
        store.save(p);
        store.save(p.withName("Locale rinominato"));

        var reopened = new ConnectionStore(dir);
        reopened.load();
        assertEquals(1, reopened.all().size());
        assertEquals("Locale rinominato", reopened.all().getFirst().name());
    }

    @Test
    void leggereDiNuovoIlFileNonToccaIProfiliInMemoria(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir);
        store.load();
        var mine = ConnectionProfile.create("Qui", "sqlite");
        store.save(mine);
        var elsewhere = new ConnectionStore(dir);
        elsewhere.load();
        var arrived = ConnectionProfile.create("Da un altro computer", "sqlite");
        elsewhere.save(arrived);

        var read = store.read();
        assertEquals(java.util.List.of(mine, arrived), read);
        assertEquals(java.util.List.of(mine), store.all(), "finché non si sostituiscono valgono quelli di prima");
        store.replaceUnsaved(java.util.List.of(arrived));
        assertEquals(java.util.List.of(mine, arrived), store.read(), "sostituire non scrive il file");
        store.save();
        assertEquals(java.util.List.of(arrived), store.read());
    }

    /** Una sincronizzazione scrive il file; prima che la memoria lo rilegga l'utente salva una connessione. */
    @Test
    void salvareNonCancellaLeConnessioniArrivateNelFile(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir);
        store.load();
        var kept = ConnectionProfile.create("Non toccata", "sqlite");
        var removedThere = ConnectionProfile.create("Tolta altrove", "sqlite");
        var changedHere = ConnectionProfile.create("Cambiata qui", "sqlite");
        var removedHere = ConnectionProfile.create("Tolta qui", "sqlite");
        store.importProfiles(java.util.List.of(kept, removedThere, changedHere, removedHere));
        var elsewhere = new ConnectionStore(dir);
        elsewhere.load();
        var arrived = ConnectionProfile.create("Arrivata", "sqlite");
        elsewhere.save(kept.withName("Cambiata altrove"));
        elsewhere.save(arrived);
        elsewhere.delete(removedThere.id());

        store.save(changedHere.withName("Nuova qui"));
        store.delete(removedHere.id());
        var expected = java.util.List.of("Arrivata", "Cambiata altrove", "Nuova qui");
        assertEquals(expected, names(store.read()));
        assertEquals(expected, names(store.all()));
        store.delete(arrived.id());
        assertEquals(java.util.List.of("Cambiata altrove", "Nuova qui"), names(store.read()),
                "una connessione arrivata si può togliere");
    }

    @Test
    void senzaIlFileIProfiliInMemoriaRestano(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir);
        store.save(ConnectionProfile.create("Prima", "sqlite"));
        Files.delete(store.file());
        store.save(ConnectionProfile.create("Seconda", "sqlite"));
        assertEquals(java.util.List.of("Prima", "Seconda"), names(store.read()));
    }

    @Test
    void cambiareLaMemoriaNonScriveIlFile(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir);
        var before = ConnectionProfile.create("Prima", "sqlite");
        store.save(before);
        store.keep(before.withName("Rinominata"));
        var imported = store.keepImported(java.util.List.of(before, ConnectionProfile.create("Importata", "sqlite")));
        assertNotEquals(before.id(), imported.getFirst().id(), "un'importazione non sostituisce una connessione");
        assertEquals(java.util.List.of("Importata", "Prima", "Rinominata"), names(store.all()));
        assertEquals(java.util.List.of("Prima"), names(store.read()), "il file cambia solo con save");

        store.drop(imported.getFirst().id());
        store.save();
        assertEquals(java.util.List.of("Importata", "Rinominata"), names(store.read()));
        assertEquals(store.read(), store.all());
    }

    @Test
    void neancheInMemoriaEntraUnaPasswordInChiaro(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir);
        var clean = ConnectionProfile.create("Pulita", "postgresql");
        var p = ConnectionProfile.create("Con password", "postgresql");
        var secret = new ConnectionProfile(p.id(), p.name(), p.driverId(), p.host(), p.port(), p.database(), p.user(),
                "", java.util.Map.of("password", "segreta"), p.environment(), p.folder(), p.readOnly(),
                p.autoCommit(), p.savePassword());
        assertThrows(ConnectionStore.ClearSecretException.class, () -> store.keep(secret));
        assertThrows(ConnectionStore.ClearSecretException.class,
                () -> store.keepImported(java.util.List.of(clean, secret)));
        assertEquals(java.util.List.of(), store.all());
    }

    /** Il file è una pipe che nessuno scrive: chi salva lo aspetta, chi cambia la memoria no. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void conIlFileFermoLaMemoriaSiCambiaLoStesso(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir);
        var kept = ConnectionProfile.create("Resta", "sqlite");
        var removed = ConnectionProfile.create("Tolta", "sqlite");
        store.importProfiles(java.util.List.of(kept, removed));
        Files.delete(store.file());
        assertEquals(0, new ProcessBuilder("mkfifo", store.file().toString()).inheritIO().start().waitFor());
        var saving = CompletableFuture.runAsync(() -> {
            try {
                store.save();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        // Aprire la pipe in scrittura riesce solo quando chi salva la sta leggendo.
        var pipe = Files.newOutputStream(store.file());
        try {
            var added = ConnectionProfile.create("Nuova", "sqlite");
            CompletableFuture.runAsync(() -> {
                try {
                    store.keep(added);
                    store.drop(removed.id());
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }).get(10, TimeUnit.SECONDS);
            assertFalse(saving.isDone(), "il salvataggio doveva aspettare il file");
            assertEquals(java.util.List.of("Nuova", "Resta"), names(store.all()));
        } finally {
            pipe.close();
        }
        saving.get(10, TimeUnit.SECONDS);
        assertEquals(java.util.List.of("Nuova", "Resta"), names(store.all()),
                "una modifica fatta durante la scrittura si è persa");
        store.save();
        assertEquals(java.util.List.of("Nuova", "Resta"), names(store.read()));
    }

    private static java.util.List<String> names(java.util.List<ConnectionProfile> profiles) {
        return profiles.stream().map(ConnectionProfile::name).sorted().toList();
    }

    @Test
    void chiLeggeDuranteUnaScritturaVedeSempreLElencoIntero(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir);
        var first = ConnectionProfile.create("Primo", "sqlite");
        store.save(first);
        var done = new AtomicBoolean();
        var reading = new CountDownLatch(1);
        var reader = CompletableFuture.runAsync(() -> {
            do {
                assertTrue(store.byId(first.id()).isPresent(), "byId non trova un profilo salvato");
                assertFalse(store.all().isEmpty(), "elenco vuoto");
                reading.countDown();
            } while (!done.get());
        });
        try {
            // Senza aspettare, i salvataggi possono finire prima che il lettore parta.
            assertTrue(reading.await(30, TimeUnit.SECONDS), "il lettore non è partito");
            for (int i = 0; i < 200; i++) {
                store.save(first.withName("Primo " + i));
            }
        } finally {
            done.set(true);
        }
        reader.get(30, TimeUnit.SECONDS);
    }

    @Test
    void seLaRiletturaFallisceRestaLElencoDiPrima(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir);
        store.save(ConnectionProfile.create("Uno", "sqlite"));
        var before = store.all();
        Files.writeString(dir.resolve("connections.json"), "{\"format\":1,\"connections\":[");
        assertThrows(IOException.class, store::load);
        assertEquals(before, store.all());
    }

    @Test
    void ilSalvataggioNonSovrascriveIlFileIlleggibileAllAvvio(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir);
        String damaged = "{\"format\":1,\"connections\":[]";
        Files.writeString(store.file(), damaged);
        store.loadForRecovery();

        assertTrue(store.recoveryProblem().isPresent());
        assertTrue(store.all().isEmpty());
        assertThrows(IOException.class, () -> store.save(ConnectionProfile.create("Nuova", "sqlite")));
        assertEquals(damaged, Files.readString(store.file()));
    }

    @Test
    void lImportazioneNonSovrascriveUnProfiloEsistente(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir.resolve("a"));
        store.load();
        var p = ConnectionProfile.create("Uno", "postgresql");
        store.save(p);
        store.exportTo(dir.resolve("export.json"), store.all());
        var imported = store.importFrom(dir.resolve("export.json"));
        assertEquals(2, store.all().size());
        assertNotEquals(p.id(), imported.getFirst().id());
    }

    @Test
    void unaConnessioneImportataConLoStessoNomeRiceveUnSuffissoNumerato(@TempDir Path dir) throws Exception {
        var store = new ConnectionStore(dir);
        var profile = new ConnectionProfile("a", "Negozio", "sqlite", "", 0, "negozio.db", "", "",
                java.util.Map.of(), deer.client.core.Environment.DEV, "", false, true, false);
        store.save(profile);
        var first = store.keepImported(java.util.List.of(profile), "copia");
        var second = store.keepImported(java.util.List.of(profile), "copia");
        assertEquals("Negozio (copia)", first.getFirst().name());
        assertEquals("Negozio (copia 2)", second.getFirst().name());
        assertEquals("Negozio", store.byId("a").orElseThrow().name());
    }
}
