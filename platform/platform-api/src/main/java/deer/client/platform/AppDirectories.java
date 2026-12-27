package deer.client.platform;

import java.nio.file.Path;

/**
 * Le cartelle dell'applicazione, diverse per ogni sistema: AppData su
 * Windows, Library su macOS, XDG su Linux, oppure una sola cartella nella
 * modalità portatile.
 *
 * @param config configurazione: connessioni, impostazioni
 * @param data dati: cronologia, sessione, driver scaricati
 * @param cache dati che si possono ricostruire
 * @param logs file di log
 * @param portable vero nella modalità portatile
 */
public record AppDirectories(Path config, Path data, Path cache, Path logs, boolean portable) {

    /** Cartella dei driver JDBC scaricati. */
    public Path drivers() {
        return data.resolve("drivers");
    }

    /** Cartella dei plugin esterni, firmati, che l'utente installa (ADR 0008). */
    public Path plugins() {
        return data.resolve("plugins");
    }
}
