package deer.client.connections;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.platform.CredentialException;
import deer.client.platform.CredentialStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MasterPasswordTest {
    /** Poche iterazioni: i test non misurano la lentezza di PBKDF2. */
    private static final int FAST = 1_000;

    /** Un archivio in memoria, che mostra i valori così come sono scritti. */
    static class FakeStore implements CredentialStore {
        final Map<String, String> values = new ConcurrentHashMap<>();

        @Override
        public String displayName() {
            return "finto";
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public void store(String key, Secret secret) {
            values.put(key, secret.reveal());
        }

        @Override
        public Optional<Secret> read(String key) {
            return Optional.ofNullable(values.get(key)).map(Secret::of);
        }

        @Override
        public void delete(String key) {
            values.remove(key);
        }
    }

    /** Risponde con le password in coda; finita la coda, annulla. */
    static final class Answers implements MasterPassword.Prompt {
        final Deque<String> queue = new ArrayDeque<>();
        final AtomicInteger asked = new AtomicInteger();
        boolean lastRetry;

        Answers(String... answers) {
            queue.addAll(List.of(answers));
        }

        @Override
        public Optional<char[]> ask(boolean retry) {
            asked.incrementAndGet();
            lastRetry = retry;
            String next = queue.poll();
            return next == null ? Optional.empty() : Optional.of(next.toCharArray());
        }
    }

    private static String read(CredentialService s, String key) throws CredentialException {
        try (Secret x = s.readStored(key).orElseThrow()) {
            return x.reveal();
        }
    }

    @Test
    void cifraturaEDecifraturaRestituisconoIlValore() throws Exception {
        byte[] salt = MasterPasswordCrypto.newSalt();
        SecretKey key = MasterPasswordCrypto.derive("principale".toCharArray(), salt, FAST);
        char[] enc = MasterPasswordCrypto.encrypt(key, "connection:1", "pàssword€".toCharArray());
        assertTrue(new String(enc).startsWith(MasterPasswordCrypto.PREFIX));
        assertFalse(new String(enc).contains("pàssword"));
        assertArrayEquals("pàssword€".toCharArray(), MasterPasswordCrypto.decrypt(key, "connection:1", enc));
        char[] again = MasterPasswordCrypto.encrypt(key, "connection:1", "pàssword€".toCharArray());
        assertFalse(new String(enc).equals(new String(again)), "ogni valore ha il suo IV");
    }

    @Test
    void unaChiaveSbagliataOUnValoreAlteratoNonSiDecifrano() throws Exception {
        byte[] salt = MasterPasswordCrypto.newSalt();
        SecretKey key = MasterPasswordCrypto.derive("giusta".toCharArray(), salt, FAST);
        SecretKey wrong = MasterPasswordCrypto.derive("sbagliata".toCharArray(), salt, FAST);
        char[] enc = MasterPasswordCrypto.encrypt(key, "k", "segreto".toCharArray());
        assertThrows(GeneralSecurityException.class, () -> MasterPasswordCrypto.decrypt(wrong, "k", enc));
        assertThrows(GeneralSecurityException.class, () -> MasterPasswordCrypto.decrypt(key, "altra", enc));
        String b64 = new String(enc).substring(MasterPasswordCrypto.PREFIX.length());
        byte[] bytes = Base64.getDecoder().decode(b64);
        bytes[bytes.length - 1] ^= 1;
        char[] tampered = (MasterPasswordCrypto.PREFIX + Base64.getEncoder().encodeToString(bytes)).toCharArray();
        assertThrows(GeneralSecurityException.class, () -> MasterPasswordCrypto.decrypt(key, "k", tampered));
        assertThrows(GeneralSecurityException.class,
                () -> MasterPasswordCrypto.decrypt(key, "k", (MasterPasswordCrypto.PREFIX + "!!").toCharArray()));
    }

    @Test
    void attivareLaPasswordPrincipaleCifraISegretiGiaSalvati(@TempDir Path dir) throws Exception {
        FakeStore store = new FakeStore();
        store.values.put("connection:a", "pw-a");
        store.values.put("ssh:a", "pw-ssh");
        store.values.put("net:n1:proxy", "pw-proxy");
        MasterPassword master = new MasterPassword(dir, FAST);
        master.load();
        CredentialService s = new CredentialService(store, master);
        var r = s.enableMasterPassword("principale".toCharArray(),
                List.of("connection:a", "ssh:a", "net:n1:proxy", "proxy:a"));
        assertEquals(3, r.rewritten());
        assertTrue(r.failed().isEmpty());
        store.values.values().forEach(v -> assertTrue(v.startsWith(MasterPasswordCrypto.PREFIX), v));
        String file = Files.readString(dir.resolve(MasterPassword.FILE));
        assertFalse(file.contains("principale"));
        assertTrue(file.contains("\"iterations\" : " + FAST));

        MasterPassword reopened = new MasterPassword(dir, FAST);
        reopened.load();
        Answers answers = new Answers("principale");
        reopened.setPrompt(answers);
        CredentialService after = new CredentialService(store, reopened);
        assertEquals("pw-a", read(after, "connection:a"));
        assertEquals("pw-ssh", read(after, "ssh:a"));
        assertEquals(1, answers.asked.get(), "la chiave si ricava una volta per sessione");
    }

    @Test
    void unaPasswordSbagliataSiChiedeDiNuovoEAnnullareNonLeggeIlSegreto(@TempDir Path dir) throws Exception {
        FakeStore store = new FakeStore();
        store.values.put("connection:a", "pw-a");
        MasterPassword master = new MasterPassword(dir, FAST);
        master.load();
        new CredentialService(store, master).enableMasterPassword("giusta".toCharArray(), List.of("connection:a"));

        MasterPassword m2 = new MasterPassword(dir, FAST);
        m2.load();
        Answers wrongThenRight = new Answers("sbagliata", "giusta");
        m2.setPrompt(wrongThenRight);
        assertEquals("pw-a", read(new CredentialService(store, m2), "connection:a"));
        assertEquals(2, wrongThenRight.asked.get());
        assertTrue(wrongThenRight.lastRetry);

        MasterPassword m3 = new MasterPassword(dir, FAST);
        m3.load();
        m3.setPrompt(new Answers());
        CredentialService cancelled = new CredentialService(store, m3);
        assertThrows(MasterPasswordLockedException.class, () -> cancelled.readStored("connection:a"));
        ConnectionProfile p = new ConnectionProfile("a", "A", "d", "h", 0, "", "u", "", null, null, "", false, true,
                true);
        assertTrue(cancelled.password(p).isEmpty(), "annullare: la connessione chiede la password");
        assertTrue(cancelled.hasStoredSecret("connection:a"), "la presenza si vede senza decifrare");
    }

    @Test
    void laFinestraCheSbloccaDaSolaNonDeveDareLaPassword(@TempDir Path dir) throws Exception {
        FakeStore store = new FakeStore();
        store.values.put("connection:a", "pw-a");
        MasterPassword master = new MasterPassword(dir, FAST);
        new CredentialService(store, master).enableMasterPassword("giusta".toCharArray(), List.of("connection:a"));
        master.lock();
        AtomicInteger asked = new AtomicInteger();
        master.setPrompt(retry -> {
            asked.incrementAndGet();
            try {
                assertTrue(master.unlock("giusta".toCharArray()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return Optional.empty();
        });
        assertEquals("pw-a", read(new CredentialService(store, master), "connection:a"));
        assertEquals(1, asked.get());
    }

    @Test
    void iValoriSalvatiPrimaSiLeggonoAncoraESiCifranoAllaLettura(@TempDir Path dir) throws Exception {
        FakeStore store = new FakeStore();
        MasterPassword master = new MasterPassword(dir, FAST);
        master.load();
        CredentialService s = new CredentialService(store, master);
        s.enableMasterPassword("principale".toCharArray(), List.of());
        store.values.put("altro:abc", "vecchio");
        assertEquals("vecchio", read(s, "altro:abc"));
        assertTrue(store.values.get("altro:abc").startsWith(MasterPasswordCrypto.PREFIX));
        assertEquals("vecchio", read(s, "altro:abc"));

        FakeStore plainStore = new FakeStore();
        plainStore.values.put("connection:x", "in chiaro");
        assertEquals("in chiaro", read(new CredentialService(plainStore), "connection:x"));
    }

    @Test
    void conLaPasswordAttivaISegretiNuoviSiScrivonoCifrati(@TempDir Path dir) throws Exception {
        FakeStore store = new FakeStore();
        MasterPassword master = new MasterPassword(dir, FAST);
        master.load();
        CredentialService s = new CredentialService(store, master);
        s.enableMasterPassword("principale".toCharArray(), List.of());
        s.rememberSecret("deer-client-ai:anthropic", Secret.of("chiave-api"), true);
        assertTrue(store.values.get("deer-client-ai:anthropic").startsWith(MasterPasswordCrypto.PREFIX));
        assertTrue(Files.readString(dir.resolve(MasterPassword.FILE)).contains("deer-client-ai:anthropic"));

        master.lock();
        assertFalse(master.unlocked());
        master.setPrompt(new Answers());
        assertThrows(MasterPasswordLockedException.class,
                () -> s.rememberSecret("connection:z", Secret.of("x"), true));
        assertFalse(store.values.containsKey("connection:z"), "bloccata: niente in chiaro nell'archivio");
    }

    @Test
    void cambiareLaPasswordRicifraTuttoETogliereLaRiportaInChiaro(@TempDir Path dir) throws Exception {
        FakeStore store = new FakeStore();
        store.values.put("connection:a", "pw-a");
        MasterPassword master = new MasterPassword(dir, FAST);
        master.load();
        CredentialService s = new CredentialService(store, master);
        s.enableMasterPassword("prima".toCharArray(), List.of("connection:a"));
        s.rememberSecret("altro:r", Secret.of("pw-r"), true);
        String before = store.values.get("connection:a");

        assertThrows(CredentialService.WrongMasterPasswordException.class,
                () -> s.changeMasterPassword("no".toCharArray(), "seconda".toCharArray(), List.of()));
        var changed = s.changeMasterPassword("prima".toCharArray(), "seconda".toCharArray(),
                List.of("connection:a"));
        assertEquals(2, changed.rewritten(), "anche la chiave ricordata nel file, non solo quelle note");
        assertFalse(before.equals(store.values.get("connection:a")));

        MasterPassword reopened = new MasterPassword(dir, FAST);
        reopened.load();
        reopened.setPrompt(new Answers("prima", "seconda"));
        assertEquals("pw-r", read(new CredentialService(store, reopened), "altro:r"));

        assertThrows(CredentialService.WrongMasterPasswordException.class,
                () -> s.disableMasterPassword("prima".toCharArray(), List.of()));
        var off = s.disableMasterPassword("seconda".toCharArray(), List.of("connection:a"));
        assertEquals(2, off.rewritten());
        assertEquals("pw-a", store.values.get("connection:a"));
        assertEquals("pw-r", store.values.get("altro:r"));
        assertFalse(Files.exists(dir.resolve(MasterPassword.FILE)));
        assertFalse(master.enabled());
    }

    @Test
    void leChiaviDiConnessioniEProfiliDiReteSonoTutteRicifrate(@TempDir Path dir) throws Exception {
        FakeStore store = new FakeStore();
        ConnectionProfile p = ConnectionProfile.create("x", "d");
        List<String> keys = CredentialKeys.all(p);
        keys.forEach(k -> store.values.put(k, "v-" + k));
        MasterPassword master = new MasterPassword(dir, FAST);
        master.load();
        var r = new CredentialService(store, master).enableMasterPassword("m".toCharArray(), keys);
        assertEquals(keys.size(), r.rewritten());
        keys.forEach(k -> assertTrue(store.values.get(k).startsWith(MasterPasswordCrypto.PREFIX), k));
    }
}
