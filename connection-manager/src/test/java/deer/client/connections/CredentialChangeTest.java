package deer.client.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.platform.CredentialException;
import deer.client.platform.CredentialStore;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Le password cambiate da chi non aspetta l'archivio del sistema. */
@Timeout(60)
class CredentialChangeTest {
    private static final String KEY = "rete:1:ssh";

    private final MasterPasswordTest.FakeStore store = new MasterPasswordTest.FakeStore();
    private final CredentialService service = new CredentialService(store);

    @Test
    void unSegretoCambiatoValePrimaDiEssereScritto() throws Exception {
        store.values.put(KEY, "vecchia");
        CredentialService.Change change = service.rememberingSecret(KEY, Secret.of("nuova"), true);
        service.forgetSessionSecret(KEY);

        assertEquals("vecchia", store.values.get(KEY));
        assertEquals("nuova", read(KEY));

        change.write();
        assertEquals("nuova", store.values.get(KEY));
        assertEquals("nuova", read(KEY));
    }

    @Test
    void unSegretoToltoNonTornaDallArchivio() throws Exception {
        store.values.put(KEY, "vecchia");
        CredentialService.Change change = service.forgettingSecret(KEY);

        assertTrue(service.secret(KEY).isEmpty());
        assertFalse(service.hasSecret(KEY));

        change.write();
        assertFalse(store.values.containsKey(KEY));
    }

    @Test
    void ilSegretoSiPuoChiudereSubito() throws Exception {
        CredentialService.Change change;
        try (Secret typed = Secret.of("scritta")) {
            change = service.rememberingSecret(KEY, typed, true);
        }
        change.write();
        assertEquals("scritta", store.values.get(KEY));
    }

    @Test
    void valeLaModificaPiuRecenteAncheMentreSiScriveQuellaPrima() throws Exception {
        CredentialService.Change first = service.rememberingSecret(KEY, Secret.of("prima"), true);
        CredentialService.Change second = service.rememberingSecret(KEY, Secret.of("seconda"), true);
        service.forgetSessionSecret(KEY);

        first.write();
        assertEquals("seconda", read(KEY));
        second.write();
        assertEquals("seconda", store.values.get(KEY));
    }

    @Test
    void seLArchivioRifiutaValgonoLaSessioneEPoiIlValoreDiPrima() throws Exception {
        CredentialStore refusing = new CredentialStore() {
            @Override
            public String displayName() {
                return "chiuso";
            }

            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public void store(String key, Secret secret) throws CredentialException {
                throw new CredentialException("chiuso");
            }

            @Override
            public Optional<Secret> read(String key) {
                return Optional.of(Secret.of("vecchia"));
            }

            @Override
            public void delete(String key) throws CredentialException {
                throw new CredentialException("chiuso");
            }
        };
        CredentialService closed = new CredentialService(refusing);
        CredentialService.Change change = closed.rememberingSecret(KEY, Secret.of("nuova"), true);
        assertThrows(CredentialException.class, change::write);
        assertEquals("nuova", closed.secret(KEY).orElseThrow().reveal());
        closed.forgetSessionSecret(KEY);
        assertEquals("vecchia", closed.secret(KEY).orElseThrow().reveal());
    }

    @Test
    void laPasswordDiUnaConnessioneSegueLaSceltaDiSalvarla() throws Exception {
        ConnectionProfile saved = profile(true);
        service.remembering(saved, Secret.of("segreta")).write();
        assertEquals("segreta", store.values.get(saved.credentialKey()));

        // Senza «salva password» resta in memoria, e l'archivio la dimentica.
        ConnectionProfile unsaved = profile(false);
        CredentialService.Change change = service.remembering(unsaved, Secret.of("segreta"));
        assertFalse(service.hasStoredSecret(saved.credentialKey()));
        change.write();
        assertFalse(store.values.containsKey(saved.credentialKey()));
        assertEquals("segreta", service.password(unsaved).orElseThrow().reveal());

        service.forgetting(unsaved).write();
        assertTrue(service.password(unsaved).isEmpty());
    }

    @Test
    void unaModificaSuperataNonTornaDopoQuellaPiuRecente() throws Exception {
        CredentialService.Change slow = service.rememberingSecret(KEY, Secret.of("prima"), true);
        service.rememberSecret(KEY, Secret.of("seconda"), true);
        slow.write();
        assertEquals("seconda", store.values.get(KEY));

        CredentialService.Change removed = service.forgettingSecret(KEY);
        service.rememberSecret(KEY, Secret.of("terza"), true);
        removed.write();
        assertEquals("terza", store.values.get(KEY));
    }

    @Test
    void laPasswordPrincipaleAttivataMentreSiScriveCifraIlValoreNuovo(@TempDir Path dir) throws Exception {
        SlowStore slow = new SlowStore();
        slow.values.put(KEY, "vecchia");
        CredentialService s = new CredentialService(slow, master(dir));
        CredentialService.Change change = s.rememberingSecret(KEY, Secret.of("nuova"), true);

        FutureTask<?> writing = slow.stuckIn(() -> {
            change.write();
            return null;
        });
        FutureTask<?> enabling = start(() -> s.enableMasterPassword("principale".toCharArray(), List.of(KEY)));
        settle(enabling);
        slow.free.countDown();
        writing.get();
        enabling.get();

        assertEncrypted("nuova", slow, s);
    }

    @Test
    void unaPasswordScrittaMentreSiAttivaQuellaPrincipaleNonRestaInChiaro(@TempDir Path dir) throws Exception {
        SlowStore slow = new SlowStore();
        slow.values.put(KEY, "vecchia");
        CredentialService s = new CredentialService(slow, master(dir));

        // Ferma mentre riscrive il valore di prima, già letto.
        FutureTask<?> enabling = slow.stuckIn(
                () -> s.enableMasterPassword("principale".toCharArray(), List.of(KEY)));
        CredentialService.Change change = s.rememberingSecret(KEY, Secret.of("nuova"), true);
        FutureTask<?> writing = start(() -> {
            change.write();
            return null;
        });
        settle(writing);
        slow.free.countDown();
        enabling.get();
        writing.get();

        assertEncrypted("nuova", slow, s);
    }

    @Test
    void laPasswordPrincipaleSiChiedeSenzaFermareChiCambiaAltro(@TempDir Path dir) throws Exception {
        new CredentialService(store, master(dir)).enableMasterPassword("principale".toCharArray(), List.of());
        MasterPassword locked = master(dir);
        CredentialService s = new CredentialService(store, locked);
        store.values.put("rete:2:ssh", "in chiaro");
        locked.setPrompt(retry -> {
            // Chi risponde è un altro thread, che intanto deve poter togliere un segreto.
            FutureTask<?> other = start(() -> {
                s.forgetSecret("rete:2:ssh");
                return null;
            });
            try {
                other.get(20, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new AssertionError("la richiesta tiene fermo l'archivio", e);
            }
            return Optional.of("principale".toCharArray());
        });

        s.rememberSecret(KEY, Secret.of("nuova"), true);
        assertFalse(store.values.containsKey("rete:2:ssh"));
        assertEncrypted("nuova", store, s);
    }

    @Test
    void cifrareUnValoreAppenaLettoNonCancellaQuelloNuovo(@TempDir Path dir) throws Exception {
        MasterPassword master = master(dir);
        CredentialService[] s = new CredentialService[1];
        boolean[] raced = new boolean[1];
        MasterPasswordTest.FakeStore racing = new MasterPasswordTest.FakeStore() {
            @Override
            public Optional<Secret> read(String key) {
                Optional<Secret> read = super.read(key);
                if (master.enabled() && !raced[0]) {
                    raced[0] = true;
                    try {
                        s[0].rememberSecret(key, Secret.of("nuova"), true);
                    } catch (CredentialException e) {
                        throw new AssertionError(e);
                    }
                }
                return read;
            }
        };
        s[0] = new CredentialService(racing, master);
        s[0].enableMasterPassword("principale".toCharArray(), List.of());
        racing.values.put(KEY, "vecchia");

        s[0].readStored(KEY).orElseThrow().close();
        assertEncrypted("nuova", racing, s[0]);
    }

    private static MasterPassword master(Path dir) throws Exception {
        MasterPassword master = new MasterPassword(dir, 1_000);
        master.load();
        return master;
    }

    private static void assertEncrypted(String expected, MasterPasswordTest.FakeStore store, CredentialService s)
            throws CredentialException {
        assertTrue(store.values.get(KEY).startsWith(MasterPasswordCrypto.PREFIX), "in chiaro nell'archivio");
        try (Secret stored = s.readStored(KEY).orElseThrow()) {
            assertEquals(expected, stored.reveal());
        }
    }

    private static <T> FutureTask<T> start(Callable<T> job) {
        FutureTask<T> task = new FutureTask<>(job);
        Thread.ofVirtual().start(task);
        return task;
    }

    /** Un attimo a chi non dovrebbe finire: se finisce, ha scavalcato chi è fermo. */
    private static void settle(FutureTask<?> waiting) throws Exception {
        for (int i = 0; i < 30 && !waiting.isDone(); i++) {
            Thread.sleep(10);
        }
    }

    /** Un archivio la cui prima scrittura si ferma finché non la si libera. */
    private static final class SlowStore extends MasterPasswordTest.FakeStore {
        private final CountDownLatch arrived = new CountDownLatch(1);
        private final CountDownLatch free = new CountDownLatch(1);

        /** Comincia il lavoro e torna quando è fermo su una scrittura. */
        private <T> FutureTask<T> stuckIn(Callable<T> job) throws InterruptedException {
            FutureTask<T> task = start(job);
            assertTrue(arrived.await(20, TimeUnit.SECONDS), "nessuno scrive");
            return task;
        }

        @Override
        public void store(String key, Secret secret) {
            if (arrived.getCount() > 0) {
                arrived.countDown();
                try {
                    free.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            super.store(key, secret);
        }
    }

    private static ConnectionProfile profile(boolean savePassword) {
        return new ConnectionProfile("id-1", "prova", "postgresql", "127.0.0.1", 5432, "negozio", "ada", "", Map.of(),
                Environment.DEV, "", false, true, savePassword);
    }

    private String read(String key) throws CredentialException {
        try (Secret s = service.secret(key).orElseThrow()) {
            return s.reveal();
        }
    }
}
