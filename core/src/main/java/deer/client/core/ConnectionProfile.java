package deer.client.core;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Profilo di connessione salvato. Non contiene mai la password: quella sta
 * nell'archivio credenziali del sistema operativo, sotto {@link #credentialKey()}.
 *
 * @param id identificatore stabile
 * @param name nome mostrato
 * @param driverId driver, per esempio {@code postgresql}
 * @param host server, vuoto per i database su file
 * @param port porta, 0 per quella predefinita del driver
 * @param database nome del database, service name Oracle o percorso del file SQLite
 * @param user utente
 * @param customUrl URL JDBC scritto a mano, vuoto per costruirlo dai campi
 * @param properties proprietà JDBC aggiuntive, senza segreti
 * @param environment ambiente
 * @param folder cartella del navigator, vuota per la radice
 * @param readOnly connessione in sola lettura
 * @param autoCommit auto-commit all'apertura
 * @param savePassword vero se la password va salvata nell'archivio del sistema
 * @param options impostazioni avanzate (SSH, proxy, SSL, avvio, transazioni, driver);
 *     {@code null} vale {@link ConnectionOptions#DEFAULTS}, così i file scritti
 *     prima che esistessero si leggono ancora
 */
public record ConnectionProfile(
        String id,
        String name,
        String driverId,
        String host,
        int port,
        String database,
        String user,
        String customUrl,
        Map<String, String> properties,
        Environment environment,
        String folder,
        boolean readOnly,
        boolean autoCommit,
        boolean savePassword,
        ConnectionOptions options) {

    @JsonCreator
    public ConnectionProfile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(driverId, "driverId");
        name = name == null || name.isBlank() ? "Connessione" : name.strip();
        host = nullToEmpty(host).strip();
        database = nullToEmpty(database).strip();
        user = nullToEmpty(user).strip();
        customUrl = nullToEmpty(customUrl).strip();
        folder = nullToEmpty(folder).strip();
        properties = properties == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(properties));
        environment = environment == null ? Environment.DEV : environment;
        options = options == null ? ConnectionOptions.DEFAULTS : options;
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("porta fuori intervallo: " + port);
        }
    }

    /**
     * Il profilo senza impostazioni avanzate: la forma usata prima di
     * {@link ConnectionOptions}.
     */
    public ConnectionProfile(String id, String name, String driverId, String host, int port, String database,
            String user, String customUrl, Map<String, String> properties, Environment environment, String folder,
            boolean readOnly, boolean autoCommit, boolean savePassword) {
        this(id, name, driverId, host, port, database, user, customUrl, properties, environment, folder, readOnly,
                autoCommit, savePassword, ConnectionOptions.DEFAULTS);
    }

    /** Un profilo nuovo con un identificatore casuale. */
    public static ConnectionProfile create(String name, String driverId) {
        return new ConnectionProfile(UUID.randomUUID().toString(), name, driverId, "", 0, "", "", "",
                Map.of(), Environment.DEV, "", false, true, false);
    }

    /** Chiave della password nell'archivio credenziali. */
    public String credentialKey() {
        return "connection:" + id;
    }

    /**
     * Chiave della password SSH o della passphrase della chiave privata
     * nell'archivio credenziali.
     */
    public String sshCredentialKey() {
        return "ssh:" + id;
    }

    public ConnectionProfile withId(String newId) {
        return new ConnectionProfile(newId, name, driverId, host, port, database, user, customUrl, properties,
                environment, folder, readOnly, autoCommit, savePassword, options);
    }

    public ConnectionProfile withName(String newName) {
        return new ConnectionProfile(id, newName, driverId, host, port, database, user, customUrl, properties,
                environment, folder, readOnly, autoCommit, savePassword, options);
    }

    /** Copia con un altro database, o un altro file. */
    public ConnectionProfile withDatabase(String newDatabase) {
        return new ConnectionProfile(id, name, driverId, host, port, newDatabase, user, customUrl, properties,
                environment, folder, readOnly, autoCommit, savePassword, options);
    }

    /** Copia in sola lettura, o no: la usa la policy dell'amministratore. */
    public ConnectionProfile withReadOnly(boolean newReadOnly) {
        return new ConnectionProfile(id, name, driverId, host, port, database, user, customUrl, properties,
                environment, folder, newReadOnly, autoCommit, savePassword, options);
    }

    /** Copia con altre impostazioni avanzate. */
    public ConnectionProfile withOptions(ConnectionOptions newOptions) {
        return new ConnectionProfile(id, name, driverId, host, port, database, user, customUrl, properties,
                environment, folder, readOnly, autoCommit, savePassword, newOptions);
    }

    /**
     * Copia che punta a un altro server e porta, con lo stesso id: serve a
     * passare da un tunnel locale. Un URL scritto a mano si riscrive
     * sostituendo {@code //server:porta} con il nuovo indirizzo.
     */
    public ConnectionProfile withEndpoint(String newHost, int newPort) {
        String url = customUrl;
        if (!url.isEmpty() && !host.isEmpty()) {
            String target = "//" + newHost + ":" + newPort;
            String withPort = "//" + host + ":" + port;
            if (port > 0 && url.contains(withPort)) {
                url = url.replace(withPort, target);
            } else if (url.contains("//" + host)) {
                url = url.replaceFirst(java.util.regex.Pattern.quote("//" + host) + "(:\\d+)?", target);
            } else if (url.contains("@" + host)) {
                url = url.replaceFirst(java.util.regex.Pattern.quote("@" + host) + "(:\\d+)?",
                        "@" + newHost + ":" + newPort);
            }
        }
        return new ConnectionProfile(id, name, driverId, newHost, newPort, database, user, url, properties,
                environment, folder, readOnly, autoCommit, savePassword, options);
    }

    /**
     * Vero se i due profili aprono la stessa connessione con le stesse protezioni: cambiano al più
     * il nome, la cartella e il salvataggio della password.
     */
    public boolean opensLike(ConnectionProfile other) {
        return equals(new ConnectionProfile(other.id, name, other.driverId, other.host, other.port, other.database,
                other.user, other.customUrl, other.properties, other.environment, folder, other.readOnly,
                other.autoCommit, savePassword, other.options));
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
