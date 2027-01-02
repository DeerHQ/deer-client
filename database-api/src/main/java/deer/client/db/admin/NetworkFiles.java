package deer.client.db.admin;

import deer.client.db.ImportedConnection;
import java.util.Optional;

/** Quello che il plugin sa dei suoi file di rete. */
public interface NetworkFiles {
    /** Dove si ferma la connessione a un alias. */
    enum Probe {
        UNREACHABLE, NO_LISTENER, UNKNOWN_SERVICE, REACHABLE
    }

    /** La riga del primo errore di sintassi, o 0 se il testo è a posto. */
    int errorLine(String text);

    /** L'indirizzo a cui porta un alias, se il testo lo definisce. */
    Optional<ImportedConnection> alias(String text, String alias);

    /** Prova l'indirizzo senza credenziali. Aspetta la rete: non chiamare dal thread dell'interfaccia. */
    Probe probe(ImportedConnection target);

    /** L'URL che risolve un nome su una directory LDAP. */
    String ldapUrl(String server, int port, String base, String name);

    /** L'URL di un alias con i file di rete e il wallet nella cartella. */
    String walletUrl(String folder, String alias);

    /**
     * Le proprietà del driver per un file di chiavi del pacchetto che si apre
     * con la password; vuote se nella cartella non c'è. La password non c'è.
     */
    default java.util.Map<String, String> walletStore(String folder) {
        return java.util.Map.of();
    }

    /** Gli alias definiti nel testo di un file di rete. */
    java.util.List<String> aliases(String text);
}
