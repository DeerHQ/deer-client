package deer.client.connections;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.FileProblem;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import javax.crypto.SecretKey;

/**
 * La password principale facoltativa: i parametri in
 * {@code master-password.json} nella cartella di configurazione (sale,
 * iterazioni, un verificatore), la chiave solo in memoria dopo che l'utente
 * l'ha sbloccata. Il file non contiene mai né la password né la chiave: il
 * verificatore è la cifratura AES-GCM di una costante, che si decifra solo
 * con la chiave giusta.
 *
 * <p>Le operazioni che riscrivono l'archivio (attivare, cambiare, togliere
 * la password principale) stanno in {@link CredentialService}.
 */
public final class MasterPassword {
    /** Il nome del file nella cartella di configurazione. */
    public static final String FILE = "master-password.json";
    /** Versione del formato del file. */
    public static final int FORMAT = 1;

    private static final String VERIFIER_AAD = "deer-client:master-password:verifier";
    private static final char[] VERIFIER_TEXT = "deer-client-master-password".toCharArray();

    /**
     * Il contenuto del file.
     *
     * @param format versione del formato
     * @param kdf algoritmo di derivazione, {@value MasterPasswordCrypto#KDF}
     * @param iterations iterazioni di PBKDF2
     * @param salt sale in Base64
     * @param verifier la costante cifrata con la chiave, in chiaro mai
     * @param keys i nomi delle chiavi dell'archivio scritte cifrate: servono a
     *     ritrovarle per cambiare o togliere la password principale; non sono segreti
     */
    public record Document(int format, String kdf, int iterations, String salt, String verifier,
            List<String> keys) {
        public Document {
            keys = keys == null ? List.of() : List.copyOf(keys);
        }
    }

    /**
     * Chiede la password principale all'utente. L'applicazione la mostra sul
     * thread dell'interfaccia; si può chiamare da qualsiasi thread.
     */
    @FunctionalInterface
    public interface Prompt {
        /**
         * @param retry vero se la password scritta prima era sbagliata
         * @return la password, che chi la riceve cancella dopo l'uso; vuoto se
         *     l'utente annulla, o se la password principale è stata sbloccata
         *     nel frattempo
         */
        Optional<char[]> ask(boolean retry);
    }

    private final JsonFileStore<Document> file;
    private final int newIterations;
    private volatile Document doc;
    private volatile SecretKey key;
    private volatile Prompt prompt;

    /** La password principale con le iterazioni predefinite per le password nuove. */
    public MasterPassword(Path configDir) {
        this(configDir, MasterPasswordCrypto.DEFAULT_ITERATIONS);
    }

    /**
     * @param newIterations le iterazioni di PBKDF2 per una password nuova o
     *     cambiata; quelle di una password esistente stanno nel file
     */
    public MasterPassword(Path configDir, int newIterations) {
        this.file = new JsonFileStore<>(configDir.resolve(FILE), Document.class);
        this.newIterations = newIterations;
    }

    /** Legge il file. Un file scritto da una versione più recente è un errore. */
    public synchronized void load() throws IOException {
        Optional<Document> d = file.read();
        if (d.isPresent()) {
            Document x = d.get();
            if (x.format() > FORMAT || !MasterPasswordCrypto.KDF.equals(x.kdf())) {
                throw new ExplainedIOException(Explanation.of(FileProblem.NEWER_VERSION, FILE));
            }
            if (x.iterations() < 1 || x.salt() == null || x.verifier() == null) {
                throw new ExplainedIOException(Explanation.of(ConnectionProblem.INVALID_FILE, FILE));
            }
        }
        doc = d.orElse(null);
        key = null;
    }

    /** Il percorso del file. */
    public Path path() {
        return file.file();
    }

    /** Vero se la password principale è attiva. */
    public boolean enabled() {
        return doc != null;
    }

    /** Vero se la chiave è in memoria. */
    public boolean unlocked() {
        return key != null;
    }

    /** Le iterazioni di PBKDF2 della password attiva, 0 se non è attiva. */
    public int iterations() {
        Document d = doc;
        return d == null ? 0 : d.iterations();
    }

    /** Chi chiede la password all'utente quando serve la chiave. */
    public void setPrompt(Prompt p) {
        this.prompt = p;
    }

    /** Dimentica la chiave: alla prossima lettura di un segreto cifrato si chiede di nuovo la password. */
    public void lock() {
        key = null;
    }

    /**
     * Sblocca con la password data.
     *
     * @return vero se la password è giusta
     */
    public boolean unlock(char[] password) throws IOException {
        Document d = doc;
        if (d == null) {
            return false;
        }
        Optional<SecretKey> k = check(d, password);
        synchronized (this) {
            if (k.isPresent() && doc == d) {
                key = k.get();
                return true;
            }
        }
        return false;
    }

    /**
     * La chiave, chiedendo la password all'utente se non è ancora in memoria.
     * Una password sbagliata si chiede di nuovo. Il lock non si tiene durante
     * la richiesta: chi la mostra sul thread dell'interfaccia non resta mai in
     * attesa di un altro thread.
     *
     * @throws MasterPasswordLockedException se l'utente annulla o nessuno può chiedere
     */
    SecretKey key() throws MasterPasswordLockedException, IOException {
        boolean retry = false;
        while (true) {
            SecretKey k = key;
            if (k != null) {
                return k;
            }
            Prompt p = prompt;
            Optional<char[]> answer = p == null ? Optional.empty() : p.ask(retry);
            if (answer.isEmpty()) {
                k = key;
                if (k != null) {
                    return k;
                }
                throw new MasterPasswordLockedException(
                        Explanation.of(ConnectionProblem.MASTER_PASSWORD_NOT_ENTERED));
            }
            char[] pw = answer.get();
            try {
                if (unlock(pw)) {
                    return key;
                }
            } finally {
                Arrays.fill(pw, '\0');
            }
            retry = true;
        }
    }

    /** La chiave, se è in memoria: non chiede niente a nessuno. */
    Optional<SecretKey> keyInMemory() {
        return Optional.ofNullable(key);
    }

    /** La chiave se la password è giusta, verificata con il verificatore. */
    private static Optional<SecretKey> check(Document d, char[] password) throws IOException {
        try {
            SecretKey k = MasterPasswordCrypto.derive(password, Base64.getDecoder().decode(d.salt()), d.iterations());
            char[] v = MasterPasswordCrypto.decrypt(k, VERIFIER_AAD, d.verifier().toCharArray());
            boolean ok = Arrays.equals(v, VERIFIER_TEXT);
            Arrays.fill(v, '\0');
            return ok ? Optional.of(k) : Optional.empty();
        } catch (javax.crypto.AEADBadTagException e) {
            return Optional.empty();
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new ExplainedIOException(
                    Explanation.of(ConnectionProblem.INVALID_FILE_BECAUSE, FILE, e.getMessage()), e);
        }
    }

    /** Verifica la password senza cambiare lo stato. */
    Optional<SecretKey> verify(char[] password) throws IOException {
        Document d = doc;
        return d == null ? Optional.empty() : check(d, password);
    }

    /** Parametri e chiave nuovi per la password data: il file non si scrive ancora. */
    Prepared prepare(char[] password) throws IOException {
        try {
            byte[] salt = MasterPasswordCrypto.newSalt();
            SecretKey k = MasterPasswordCrypto.derive(password, salt, newIterations);
            String verifier = new String(MasterPasswordCrypto.encrypt(k, VERIFIER_AAD, VERIFIER_TEXT));
            return new Prepared(new Document(FORMAT, MasterPasswordCrypto.KDF, newIterations,
                    Base64.getEncoder().encodeToString(salt), verifier, List.of()), k);
        } catch (GeneralSecurityException e) {
            throw new ExplainedIOException(Explanation.of(ConnectionProblem.CANNOT_DERIVE_KEY, e.getMessage()), e);
        }
    }

    /** Parametri nuovi con la loro chiave. */
    record Prepared(Document doc, SecretKey key) {}

    /** Scrive i parametri e tiene la chiave in memoria. */
    synchronized void install(Prepared p, Set<String> keys) throws IOException {
        Document d = new Document(p.doc().format(), p.doc().kdf(), p.doc().iterations(), p.doc().salt(),
                p.doc().verifier(), List.copyOf(keys));
        file.write(d);
        doc = d;
        key = p.key();
    }

    /** Toglie la password principale: cancella il file e la chiave. */
    synchronized void remove() throws IOException {
        Files.deleteIfExists(file.file());
        doc = null;
        key = null;
    }

    /** I nomi delle chiavi scritte cifrate. */
    Set<String> knownKeys() {
        Document d = doc;
        return d == null ? Set.of() : new LinkedHashSet<>(d.keys());
    }

    /** Ricorda che la chiave dell'archivio è scritta cifrata (o non più, con {@code present} falso). */
    synchronized void track(String storeKey, boolean present) throws IOException {
        Document d = doc;
        if (d == null || d.keys().contains(storeKey) == present) {
            return;
        }
        List<String> keys = new ArrayList<>(d.keys());
        if (present) {
            keys.add(storeKey);
        } else {
            keys.remove(storeKey);
        }
        Document next = new Document(d.format(), d.kdf(), d.iterations(), d.salt(), d.verifier(), keys);
        file.write(next);
        doc = next;
    }
}
