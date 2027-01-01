package deer.client.app.sqleditor;

import deer.client.app.save.WriteBehind;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le preferenze dell'esecuzione nell'editor SQL, in {@code execution.json}
 * nella cartella di configurazione: le soglie degli avvisi prima di
 * eseguire e quando avvisare della fine di una query lunga.
 *
 * @param affectedRowsWarning oltre quante righe stimate un {@code UPDATE}, {@code DELETE} o
 *     {@code MERGE} chiede conferma; 0 spegne l'avviso
 * @param tableRowsWarning oltre quante righe stimate di una tabella una lettura senza limite
 *     chiede conferma; 0 spegne l'avviso
 * @param selectLimit il limite proposto per una lettura senza limite
 * @param longQuerySeconds dopo quanti secondi una query è lunga e la sua fine si notifica; 0 mai
 * @param desktopNotifications notifica anche sul desktop, se la finestra non ha il fuoco e il sistema lo permette
 */
public record ExecutionPreferences(long affectedRowsWarning, long tableRowsWarning, int selectLimit,
        int longQuerySeconds, Boolean desktopNotifications, Integer blockingSeconds) {
    private static final Logger LOG = LoggerFactory.getLogger(ExecutionPreferences.class);
    private static final String FILE = "execution.json";
    private static volatile ExecutionPreferences current;

    /** Senza la soglia delle attese, quella predefinita. */
    public ExecutionPreferences(long affectedRowsWarning, long tableRowsWarning, int selectLimit,
            int longQuerySeconds, Boolean desktopNotifications) {
        this(affectedRowsWarning, tableRowsWarning, selectLimit, longQuerySeconds, desktopNotifications, null);
    }

    /** Dopo quanti secondi si controlla che cosa aspetta un'istruzione; 0 spegne il controllo. */
    public int blockingThreshold() {
        return blockingSeconds == null ? 5 : Math.max(0, Math.min(blockingSeconds, 3600));
    }

    /** I valori predefiniti. */
    public static ExecutionPreferences defaults() {
        return new ExecutionPreferences(10_000, 100_000, 1000, 10, true);
    }

    /**
     * I valori nei limiti: niente negativi, un limite almeno di una riga.
     *
     * @return le preferenze corrette
     */
    public ExecutionPreferences normalized() {
        return new ExecutionPreferences(Math.max(0, affectedRowsWarning), Math.max(0, tableRowsWarning),
                selectLimit < 1 ? 1000 : Math.min(selectLimit, 10_000_000), Math.max(0, Math.min(longQuerySeconds,
                        86_400)), desktopNotifications == null || desktopNotifications,
                blockingSeconds == null ? null : blockingThreshold());
    }

    /**
     * Vero se si notifica anche sul desktop.
     *
     * @return il valore, mai {@code null}
     */
    public boolean desktop() {
        return desktopNotifications == null || desktopNotifications;
    }

    /**
     * Il file delle preferenze.
     *
     * @param configDir la cartella di configurazione
     * @return il file, anche se non c'è ancora
     */
    public static Path file(Path configDir) {
        return configDir.resolve(FILE);
    }

    /**
     * Legge il file, senza cambiare le preferenze in uso.
     *
     * @param configDir la cartella di configurazione
     * @return le preferenze del file; quelle predefinite se non c'è
     * @throws IOException se il file non si legge
     */
    public static ExecutionPreferences read(Path configDir) throws IOException {
        return store(configDir).read().orElse(defaults()).normalized();
    }

    private static JsonFileStore<ExecutionPreferences> store(Path configDir) {
        return new JsonFileStore<>(file(configDir), ExecutionPreferences.class);
    }

    /**
     * Le preferenze salvate nella cartella, lette una volta e poi tenute in memoria: la prima
     * lettura la fa l'avvio dell'app, fuori dal thread JavaFX.
     *
     * @param configDir la cartella di configurazione
     * @return le preferenze; quelle predefinite se il file non c'è o non si legge
     */
    public static ExecutionPreferences load(Path configDir) {
        ExecutionPreferences p = current;
        if (p != null) {
            return p;
        }
        try {
            p = read(configDir);
        } catch (IOException | RuntimeException e) {
            LOG.warn("{} illeggibile, uso le soglie predefinite: {}", FILE, e.getMessage());
            p = defaults();
        }
        current = p;
        return p;
    }

    /**
     * Rende le preferenze quelle in uso, senza scriverle: vengono dal file.
     *
     * @param preferences le preferenze lette
     */
    public static void use(ExecutionPreferences preferences) {
        current = preferences.normalized();
    }

    /**
     * Rende le preferenze quelle in uso, subito, e le scrive in sottofondo.
     *
     * @param writes la coda delle scritture
     * @param configDir la cartella di configurazione
     * @param preferences le preferenze
     * @return finisce quando il file è scritto, con l'errore se non si scrive
     */
    public static CompletableFuture<?> save(WriteBehind writes, Path configDir, ExecutionPreferences preferences) {
        ExecutionPreferences p = preferences.normalized();
        current = p;
        JsonFileStore<ExecutionPreferences> store = store(configDir);
        return writes.save(store.file(), p, value -> {
            store.write(value);
            return true;
        });
    }

    /** Dimentica le preferenze in memoria: la prossima lettura torna al file. */
    static void forget() {
        current = null;
    }
}
