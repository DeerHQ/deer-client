package deer.client.engine.discovery;

import deer.client.core.ClearSecrets;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Un database trovato sul computer, da proporre come connessione. La password,
 * se la fonte la scriveva in chiaro (un URL in un file {@code .env}), resta
 * solo in memoria: non entra mai nel profilo né nell'URL, e si salva
 * nell'archivio delle credenziali solo se l'utente lo chiede.
 *
 * @param name nome proposto
 * @param candidates i plugin che possono aprirlo; più d'uno: sceglie l'utente
 * @param host server, vuoto per un file
 * @param port porta, 0 se non si sa
 * @param database database, o percorso del file
 * @param user utente, vuoto se non si sa
 * @param url URL JDBC senza segreti, vuoto se non c'è o se ne conteneva
 * @param origin dove l'ha trovato
 * @param detail il dettaglio della fonte: il file, il container
 * @param password la password trovata, solo in memoria; {@code null} se nessuna
 */
public record Proposal(String name, List<DatabasePlugin> candidates, String host, int port, String database,
        String user, String url, Origin origin, String detail, Secret password) {

    /** Dove si è trovato il database. */
    public enum Origin {
        /** Una porta aperta sul computer. */
        PORT,
        /** Un container Docker in esecuzione. */
        DOCKER,
        /** Un file di database in una cartella. */
        FILE,
        /** Un URL in un file {@code .env}. */
        ENV,
        /** Un servizio o un URL in un file Compose. */
        COMPOSE
    }

    public Proposal {
        name = clean(name);
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
        host = clean(host);
        database = clean(database);
        user = clean(user);
        url = ClearSecrets.inUrl(url) ? "" : clean(url);
        detail = clean(detail);
        if (port < 0 || port > 65_535) {
            port = 0;
        }
    }

    /** Vero se la fonte aveva una password. */
    public boolean hasPassword() {
        return password != null && !password.isEmpty();
    }

    /**
     * Il profilo per il plugin scelto: id nuovo, ambiente di sviluppo, senza
     * password e senza «salva password». L'URL si tiene solo se mancano server
     * e database, cioè se è l'unico modo di aprirlo.
     */
    public ConnectionProfile toProfile(DatabasePlugin plugin) {
        String keptUrl = host.isEmpty() && database.isEmpty() ? url : "";
        return new ConnectionProfile(UUID.randomUUID().toString(), name.isEmpty() ? plugin.displayName() : name,
                plugin.id(), host, port, database, user, keptUrl, Map.of(), Environment.DEV, "", false, true, false);
    }

    @Override
    public String toString() {
        // La password non compare mai.
        return "Proposal[" + name + ", " + origin + ", " + host + ":" + port + "/" + database + ", " + user + "]";
    }

    private static String clean(String s) {
        return s == null ? "" : s.strip();
    }
}
