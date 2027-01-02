package deer.client.connections;

import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import deer.client.platform.CredentialException;
import deer.client.platform.CredentialStore;
import deer.client.platform.ExplainedCredentialException;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le password delle connessioni. Con «salva password» vanno nell'archivio del
 * sistema; altrimenti restano in memoria fino alla chiusura dell'applicazione,
 * dopo che l'utente le ha scritte una volta.
 *
 * <p>Con la password principale attiva ({@link MasterPassword}) ogni valore
 * scritto nell'archivio è cifrato in più con AES-256-GCM, con una chiave
 * ricavata dalla password principale. I valori scritti prima, senza il
 * prefisso {@value MasterPasswordCrypto#PREFIX}, si leggono ancora e si
 * cifrano alla prima lettura con la chiave in memoria.
 */
public final class CredentialService {
    private static final Logger LOG = LoggerFactory.getLogger(CredentialService.class);

    /** La password principale scritta non è quella giusta. */
    public static final class WrongMasterPasswordException extends ExplainedCredentialException {
        private static final long serialVersionUID = 1L;

        public WrongMasterPasswordException() {
            super(Explanation.of(ConnectionProblem.WRONG_MASTER_PASSWORD));
        }
    }

    /**
     * L'esito di una riscrittura dell'archivio.
     *
     * @param rewritten quanti valori sono stati riscritti
     * @param failed le chiavi dei valori che non si sono potuti riscrivere (restano come erano)
     */
    public record Rewrite(int rewritten, List<String> failed) {
        public Rewrite {
            failed = List.copyOf(failed);
        }
    }

    /**
     * Una modifica che vale già per chi legge da questo servizio, ancora da
     * scrivere nell'archivio del sistema, che può essere lento o fermo.
     */
    @FunctionalInterface
    public interface Change {
        /** La scrive, una volta sola; niente, se per la stessa chiave ne è già stata chiesta una più recente. */
        void write() throws CredentialException;
    }

    /**
     * Ciò che l'archivio non ha ancora.
     *
     * @param value il segreto, o {@code null} se la chiave si toglie
     */
    private record Pending(char[] value) {}

    private final CredentialStore store;
    private final MasterPassword master;
    private final Map<String, char[]> session = new ConcurrentHashMap<>();
    /** Per chiave, l'ultima modifica non ancora scritta. Si legge e si cambia tenendone il monitor. */
    private final Map<String, Pending> pending = new HashMap<>();

    /** Senza password principale. */
    public CredentialService(CredentialStore store) {
        this(store, null);
    }

    /**
     * @param master la password principale, o {@code null} se non si può usare
     */
    public CredentialService(CredentialStore store, MasterPassword master) {
        this.store = store;
        this.master = master;
    }

    public CredentialStore store() {
        return store;
    }

    /** La password principale, se questo servizio la gestisce. */
    public Optional<MasterPassword> masterPassword() {
        return Optional.ofNullable(master);
    }

    /**
     * La password salvata della connessione. Se è protetta dalla password
     * principale e l'utente annulla la richiesta, è come se non ci fosse:
     * la connessione la chiede.
     */
    public Optional<Secret> password(ConnectionProfile profile) throws CredentialException {
        char[] cached = session.get(profile.id());
        if (cached != null) {
            return Optional.of(Secret.of(cached));
        }
        return profile.savePassword() ? readOrNothing(profile.credentialKey()) : Optional.empty();
    }

    /** La password del wallet; vuota se non c'è o se l'archivio non la dà. */
    public Optional<Secret> walletPassword(ConnectionProfile profile) {
        try {
            return secret(CredentialKeys.wallet(profile.id()));
        } catch (CredentialException e) {
            LOG.warn("Password del wallet non letta: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public void remember(ConnectionProfile profile, Secret password) throws CredentialException {
        remembering(profile, password).write();
    }

    /** Come {@link #remember}, per chi non può aspettare l'archivio: il segreto si può chiudere subito. */
    public Change remembering(ConnectionProfile profile, Secret password) {
        session.put(profile.id(), password.chars());
        return change(profile.credentialKey(), profile.savePassword() ? password : null);
    }

    public void forget(ConnectionProfile profile) throws CredentialException {
        forgetting(profile).write();
    }

    /** Come {@link #forget}, per chi non può aspettare l'archivio. */
    public Change forgetting(ConnectionProfile profile) {
        forgetSessionSecret(profile.id());
        return change(profile.credentialKey(), null);
    }

    /**
     * Un segreto che non appartiene a una connessione, come la chiave di un
     * provider AI o il token del server MCP. Prima la memoria della sessione,
     * poi l'archivio del sistema. Come {@link #password}, se l'utente non
     * sblocca la password principale il segreto salvato è come se non ci fosse.
     */
    public Optional<Secret> secret(String key) throws CredentialException {
        char[] cached = session.get(key);
        if (cached != null) {
            return Optional.of(Secret.of(cached));
        }
        return readOrNothing(key);
    }

    /**
     * Il segreto salvato nell'archivio, decifrato se serve.
     *
     * @throws MasterPasswordLockedException se è cifrato e l'utente non sblocca la password principale
     * @throws CredentialException se l'archivio non risponde o il valore cifrato è stato alterato
     */
    public Optional<Secret> readStored(String key) throws CredentialException {
        Optional<Optional<Secret>> waiting = waiting(key);
        if (waiting.isPresent()) {
            return waiting.get();
        }
        Optional<Secret> raw = store.read(key);
        if (raw.isEmpty()) {
            return raw;
        }
        char[] chars = raw.get().chars();
        raw.get().close();
        try {
            if (MasterPasswordCrypto.isEncrypted(chars)) {
                if (master == null || !master.enabled()) {
                    throw new ExplainedCredentialException(
                            Explanation.of(ConnectionProblem.SECRET_OF_REMOVED_MASTER, key));
                }
                char[] plain = decrypt(masterKey(), key, chars);
                try {
                    return Optional.of(Secret.of(plain));
                } finally {
                    Arrays.fill(plain, '\0');
                }
            }
            if (master != null && master.enabled() && master.unlocked()) {
                upgrade(key, chars);
            }
            return Optional.of(Secret.of(chars));
        } finally {
            Arrays.fill(chars, '\0');
        }
    }

    /** Ricorda un segreto per la sessione e, se {@code persist}, nell'archivio del sistema. */
    public void rememberSecret(String key, Secret secret, boolean persist) throws CredentialException {
        rememberingSecret(key, secret, persist).write();
    }

    /** Come {@link #rememberSecret}, per chi non può aspettare l'archivio: il segreto si può chiudere subito. */
    public Change rememberingSecret(String key, Secret secret, boolean persist) {
        session.put(key, secret.chars());
        return persist ? change(key, secret) : () -> { };
    }

    /**
     * Dimentica il segreto per questa sessione, e lascia quello
     * nell'archivio del sistema: per esempio quando la password è stata
     * rifiutata e l'utente non vuole togliere quella salvata.
     */
    public void forgetSessionSecret(String key) {
        char[] old = session.remove(key);
        if (old != null) {
            Arrays.fill(old, '\0');
        }
    }

    /**
     * Vero se l'archivio del sistema ha un segreto con questa chiave. Non lo
     * decifra: non chiede la password principale.
     */
    public boolean hasStoredSecret(String key) throws CredentialException {
        Optional<Optional<Secret>> waiting = waiting(key);
        Optional<Secret> stored = waiting.isPresent() ? waiting.get() : store.read(key);
        stored.ifPresent(Secret::close);
        return stored.isPresent();
    }

    /** Vero se c'è un segreto con questa chiave, in memoria o nell'archivio, senza decifrarlo. */
    public boolean hasSecret(String key) throws CredentialException {
        return session.containsKey(key) || hasStoredSecret(key);
    }

    public void forgetSecret(String key) throws CredentialException {
        forgettingSecret(key).write();
    }

    /** Come {@link #forgetSecret}, per chi non può aspettare l'archivio. */
    public Change forgettingSecret(String key) {
        forgetSessionSecret(key);
        return change(key, null);
    }

    // ------------------------------------------------------- password principale

    /**
     * Attiva la password principale e cifra i segreti già salvati.
     *
     * @param password la password principale nuova
     * @param knownKeys le chiavi dell'archivio che possono avere un segreto
     *     (connessioni, profili di rete, altri segreti dell'applicazione)
     */
    public synchronized Rewrite enableMasterPassword(char[] password, Collection<String> knownKeys)
            throws CredentialException {
        MasterPassword m = requireMaster();
        if (m.enabled()) {
            throw new IllegalStateException("La password principale è già attiva");
        }
        List<String> failed = new ArrayList<>();
        Map<String, char[]> plain = readAll(knownKeys, null, failed);
        try {
            MasterPassword.Prepared p = io(() -> m.prepare(password));
            ioRun(() -> m.install(p, Set.of()));
            return rewrite(m, p, plain, failed);
        } finally {
            plain.values().forEach(c -> Arrays.fill(c, '\0'));
        }
    }

    /**
     * Cambia la password principale: decifra ogni segreto con quella attuale
     * e lo cifra con la nuova.
     *
     * @throws WrongMasterPasswordException se {@code current} non è quella giusta
     */
    public synchronized Rewrite changeMasterPassword(char[] current, char[] next, Collection<String> knownKeys)
            throws CredentialException {
        MasterPassword m = requireEnabled();
        SecretKey old = io(() -> m.verify(current)).orElseThrow(WrongMasterPasswordException::new);
        List<String> failed = new ArrayList<>();
        Map<String, char[]> plain = readAll(union(knownKeys, m.knownKeys()), old, failed);
        try {
            MasterPassword.Prepared p = io(() -> m.prepare(next));
            ioRun(() -> m.install(p, Set.of()));
            return rewrite(m, p, plain, failed);
        } finally {
            plain.values().forEach(c -> Arrays.fill(c, '\0'));
        }
    }

    /**
     * Toglie la password principale: riscrive in chiaro nell'archivio del
     * sistema ogni segreto cifrato.
     *
     * @throws WrongMasterPasswordException se {@code current} non è quella giusta
     */
    public synchronized Rewrite disableMasterPassword(char[] current, Collection<String> knownKeys)
            throws CredentialException {
        MasterPassword m = requireEnabled();
        SecretKey old = io(() -> m.verify(current)).orElseThrow(WrongMasterPasswordException::new);
        List<String> failed = new ArrayList<>();
        Map<String, char[]> encrypted = new LinkedHashMap<>();
        for (String k : union(knownKeys, m.knownKeys())) {
            Optional<char[]> raw = raw(k, failed);
            if (raw.isEmpty()) {
                continue;
            }
            char[] c = raw.get();
            if (MasterPasswordCrypto.isEncrypted(c)) {
                try {
                    encrypted.put(k, MasterPasswordCrypto.decrypt(old, k, c));
                } catch (GeneralSecurityException e) {
                    failed.add(k);
                }
            }
            Arrays.fill(c, '\0');
        }
        int n = 0;
        try {
            for (Map.Entry<String, char[]> e : encrypted.entrySet()) {
                try (Secret s = Secret.of(e.getValue())) {
                    store.store(e.getKey(), s);
                    n++;
                } catch (CredentialException ex) {
                    LOG.warn("Segreto {} non riscritto in chiaro: {}", e.getKey(), ex.getMessage());
                    failed.add(e.getKey());
                }
            }
        } finally {
            encrypted.values().forEach(c -> Arrays.fill(c, '\0'));
        }
        ioRun(m::remove);
        return new Rewrite(n, failed);
    }

    // ------------------------------------------------------------------ interni

    /** @param secret il segreto da scrivere, o {@code null} per togliere la chiave */
    private Change change(String key, Secret secret) {
        Pending mine = new Pending(secret == null ? null : secret.chars());
        synchronized (pending) {
            pending.put(key, mine);
        }
        return () -> {
            try {
                while (!apply(key, mine)) {
                    // Chiede la password principale senza fermare le altre scritture.
                    masterKey();
                }
            } finally {
                written(key, mine);
            }
        };
    }

    /**
     * Scrive una modifica. Una alla volta, e mai mentre si attiva, si cambia o
     * si toglie la password principale: se no un segreto finirebbe in chiaro
     * dopo l'attivazione, o la riscrittura rimetterebbe il valore di prima.
     *
     * @return falso se prima serve la chiave della password principale
     */
    private synchronized boolean apply(String key, Pending mine) throws CredentialException {
        synchronized (pending) {
            if (pending.get(key) != mine) {
                return true;
            }
        }
        if (mine.value() == null) {
            delete(key);
            return true;
        }
        boolean encrypted = master != null && master.enabled();
        SecretKey masterKey = encrypted ? master.keyInMemory().orElse(null) : null;
        if (encrypted && masterKey == null) {
            return false;
        }
        try (Secret s = Secret.of(mine.value())) {
            write(key, s, masterKey);
        }
        return true;
    }

    /** Da qui per la chiave vale l'archivio, salvo una modifica più recente ancora da scrivere. */
    private void written(String key, Pending mine) {
        synchronized (pending) {
            if (pending.get(key) == mine) {
                pending.remove(key);
            }
            if (mine.value() != null) {
                Arrays.fill(mine.value(), '\0');
            }
        }
    }

    /** Il valore della modifica ancora da scrivere, vuoto dentro se toglie la chiave; vuoto se non ce n'è. */
    private Optional<Optional<Secret>> waiting(String key) {
        synchronized (pending) {
            return Optional.ofNullable(pending.get(key))
                    .map(p -> Optional.ofNullable(p.value()).map(Secret::of));
        }
    }

    private Optional<Secret> readOrNothing(String key) throws CredentialException {
        try {
            return readStored(key);
        } catch (MasterPasswordLockedException e) {
            LOG.warn("Segreto salvato {} non letto: {}", key, e.getMessage());
            return Optional.empty();
        }
    }

    /** @param masterKey la chiave con cui cifrarlo, o {@code null} senza password principale */
    private void write(String key, Secret secret, SecretKey masterKey) throws CredentialException {
        if (masterKey == null) {
            store.store(key, secret);
            return;
        }
        char[] plain = secret.chars();
        try (Secret enc = Secret.of(encrypt(masterKey, key, plain))) {
            store.store(key, enc);
        } finally {
            Arrays.fill(plain, '\0');
        }
        ioRun(() -> master.track(key, true));
    }

    private void delete(String key) throws CredentialException {
        store.delete(key);
        if (master != null && master.enabled()) {
            ioRun(() -> master.track(key, false));
        }
    }

    /** Cifra un valore scritto prima della password principale. */
    private void upgrade(String key, char[] plain) {
        try (Secret s = Secret.of(plain)) {
            encryptUnchanged(key, s);
        } catch (CredentialException e) {
            LOG.warn("Segreto {} non cifrato con la password principale: {}", key, e.getMessage());
        }
    }

    /** Cifra il valore appena letto, se la chiave è in memoria e nel frattempo nessuno lo ha cambiato. */
    private synchronized void encryptUnchanged(String key, Secret read) throws CredentialException {
        SecretKey masterKey = master.enabled() ? master.keyInMemory().orElse(null) : null;
        if (masterKey == null) {
            return;
        }
        char[] before = read.chars();
        char[] now = new char[0];
        try (Secret stored = store.read(key).orElse(null)) {
            now = stored == null ? now : stored.chars();
            if (Arrays.equals(before, now)) {
                write(key, read, masterKey);
            }
        } finally {
            Arrays.fill(before, '\0');
            Arrays.fill(now, '\0');
        }
    }

    private SecretKey masterKey() throws CredentialException {
        try {
            return master.key();
        } catch (IOException e) {
            throw new ExplainedCredentialException(
                    Explanation.of(ConnectionProblem.MASTER_PASSWORD_FAILED, Explanation.detail(e)), e);
        }
    }

    private static char[] encrypt(SecretKey key, String aad, char[] plain) throws CredentialException {
        try {
            return MasterPasswordCrypto.encrypt(key, aad, plain);
        } catch (GeneralSecurityException e) {
            throw new ExplainedCredentialException(Explanation.of(ConnectionProblem.CANNOT_ENCRYPT, e.getMessage()), e);
        }
    }

    private static char[] decrypt(SecretKey key, String aad, char[] stored) throws CredentialException {
        try {
            return MasterPasswordCrypto.decrypt(key, aad, stored);
        } catch (GeneralSecurityException e) {
            throw new ExplainedCredentialException(Explanation.of(ConnectionProblem.CANNOT_DECRYPT, aad), e);
        }
    }

    /** I valori in chiaro delle chiavi; quelli cifrati si decifrano con {@code old}, se c'è. */
    private Map<String, char[]> readAll(Collection<String> keys, SecretKey old, List<String> failed) {
        Map<String, char[]> out = new LinkedHashMap<>();
        for (String k : new LinkedHashSet<>(keys)) {
            Optional<char[]> raw = raw(k, failed);
            if (raw.isEmpty()) {
                continue;
            }
            char[] c = raw.get();
            if (!MasterPasswordCrypto.isEncrypted(c)) {
                out.put(k, c);
                continue;
            }
            try {
                if (old == null) {
                    failed.add(k);
                } else {
                    out.put(k, MasterPasswordCrypto.decrypt(old, k, c));
                }
            } catch (GeneralSecurityException e) {
                failed.add(k);
            } finally {
                if (out.get(k) != c) {
                    Arrays.fill(c, '\0');
                }
            }
        }
        return out;
    }

    private Optional<char[]> raw(String key, List<String> failed) {
        try {
            Optional<Secret> s = store.read(key);
            if (s.isEmpty()) {
                return Optional.empty();
            }
            char[] c = s.get().chars();
            s.get().close();
            return Optional.of(c);
        } catch (CredentialException e) {
            LOG.warn("Segreto {} non letto: {}", key, e.getMessage());
            failed.add(key);
            return Optional.empty();
        }
    }

    private Rewrite rewrite(MasterPassword m, MasterPassword.Prepared p, Map<String, char[]> plain,
            List<String> failed) throws CredentialException {
        Set<String> written = new LinkedHashSet<>();
        for (Map.Entry<String, char[]> e : plain.entrySet()) {
            try (Secret enc = Secret.of(encrypt(p.key(), e.getKey(), e.getValue()))) {
                store.store(e.getKey(), enc);
                written.add(e.getKey());
            } catch (CredentialException ex) {
                LOG.warn("Segreto {} non cifrato: {}", e.getKey(), ex.getMessage());
                failed.add(e.getKey());
            }
        }
        ioRun(() -> m.install(p, written));
        return new Rewrite(written.size(), failed);
    }

    private static Set<String> union(Collection<String> a, Collection<String> b) {
        Set<String> out = new LinkedHashSet<>(a);
        out.addAll(b);
        return out;
    }

    private MasterPassword requireMaster() {
        if (master == null) {
            throw new IllegalStateException("Password principale non disponibile");
        }
        return master;
    }

    private MasterPassword requireEnabled() {
        MasterPassword m = requireMaster();
        if (!m.enabled()) {
            throw new IllegalStateException("La password principale non è attiva");
        }
        return m;
    }

    @FunctionalInterface
    private interface IoCall<T> {
        T call() throws IOException;
    }

    @FunctionalInterface
    private interface IoRun {
        void run() throws IOException;
    }

    private static <T> T io(IoCall<T> c) throws CredentialException {
        try {
            return c.call();
        } catch (IOException e) {
            throw new ExplainedCredentialException(
                    Explanation.of(ConnectionProblem.MASTER_PASSWORD_FAILED, Explanation.detail(e)), e);
        }
    }

    private static void ioRun(IoRun r) throws CredentialException {
        try {
            r.run();
        } catch (IOException e) {
            throw new ExplainedCredentialException(
                    Explanation.of(ConnectionProblem.MASTER_PASSWORD_FAILED, Explanation.detail(e)), e);
        }
    }
}
