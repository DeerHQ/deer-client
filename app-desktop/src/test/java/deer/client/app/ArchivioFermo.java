package deer.client.app;

import deer.client.core.Secret;
import deer.client.platform.CredentialException;
import deer.client.platform.CredentialStore;
import deer.client.platform.CredentialStoreProvider;
import deer.client.platform.OperatingSystem;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;

/**
 * L'archivio delle password di «finestre-ferme»: sta in memoria e, fermo,
 * risponde solo quando lo si sblocca, come quello del sistema finché l'utente
 * non lo apre; chiuso, si legge ma rifiuta ogni modifica. Nelle altre prove
 * non c'è.
 */
public final class ArchivioFermo implements CredentialStoreProvider {
    private static final Map<String, char[]> SECRETS = new ConcurrentHashMap<>();
    private static volatile boolean active;
    private static volatile boolean closed;
    private static volatile CountDownLatch free = new CountDownLatch(0);

    /** Prima dell'AppContext, che sceglie l'archivio. */
    static void prepare() {
        active = true;
    }

    static void ferma() {
        free = new CountDownLatch(1);
    }

    static void sblocca() {
        free.countDown();
    }

    static void rifiuta(boolean refuse) {
        closed = refuse;
    }

    @Override
    public boolean supports(OperatingSystem os) {
        return active;
    }

    @Override
    public CredentialStore create() {
        return new Store();
    }

    private static final class Store implements CredentialStore {
        @Override
        public String displayName() {
            return "Archivio di prova";
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public void store(String key, Secret secret) throws CredentialException {
            await();
            accept();
            SECRETS.put(key, secret.chars());
        }

        @Override
        public Optional<Secret> read(String key) throws CredentialException {
            await();
            return Optional.ofNullable(SECRETS.get(key)).map(Secret::of);
        }

        @Override
        public void delete(String key) throws CredentialException {
            await();
            accept();
            SECRETS.remove(key);
        }

        private static void accept() throws CredentialException {
            if (closed) {
                throw new CredentialException("chiuso");
            }
        }

        private static void await() throws CredentialException {
            try {
                free.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CredentialException("interrotto", e);
            }
        }
    }
}
