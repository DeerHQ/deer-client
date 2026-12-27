package deer.client.db;

import deer.client.core.Explanation;
import deer.client.core.Secret;
import deer.client.core.SshSettings;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Una connessione letta dal file di un altro strumento, prima di diventare
 * un profilo. Il plugin può essere già noto ({@link #pluginId()}) o da
 * riconoscere da un indizio ({@link #driverHint()}, l'URL); se più plugin
 * vanno bene si chiede all'utente.
 *
 * @param name nome
 * @param pluginId id del plugin, vuoto se va riconosciuto
 * @param driverHint come lo strumento chiama il driver o il motore, in minuscolo; vuoto se non lo dice
 * @param host server; {@code *} in un file di password vale per tutti
 * @param port porta, 0 se non la dice; -1 in un file di password vale per tutte
 * @param database database; {@code *} in un file di password vale per tutti
 * @param user utente; {@code *} in un file di password vale per tutti
 * @param url URL JDBC scritto nel file, vuoto se non c'è
 * @param properties proprietà del driver, senza segreti
 * @param folder cartella in cui lo strumento la mostra
 * @param ssh tunnel SSH, {@link SshSettings#NONE} se non c'è
 * @param notes ciò che non si è potuto importare, da dire all'utente
 * @param password la password, se il file la contiene in chiaro; solo in memoria, {@code null} se no
 */
public record ImportedConnection(String name, String pluginId, String driverHint, String host, int port,
        String database, String user, String url, Map<String, String> properties, String folder, SshSettings ssh,
        List<Explanation> notes, Secret password) {
    public ImportedConnection {
        name = clean(name);
        pluginId = clean(pluginId);
        driverHint = clean(driverHint).toLowerCase(java.util.Locale.ROOT);
        host = clean(host);
        database = clean(database);
        user = clean(user);
        url = clean(url);
        folder = clean(folder);
        properties = properties == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(properties));
        ssh = ssh == null ? SshSettings.NONE : ssh;
        notes = notes == null ? List.of() : List.copyOf(notes);
    }

    /** Una connessione semplice, senza URL, proprietà, tunnel, note né password. */
    public static ImportedConnection of(String name, String pluginId, String driverHint, String host, int port,
            String database, String user) {
        return new ImportedConnection(name, pluginId, driverHint, host, port, database, user, "", Map.of(), "",
                null, List.of(), null);
    }

    /** Vero se il valore vale per tutti, come {@code *} in un file di password. */
    public static boolean wildcard(String value) {
        return "*".equals(value);
    }

    @Override
    public String toString() {
        // La password non compare mai.
        return "ImportedConnection[" + name + ", " + (pluginId.isEmpty() ? driverHint : pluginId) + ", " + host + ":"
                + port + "/" + database + ", " + user + "]";
    }

    private static String clean(String s) {
        return s == null ? "" : s.strip();
    }
}
