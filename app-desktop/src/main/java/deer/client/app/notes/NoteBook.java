package deer.client.app.notes;

import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.analysis.keys.ObjectRename;
import deer.client.app.I18n;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Le note sugli oggetti di più connessioni, in un file JSON: quello del
 * progetto condiviso ({@value #PROJECT_FILE}, accanto a
 * {@code deer-client.project.json}, che viaggia con Git) o quello locale di
 * chi non ha un progetto. Le connessioni e le note si scrivono in ordine,
 * una per oggetto, perché un diff di Git resti leggibile e due persone che
 * annotano oggetti diversi non si pestino i piedi.
 *
 * <pre>{@code
 * {
 *   "format": 1,
 *   "connections": {
 *     "negozio-dev": [
 *       { "schema": "public", "table": "ordini", "column": "importo", "note": "In euro, **IVA inclusa**." }
 *     ]
 *   }
 * }
 * }</pre>
 *
 * Non è sicura tra thread: la protegge {@link ObjectNotes}.
 */
public final class NoteBook {
    /** Il nome del file delle note nella cartella del progetto condiviso. */
    public static final String PROJECT_FILE = "deer-client.notes.json";
    /** La versione del formato che questo client scrive e legge. */
    public static final int FORMAT = 1;
    /** I caratteri al massimo di una nota: è documentazione, non un archivio. */
    public static final int MAX_NOTE_CHARS = 20_000;

    private static final ObjectMapper JSON = JsonFileStore.newMapper();
    /**
     * A capo sempre con {@code \n}: Jackson di suo usa quello del sistema, e su
     * Windows il file, che viaggia con Git, cambierebbe in ogni riga.
     */
    private static final ObjectWriter WRITER = JSON.writer(new DefaultPrettyPrinter()
            .withObjectIndenter(new DefaultIndenter("  ", "\n")));

    private final Map<String, NavigableMap<NoteKey, String>> notes = new TreeMap<>();

    /** Un quaderno vuoto. */
    public NoteBook() {}

    /** Legge un file; se non c'è, il quaderno è vuoto. */
    public static NoteBook read(Path file) throws IOException {
        NoteBook book = new NoteBook();
        if (!Files.isRegularFile(file)) {
            return book;
        }
        JsonNode root = JSON.readTree(file.toFile());
        if (root == null || root.isMissingNode() || root.isNull()) {
            return book;
        }
        if (!root.isObject()) {
            throw new IOException(I18n.t("notes.notObject", file.getFileName()));
        }
        if (root.path("format").asInt(FORMAT) > FORMAT) {
            throw new IOException(I18n.t("notes.newer", file.getFileName()));
        }
        root.path("connections").properties().forEach(e -> {
            for (JsonNode n : e.getValue()) {
                String text = n.path("note").asText("");
                if (!text.isBlank()) {
                    book.put(e.getKey(), new NoteKey(n.path("schema").asText(""), n.path("table").asText(""),
                            n.path("column").asText("")), text);
                }
            }
        });
        return book;
    }

    /** Scrive il file, in modo atomico. */
    public void write(Path file) throws IOException {
        ObjectNode root = JSON.createObjectNode();
        root.put("format", FORMAT);
        ObjectNode connections = root.putObject("connections");
        notes.forEach((id, map) -> {
            if (map.isEmpty()) {
                return;
            }
            ArrayNode list = connections.putArray(id);
            map.forEach((k, text) -> {
                ObjectNode n = list.addObject();
                if (!k.schema().isEmpty()) {
                    n.put("schema", k.schema());
                }
                if (!k.table().isEmpty()) {
                    n.put("table", k.table());
                }
                if (!k.column().isEmpty()) {
                    n.put("column", k.column());
                }
                n.put("note", text);
            });
        });
        Path parent = file.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path tmp = Files.createTempFile(parent, file.getFileName().toString(), ".tmp");
        try {
            Files.writeString(tmp, WRITER.writeValueAsString(root) + "\n",
                    StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** Il testo come si scrive nel file: senza spazi intorno, a capo con {@code \n}. */
    static String clean(String text) {
        return text == null ? "" : text.strip().replace("\r\n", "\n");
    }

    /**
     * Mette o toglie una nota.
     *
     * @param text il testo in Markdown; vuoto per togliere la nota
     */
    public void put(String connectionId, NoteKey key, String text) {
        String clean = clean(text);
        if (clean.length() > MAX_NOTE_CHARS) {
            throw new IllegalArgumentException(I18n.t("notes.tooLong", String.valueOf(MAX_NOTE_CHARS)));
        }
        if (clean.isEmpty()) {
            NavigableMap<NoteKey, String> map = notes.get(connectionId);
            if (map != null) {
                map.remove(key);
                if (map.isEmpty()) {
                    notes.remove(connectionId);
                }
            }
            return;
        }
        notes.computeIfAbsent(connectionId, k -> new TreeMap<>()).put(key, clean);
    }

    /**
     * Porta le note sui nomi nuovi. Se il nome nuovo ne ha già una, rimasta da un oggetto che non c'è più,
     * vale quella che arriva.
     *
     * @return falso se la rinomina non ne riguarda nessuna
     */
    public boolean rename(String connectionId, ObjectRename rename) {
        NavigableMap<NoteKey, String> map = notes.getOrDefault(connectionId, new TreeMap<>());
        Map<NoteKey, String> moved = new TreeMap<>();
        for (NoteKey k : List.copyOf(map.keySet())) {
            // Con un solo schema rinominato la nota del database, che non ha schema, resta dov'è.
            boolean covered = k.level() != NoteKey.Level.DATABASE && rename.covers(k.schema(), k.table());
            NoteKey now = !covered ? k : new NoteKey(rename.newSchema(), rename.tableNow(k.table()),
                    rename.column(k.column()));
            if (!now.equals(k)) {
                moved.put(now, map.remove(k));
            }
        }
        map.putAll(moved);
        return !moved.isEmpty();
    }

    /** La nota di un oggetto, senza distinguere le maiuscole nella ricerca di ripiego. */
    public Optional<String> get(String connectionId, NoteKey key) {
        return get(connectionId, key, false);
    }

    /**
     * La nota di un oggetto. Cerca prima la chiave esatta, poi secondo le regole dei nomi del motore.
     * Se lo schema manca da una delle due parti, accetta l'unica nota di un oggetto con lo stesso nome.
     */
    Optional<String> get(String connectionId, NoteKey key, boolean caseSensitive) {
        NavigableMap<NoteKey, String> map = notes.get(connectionId);
        if (map == null || map.isEmpty()) {
            return Optional.empty();
        }
        String exact = map.get(key);
        if (exact != null) {
            return Optional.of(exact);
        }
        String found = null;
        int sameName = 0;
        for (Map.Entry<NoteKey, String> e : map.entrySet()) {
            NoteKey k = e.getKey();
            if (k.level() != key.level() || !eq(k.table(), key.table(), caseSensitive)
                    || !eq(k.column(), key.column(), caseSensitive)) {
                continue;
            }
            if (key.level() == NoteKey.Level.SCHEMA || key.level() == NoteKey.Level.DATABASE) {
                if (eq(k.schema(), key.schema(), caseSensitive)) {
                    return Optional.of(e.getValue());
                }
                continue;
            }
            if (eq(k.schema(), key.schema(), caseSensitive)) {
                return Optional.of(e.getValue());
            }
            // Un'altra tabella con lo stesso nome in un altro schema non è questa: vale solo se uno dei due non lo dice.
            if (k.schema().isEmpty() || key.schema().isEmpty()) {
                found = e.getValue();
                sameName++;
            }
        }
        return sameName == 1 ? Optional.of(found) : Optional.empty();
    }

    /** Le note di una connessione, in ordine. */
    public NavigableMap<NoteKey, String> all(String connectionId) {
        NavigableMap<NoteKey, String> map = notes.get(connectionId);
        return map == null ? Collections.emptyNavigableMap() : Collections.unmodifiableNavigableMap(map);
    }

    /** Le connessioni con almeno una nota. */
    public List<String> connections() {
        return new ArrayList<>(notes.keySet());
    }

    /** Vero se non ci sono note. */
    public boolean isEmpty() {
        return notes.isEmpty();
    }

    private static boolean eq(String a, String b, boolean caseSensitive) {
        return a.equals(b) || (!caseSensitive && a.toLowerCase(Locale.ROOT).equals(b.toLowerCase(Locale.ROOT)));
    }
}
