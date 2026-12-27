package deer.client.app.sync;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;

/**
 * La scelta della cartella sincronizzata, in {@code sync.json} nella
 * cartella di configurazione. Resta su questo computer: non fa parte del
 * profilo. La passphrase, se c'è, sta nell'archivio del sistema con la
 * chiave {@value #PASSPHRASE_KEY}.
 *
 * @param folder la cartella; vuota se la sincronizzazione è spenta
 * @param machineName il nome di questo computer, come lo vedono gli altri
 * @param encrypted vero se i file della cartella sono cifrati con la passphrase
 * @param auto vero per sincronizzare all'avvio e poi ogni {@value #AUTO_MINUTES} minuti
 */
public record SyncSettings(String folder, String machineName, boolean encrypted, boolean auto) {
    /** Il nome del file nella cartella di configurazione. */
    public static final String FILE_NAME = "sync.json";
    /** La chiave della passphrase nell'archivio delle credenziali. */
    public static final String PASSPHRASE_KEY = "sync:passphrase";
    /** Ogni quanti minuti si sincronizza da solo. */
    public static final int AUTO_MINUTES = 5;

    public SyncSettings {
        folder = folder == null ? "" : folder.strip();
        machineName = machineName == null ? "" : machineName.strip();
    }

    /** Spenta. */
    public static SyncSettings off() {
        return new SyncSettings("", "", false, false);
    }

    /** Vero se c'è una cartella. */
    public boolean enabled() {
        return !folder.isEmpty();
    }

    /** Le scelte della cartella di configurazione; spente se il file non c'è o non si legge. */
    public static SyncSettings load(Path configDir) {
        try {
            return new JsonFileStore<>(configDir.resolve(FILE_NAME), SyncSettings.class).read()
                    .orElseGet(SyncSettings::off);
        } catch (IOException | RuntimeException e) {
            return off();
        }
    }

    /** Scrive le scelte. */
    public void save(Path configDir) throws IOException {
        new JsonFileStore<>(configDir.resolve(FILE_NAME), SyncSettings.class).write(this);
    }
}
