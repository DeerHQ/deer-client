package deer.client.app.shell;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.JsonFileStore;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;

/**
 * Le scorciatoie da tastiera dei comandi: quella predefinita di ogni comando
 * e quella che l'utente ha scelto al suo posto. I menu della finestra e le
 * azioni dell'editor SQL chiedono qui la combinazione da usare, così una
 * scorciatoia cambiata vale dappertutto.
 *
 * <p>Un comando si identifica con la chiave del suo testo
 * ({@code menu.run}, {@code editor.format}…). L'editor, che riconosce i tasti
 * da sé, chiede con la combinazione predefinita ({@link #matches}): se un
 * comando con quella combinazione predefinita è stato cambiato, vale quella nuova.
 */
public final class Keymap {
    private static final boolean MAC = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("mac");
    private static final ObjectMapper JSON = JsonFileStore.newMapper();
    private static final Map<String, Command> COMMANDS = new LinkedHashMap<>();
    private static final Map<String, String> OVERRIDES = new LinkedHashMap<>();
    private static final List<Runnable> LISTENERS = new ArrayList<>();

    private Keymap() {}

    /**
     * Un comando con la sua scorciatoia predefinita.
     *
     * @param id la chiave del testo del comando
     * @param label il testo mostrato
     * @param group il menu che lo contiene, per l'elenco
     * @param defaultKey la scorciatoia predefinita, o {@code null}
     */
    public record Command(String id, String label, String group, KeyCombination defaultKey) {}

    /** Le scorciatoie fisse intercettate dalla finestra prima dei comandi configurabili. */
    public enum FixedShortcut {
        NEXT_TAB("menu.nextTab", "Ctrl+Tab"),
        PREVIOUS_TAB("menu.previousTab", "Ctrl+Shift+Tab"),
        NEXT_REGION("shortcuts.nextRegion", "F6"),
        PREVIOUS_REGION("shortcuts.previousRegion", "Shift+F6");

        private final String labelKey;
        private final KeyCombination key;

        FixedShortcut(String labelKey, String key) {
            this.labelKey = labelKey;
            this.key = KeyCombination.keyCombination(key);
        }

        public String labelKey() {
            return labelKey;
        }

        public KeyCombination key() {
            return key;
        }
    }

    static Optional<FixedShortcut> reserved(KeyCombination key) {
        for (FixedShortcut shortcut : FixedShortcut.values()) {
            if (sameKeys(key, shortcut.key(), MAC)) {
                return Optional.of(shortcut);
            }
        }
        return Optional.empty();
    }

    /**
     * Un conflitto: un altro comando usa già la combinazione.
     *
     * @param id il comando che la usa
     * @param label il suo testo
     */
    public record Conflict(String id, String label) {}

    /**
     * Registra un comando. Lo stesso comando in due menu si registra una
     * volta sola: vale la prima scorciatoia predefinita non vuota.
     */
    public static synchronized void register(String id, String label, String group, KeyCombination defaultKey) {
        Command old = COMMANDS.get(id);
        if (old == null || (old.defaultKey() == null && defaultKey != null)) {
            COMMANDS.put(id, new Command(id, label, old == null ? group : old.group(), defaultKey));
        }
    }

    /** I comandi registrati, nell'ordine dei menu. */
    public static synchronized List<Command> commands() {
        return List.copyOf(COMMANDS.values());
    }

    /** Il comando con questa chiave, o {@code null}. */
    public static synchronized Command command(String id) {
        return COMMANDS.get(id);
    }

    /** Carica le scorciatoie scelte dall'utente (da {@code shell.json}). */
    public static synchronized void load(Map<String, String> overrides) {
        OVERRIDES.clear();
        if (overrides != null) {
            overrides.forEach((id, key) -> {
                if (id != null && key != null && validOverride(key)) {
                    OVERRIDES.put(id, key);
                }
            });
        }
        fire();
    }

    /** Le scorciatoie scelte dall'utente, da salvare: comando → combinazione, vuota se tolta. */
    public static synchronized Map<String, String> overrides() {
        return Map.copyOf(OVERRIDES);
    }

    /** Vero se l'utente ha cambiato la scorciatoia del comando. */
    public static synchronized boolean isCustom(String id) {
        return OVERRIDES.containsKey(id);
    }

    /** La scorciatoia in uso per il comando: quella scelta o quella predefinita; {@code null} se non ne ha. */
    public static synchronized KeyCombination effective(String id) {
        String custom = OVERRIDES.get(id);
        if (custom != null) {
            return custom.isEmpty() ? null : parse(custom);
        }
        Command c = COMMANDS.get(id);
        return c == null ? null : c.defaultKey();
    }

    /**
     * La combinazione da usare al posto di una predefinita: se un comando ha
     * questa scorciatoia predefinita e l'utente l'ha cambiata, quella nuova
     * (o {@code null} se l'ha tolta); altrimenti la stessa.
     */
    public static synchronized KeyCombination effectiveForDefault(String defaultKey) {
        KeyCombination k = parse(defaultKey);
        if (k == null) {
            return null;
        }
        for (Command c : COMMANDS.values()) {
            if (k.equals(c.defaultKey()) && OVERRIDES.containsKey(c.id())) {
                return effective(c.id());
            }
        }
        return k;
    }

    /** Vero se il tasto corrisponde alla scorciatoia che oggi prende il posto di quella predefinita. */
    public static boolean matches(String defaultKey, KeyEvent e) {
        KeyCombination k = effectiveForDefault(defaultKey);
        return k != null && k.match(e);
    }

    /** Gli altri comandi che usano già questa combinazione. */
    public static synchronized List<Conflict> conflicts(String id, KeyCombination key) {
        List<Conflict> out = new ArrayList<>();
        if (key == null) {
            return out;
        }
        for (Command c : COMMANDS.values()) {
            if (!c.id().equals(id) && !c.label().equals(labelOf(id)) && sameKeys(key, effective(c.id()), MAC)) {
                out.add(new Conflict(c.id(), c.label()));
            }
        }
        return out;
    }

    /**
     * Vero se si premono gli stessi tasti: {@code Shortcut} è Cmd su macOS e Ctrl altrove, quindi lì
     * {@code Shortcut+Space} e {@code Ctrl+Space} sono la stessa scorciatoia.
     */
    static boolean sameKeys(KeyCombination a, KeyCombination b, boolean mac) {
        if (a == null || b == null || a.equals(b)) {
            return a != null && a.equals(b);
        }
        return a instanceof KeyCodeCombination x && b instanceof KeyCodeCombination y && x.getCode() == y.getCode()
                && x.getShift() == y.getShift() && x.getAlt() == y.getAlt()
                && down(x.getControl(), x, !mac) == down(y.getControl(), y, !mac)
                && down(x.getMeta(), x, mac) == down(y.getMeta(), y, mac);
    }

    private static boolean down(KeyCombination.ModifierValue key, KeyCombination k, boolean isShortcut) {
        return key == KeyCombination.ModifierValue.DOWN
                || isShortcut && k.getShortcut() == KeyCombination.ModifierValue.DOWN;
    }

    private static String labelOf(String id) {
        Command c = COMMANDS.get(id);
        return c == null ? "" : c.label();
    }

    /** Cambia la scorciatoia di un comando; {@code null} la toglie. Uguale alla predefinita, torna predefinita. */
    public static synchronized void set(String id, KeyCombination key) {
        if (reserved(key).isPresent()) {
            return;
        }
        Command c = COMMANDS.get(id);
        if (c != null && (key == null ? c.defaultKey() == null : sameKeys(key, c.defaultKey(), MAC))) {
            OVERRIDES.remove(id);
        } else {
            OVERRIDES.put(id, key == null ? "" : key.getName());
        }
        fire();
    }

    /** Rimette la scorciatoia predefinita di un comando. */
    public static synchronized void reset(String id) {
        OVERRIDES.remove(id);
        fire();
    }

    /** Rimette tutte le scorciatoie predefinite. */
    public static synchronized void resetAll() {
        OVERRIDES.clear();
        fire();
    }

    /** Chiama {@code listener} quando cambia una scorciatoia. */
    public static synchronized void addListener(Runnable listener) {
        LISTENERS.add(listener);
    }

    public static synchronized void removeListener(Runnable listener) {
        LISTENERS.remove(listener);
    }

    private static void fire() {
        for (Runnable r : List.copyOf(LISTENERS)) {
            r.run();
        }
    }

    /** La combinazione scritta come la scrive JavaFX ({@code Shortcut+Shift+F}), o {@code null} se non è valida. */
    public static KeyCombination parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return KeyCombination.keyCombination(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ------------------------------------------------------------ esporta e importa

    /** Le scorciatoie scelte in JSON, ordinate per comando: il file che l'utente esporta. */
    public static synchronized String export() {
        try {
            return JSON.writeValueAsString(Map.of("format", 1, "shortcuts", new TreeMap<>(OVERRIDES)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Legge un file esportato. Le voci con combinazioni non valide o riservate si scartano.
     *
     * @return comando → combinazione (vuota se tolta)
     * @throws IllegalArgumentException se il testo non è un file di scorciatoie
     */
    public static Map<String, String> parseExport(String json) {
        Map<String, Object> root;
        try {
            root = JSON.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e.getOriginalMessage(), e);
        }
        if (root == null || !(root.get("shortcuts") instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("shortcuts");
        }
        Map<String, String> out = new LinkedHashMap<>();
        map.forEach((k, v) -> {
            if (k instanceof String id && v instanceof String key && validOverride(key)) {
                out.put(id, key);
            }
        });
        return out;
    }

    private static boolean validOverride(String key) {
        KeyCombination parsed = parse(key);
        return key.isEmpty() || parsed != null && reserved(parsed).isEmpty();
    }

    /** Solo per le prove: dimentica comandi e scelte. */
    static synchronized void clearForTests() {
        COMMANDS.clear();
        OVERRIDES.clear();
        LISTENERS.clear();
    }
}
