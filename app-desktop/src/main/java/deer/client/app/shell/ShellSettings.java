package deer.client.app.shell;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.app.Fx;
import deer.client.app.save.JsonFileUpdates;
import deer.client.app.save.WriteBehind;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le {@link ShellPrefs} di {@code shell.json} si caricano in memoria all'avvio.
 * Ogni modifica vale subito in memoria e si annuncia a chi ascolta (le
 * finestre aperte, che rifanno barra e scorciatoie). Il file si scrive fuori
 * dal thread di chi cambia, applicando al file aggiornato le modifiche
 * locali più recenti.
 */
public final class ShellSettings {
    private static final Logger LOG = LoggerFactory.getLogger(ShellSettings.class);
    private static final ObjectMapper MAPPER = JsonFileStore.newMapper();
    private static final JsonFileUpdates UPDATES = new JsonFileUpdates();
    /** Il nome del file nella cartella di configurazione. */
    public static final String FILE_NAME = "shell.json";
    private static ShellSettings instance;
    /** Le preferenze lette da {@link #preload}, finché nessuno le apre. */
    private static ShellSettings early;

    private final JsonFileStore<JsonNode> file;
    private final WriteBehind writes;
    /** Stato locale letto all'avvio o scritto per ultimo; poi lo usa solo la coda di scrittura. */
    private JsonNode known;
    private volatile ShellPrefs prefs;
    private final List<Consumer<ShellPrefs>> listeners = new ArrayList<>();

    /**
     * Le preferenze in questo file.
     *
     * @param path il file {@code shell.json}, o {@code null} per tenerle solo in memoria
     * @param writes chi scrive il file; senza file non serve
     */
    public ShellSettings(Path path, WriteBehind writes) {
        this.file = path == null ? null : new JsonFileStore<>(path, JsonNode.class);
        this.writes = writes;
        ShellPrefs read;
        try {
            JsonNode disk = file == null ? null : file.read().orElse(null);
            read = decode(disk);
        } catch (IOException | RuntimeException e) {
            LOG.warn("shell.json illeggibile, uso i valori predefiniti: {}", e.getMessage());
            read = ShellPrefs.defaults();
        }
        this.prefs = read;
        this.known = MAPPER.valueToTree(prefs);
    }

    /**
     * Legge il file in anticipo, dal thread che prepara l'avvio: la
     * prima {@link #open} trova le preferenze già lette. Se sono già aperte le
     * restituisce, senza rileggerle.
     */
    public static ShellSettings preload(Path configDir, WriteBehind writes) {
        Path path = configDir.resolve(FILE_NAME);
        synchronized (ShellSettings.class) {
            if (instance != null && instance.isOn(path)) {
                return instance;
            }
        }
        ShellSettings read = new ShellSettings(path, writes);
        synchronized (ShellSettings.class) {
            early = read;
        }
        return read;
    }

    /**
     * Le preferenze dell'applicazione: la prima chiamata apre il file nella
     * cartella di configurazione data, le altre restituiscono lo stesso oggetto.
     */
    public static synchronized ShellSettings open(Path configDir, WriteBehind writes) {
        Path path = configDir.resolve(FILE_NAME);
        if (instance == null || !instance.isOn(path)) {
            instance = early != null && early.isOn(path) ? early : new ShellSettings(path, writes);
            Keymap.load(instance.prefs.shortcuts());
        }
        early = null;
        return instance;
    }

    private boolean isOn(Path path) {
        return file != null && file.file().equals(path);
    }

    /** Le preferenze aperte da {@link #open}, o quelle predefinite in memoria se non è stato aperto nulla. */
    public static synchronized ShellSettings current() {
        if (instance == null) {
            instance = new ShellSettings(null, null);
        }
        return instance;
    }

    public ShellPrefs get() {
        return prefs;
    }

    /**
     * Cambia le preferenze in memoria, avvisa chi ascolta e chiede di scrivere
     * il file; un errore di scrittura va nel log.
     */
    public synchronized void update(UnaryOperator<ShellPrefs> change) {
        prefs = change.apply(prefs).normalized();
        if (file != null) {
            writes.save(file.file(), prefs, this::write).whenComplete((done, e) -> {
                if (e != null) {
                    LOG.warn("shell.json non scritto: {}", Fx.message(e));
                }
            });
        }
        for (Consumer<ShellPrefs> l : List.copyOf(listeners)) {
            l.accept(prefs);
        }
    }

    private boolean write(ShellPrefs value) throws IOException {
        JsonNode next = MAPPER.valueToTree(value);
        boolean changed = UPDATES.write(file, known, next, this::readCurrent);
        known = next;
        return changed;
    }

    private JsonNode readCurrent() {
        try {
            JsonNode disk = file.read().orElse(null);
            decode(disk);
            return disk;
        } catch (IOException | RuntimeException e) {
            LOG.warn("shell.json illeggibile, salvo le preferenze correnti: {}", e.getMessage());
            return null;
        }
    }

    private static ShellPrefs decode(JsonNode disk) throws IOException {
        return disk == null || disk.isNull() ? ShellPrefs.defaults()
                : MAPPER.treeToValue(disk, ShellPrefs.class).normalized();
    }

    /** Chiama {@code listener} a ogni modifica. */
    public synchronized void addListener(Consumer<ShellPrefs> listener) {
        listeners.add(listener);
    }

    public synchronized void removeListener(Consumer<ShellPrefs> listener) {
        listeners.remove(listener);
    }
}
