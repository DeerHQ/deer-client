package deer.client.app.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.app.I18n;
import deer.client.connections.MasterPasswordCrypto;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import javax.crypto.SecretKey;

/**
 * Il file del profilo: {@code {"format":"deer-client-profile","version":1,
 * "machine":…,"written":…,"items":[…]}}, con un elemento per voce.
 *
 * <p>Con una passphrase il file è una busta: {@code "encryption"} dice
 * algoritmo, iterazioni e sale, {@code "data"} è il documento cifrato con
 * AES-256-GCM e una chiave ricavata con PBKDF2-HMAC-SHA256, la stessa
 * crittografia della password principale ({@link MasterPasswordCrypto},
 * ADR 0014 e 0021). Il dato associato di GCM è {@value #AAD}: una busta non
 * si scambia con un valore dell'archivio delle credenziali.
 *
 * <p>Il file non contiene mai segreti: le connessioni ci arrivano già senza
 * password ({@link ProfileStores}).
 */
public final class ProfileFile {
    /** Il nome del formato, nel campo {@code format}. */
    public static final String FORMAT = "deer-client-profile";
    /** La versione del formato: cresce quando cambia in modo incompatibile. */
    public static final int VERSION = 1;
    /** Il dato associato della cifratura. */
    static final String AAD = FORMAT + ":" + VERSION;

    /**
     * Una voce del file.
     *
     * @param category la categoria, come {@link ProfileCategory#id()}
     * @param key la chiave nella categoria
     * @param label il nome da mostrare
     * @param updated quando è cambiata l'ultima volta, in millisecondi dal 1970; 0 se non si sa
     * @param deleted vero se è stata tolta (solo nei file della cartella sincronizzata)
     * @param value il valore; {@code null} se tolta
     * @param replaced le versioni che questa sostituisce sapendolo, come {@link #version()}, dalla più vecchia
     *    ; {@code null} in un'esportazione e nei file delle versioni precedenti
     */
    public record Entry(String category, String key, String label, long updated, boolean deleted, JsonNode value,
            List<String> replaced) {
        /** Quante versioni sostituite si ricordano. */
        private static final int MAX_REPLACED = 64;

        /** Una voce che non dice che cosa sostituisce. */
        public Entry(String category, String key, String label, long updated, boolean deleted, JsonNode value) {
            this(category, key, label, updated, deleted, value, null);
        }

        /** Il valore e la sua ora: due computer con la stessa versione hanno la stessa. */
        public String version() {
            return hash() + "@" + updated;
        }

        /** Vero se questa voce sostituisce quella versione sapendolo. */
        boolean replaces(String version) {
            return replaced != null && replaced.contains(version);
        }

        /** La stessa voce, che sostituisce anche queste versioni. */
        Entry replacing(java.util.Collection<String> versions) {
            java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(versions);
            if (replaced != null) {
                all.addAll(replaced);
            }
            List<String> last = List.copyOf(all);
            return new Entry(category, key, label, updated, deleted, value,
                    last.subList(Math.max(0, last.size() - MAX_REPLACED), last.size()));
        }

        /** La chiave unica, come {@link ProfileItem#id()}. */
        public String id() {
            return category + "/" + key;
        }

        /** L'impronta del valore; {@code "-"} se tolta. */
        public String hash() {
            return ProfileJson.hash(deleted ? null : value);
        }

        /** L'elemento, se la categoria è nota e la voce non è tolta. */
        public java.util.Optional<ProfileItem> item() {
            if (deleted || value == null) {
                return java.util.Optional.empty();
            }
            return ProfileCategory.byId(category).map(c -> new ProfileItem(c, key, label, value));
        }

        /** La voce di un elemento che c'è. */
        public static Entry of(ProfileItem item, long updated) {
            return new Entry(item.category().id(), item.key(), item.label(), updated, false, item.value());
        }
    }

    /**
     * Il contenuto del file.
     *
     * @param machine l'identificativo del computer che l'ha scritto; vuoto in un'esportazione
     * @param machineName il nome scelto per quel computer; vuoto in un'esportazione
     * @param written quando è stato scritto
     * @param entries le voci
     */
    public record Document(String machine, String machineName, Instant written, List<Entry> entries) {
        public Document {
            machine = machine == null ? "" : machine;
            machineName = machineName == null ? "" : machineName;
            entries = List.copyOf(entries);
        }
    }

    /** Perché un file non si legge. */
    public enum Failure {
        /** Non è un file di profilo. */
        NOT_A_PROFILE,
        /** È stato scritto da una versione più recente. */
        NEWER_VERSION,
        /** È cifrato e serve la passphrase. */
        PASSPHRASE_NEEDED,
        /** La passphrase è sbagliata o il file è stato alterato. */
        WRONG_PASSPHRASE
    }

    /** Un file che non si legge, con il motivo. */
    public static final class ProfileFileException extends IOException {
        private static final long serialVersionUID = 1L;
        private final Failure failure;

        public ProfileFileException(Failure failure, String message) {
            super(message);
            this.failure = failure;
        }

        public Failure failure() {
            return failure;
        }
    }

    private ProfileFile() {}

    /** Il documento come testo JSON, in chiaro. */
    static String toJson(Document doc) throws IOException {
        ObjectNode root = ProfileJson.MAPPER.createObjectNode();
        root.put("format", FORMAT);
        root.put("version", VERSION);
        if (!doc.machine().isEmpty()) {
            root.put("machine", doc.machine());
            root.put("machineName", doc.machineName());
        }
        root.put("written", doc.written().toString());
        ArrayNode items = root.putArray("items");
        for (Entry e : doc.entries()) {
            ObjectNode n = items.addObject();
            n.put("category", e.category());
            n.put("key", e.key());
            n.put("label", e.label());
            n.put("updated", e.updated());
            if (e.deleted()) {
                n.put("deleted", true);
            } else {
                n.set("value", e.value());
            }
            if (e.replaced() != null) {
                ArrayNode replaced = n.putArray("replaced");
                e.replaced().forEach(replaced::add);
            }
        }
        return ProfileJson.MAPPER.writeValueAsString(root);
    }

    /**
     * Scrive il documento, in modo atomico.
     *
     * @param passphrase la passphrase per cifrarlo, o {@code null} per scriverlo in chiaro; non viene modificata
     * @param iterations le iterazioni di PBKDF2 ({@link MasterPasswordCrypto#DEFAULT_ITERATIONS})
     */
    public static void write(Path file, Document doc, char[] passphrase, int iterations) throws IOException {
        String json = toJson(doc);
        if (passphrase == null) {
            writeAtomic(file, json);
            return;
        }
        byte[] salt = MasterPasswordCrypto.newSalt();
        char[] plain = json.toCharArray();
        try {
            SecretKey key = MasterPasswordCrypto.derive(passphrase, salt, iterations);
            char[] sealed = MasterPasswordCrypto.encrypt(key, AAD, plain);
            ObjectNode root = ProfileJson.MAPPER.createObjectNode();
            root.put("format", FORMAT);
            root.put("version", VERSION);
            ObjectNode enc = root.putObject("encryption");
            enc.put("kdf", MasterPasswordCrypto.KDF);
            enc.put("iterations", iterations);
            enc.put("salt", Base64.getEncoder().encodeToString(salt));
            enc.put("cipher", "AES-256-GCM");
            root.put("data", new String(sealed));
            writeAtomic(file, ProfileJson.MAPPER.writeValueAsString(root));
        } catch (GeneralSecurityException e) {
            throw new IOException(I18n.t("profile.file.encryptFailed", e.getMessage()), e);
        } finally {
            Arrays.fill(plain, '\0');
        }
    }

    private static void writeAtomic(Path file, String text) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path tmp = Files.createTempFile(parent, file.getFileName().toString(), ".tmp");
        try {
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** Vero se il file è un profilo cifrato: per chiedere la passphrase prima di leggerlo. */
    public static boolean encrypted(Path file) throws IOException {
        JsonNode root = header(file);
        return root.has("encryption");
    }

    /** Protegge un profilo più recente prima di riscriverlo, anche se è cifrato. */
    static void checkVersionBeforeReplacing(Path file) throws IOException {
        try {
            header(file);
        } catch (NoSuchFileException e) {
            // Alla prima sincronizzazione il file non c'è ancora.
        } catch (ProfileFileException e) {
            if (e.failure() != Failure.NOT_A_PROFILE) {
                throw e;
            }
        }
    }

    private static JsonNode header(Path file) throws IOException {
        JsonNode root;
        try {
            root = ProfileJson.MAPPER.readTree(Files.readString(file, StandardCharsets.UTF_8));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new ProfileFileException(Failure.NOT_A_PROFILE, I18n.t("profile.file.notJson"));
        }
        if (root == null || !FORMAT.equals(root.path("format").asText())) {
            throw new ProfileFileException(Failure.NOT_A_PROFILE, I18n.t("profile.file.notProfile"));
        }
        if (root.path("version").asInt(0) > VERSION) {
            throw new ProfileFileException(Failure.NEWER_VERSION,
                    I18n.t("profile.file.newer"));
        }
        return root;
    }

    /**
     * Legge il file.
     *
     * @param passphrase la passphrase, se il file è cifrato; {@code null} altrimenti. Non viene modificata
     * @throws ProfileFileException se non è un profilo, è più recente, o la passphrase manca o è sbagliata
     */
    public static Document read(Path file, char[] passphrase) throws IOException {
        JsonNode root = header(file);
        if (root.has("encryption")) {
            if (passphrase == null || passphrase.length == 0) {
                throw new ProfileFileException(Failure.PASSPHRASE_NEEDED, I18n.t("profile.file.needsPassphrase"));
            }
            JsonNode enc = root.get("encryption");
            if (!MasterPasswordCrypto.KDF.equals(enc.path("kdf").asText())) {
                throw new ProfileFileException(Failure.NEWER_VERSION, I18n.t("profile.file.unknownCipher"));
            }
            char[] plain = null;
            try {
                byte[] salt = Base64.getDecoder().decode(enc.path("salt").asText(""));
                int iterations = enc.path("iterations").asInt(0);
                if (iterations < 1 || iterations > 10_000_000) {
                    throw new ProfileFileException(Failure.NOT_A_PROFILE, I18n.t("profile.file.badIterations"));
                }
                SecretKey key = MasterPasswordCrypto.derive(passphrase, salt, iterations);
                plain = MasterPasswordCrypto.decrypt(key, AAD, root.path("data").asText("").toCharArray());
                root = ProfileJson.MAPPER.readTree(new String(plain));
            } catch (GeneralSecurityException | IllegalArgumentException e) {
                throw new ProfileFileException(Failure.WRONG_PASSPHRASE,
                        I18n.t("profile.file.wrongPassphrase"));
            } finally {
                if (plain != null) {
                    Arrays.fill(plain, '\0');
                }
            }
            if (root == null || !FORMAT.equals(root.path("format").asText())) {
                throw new ProfileFileException(Failure.NOT_A_PROFILE, I18n.t("profile.file.notProfile"));
            }
        }
        List<Entry> entries = new ArrayList<>();
        for (JsonNode n : root.path("items")) {
            String category = n.path("category").asText("");
            String key = n.path("key").asText("");
            if (category.isEmpty() || key.isEmpty()) {
                continue;
            }
            boolean deleted = n.path("deleted").asBoolean(false);
            JsonNode value = n.get("value");
            if (!deleted && value == null) {
                continue;
            }
            List<String> replaced = null;
            if (n.path("replaced").isArray()) {
                replaced = new ArrayList<>();
                for (JsonNode version : n.path("replaced")) {
                    replaced.add(version.asText());
                }
            }
            entries.add(new Entry(category, key, n.path("label").asText(key), n.path("updated").asLong(0), deleted,
                    deleted ? null : value, replaced));
        }
        Instant written;
        try {
            written = Instant.parse(root.path("written").asText(""));
        } catch (java.time.format.DateTimeParseException e) {
            written = Instant.EPOCH;
        }
        return new Document(root.path("machine").asText(""), root.path("machineName").asText(""), written, entries);
    }
}
