package deer.client.db;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Ciò che un plugin dice di sé per riconoscere una connessione scritta da
 * altri (un URL, un tipo di un altro strumento, un'immagine Docker, un file)
 * e per gestire una password scaduta. Fa parte di {@link DatabasePlugin}:
 * ogni metodo ha un valore predefinito che non riconosce niente, e il plugin
 * lo sovrascrive con i nomi del suo motore. Fuori da {@code drivers/} nessuno
 * nomina un motore: chi importa o scopre connessioni chiede ai plugin.
 */
public interface ConnectionTraits {

    /** Identificatore stabile del plugin. */
    String id();

    /** Porta predefinita, 0 per i database su file. */
    int defaultPort();

    /** Vero se il database è un file locale. */
    boolean fileBased();

    // ---------------------------------------------------------------------
    // Riconoscere una connessione

    /**
     * Gli inizi degli URL JDBC che il plugin sa aprire, in minuscolo, per
     * esempio {@code jdbc:esempio:}. Vuota se il plugin non ne riconosce.
     */
    default List<String> urlPrefixes() {
        return List.of();
    }

    /**
     * Vero se il plugin sa aprire l'URL JDBC: il predefinito guarda
     * {@link #urlPrefixes()} senza distinguere maiuscole e minuscole.
     *
     * @param url l'URL JDBC
     */
    default boolean acceptsUrl(String url) {
        if (url == null) {
            return false;
        }
        String u = url.strip().toLowerCase(Locale.ROOT);
        return urlPrefixes().stream().anyMatch(u::startsWith);
    }

    /**
     * I nomi con cui altri strumenti e gli URL non JDBC chiamano questo
     * motore, in minuscolo: gli id dei driver di altri client, gli schemi
     * degli URL delle variabili d'ambiente ({@code esempio://utente@server/db}).
     * Vuota se nessuno.
     */
    default List<String> knownNames() {
        return List.of();
    }

    /**
     * Le immagini Docker ufficiali o diffuse del motore, senza registro né
     * tag e in minuscolo, per esempio {@code esempio} o {@code fornitore/esempio}.
     */
    default List<String> dockerImages() {
        return List.of();
    }

    /** Le estensioni dei file di un database su file, senza il punto e in minuscolo. */
    default List<String> fileExtensions() {
        return List.of();
    }

    /**
     * Il file che il motore usa davvero per il percorso scritto in un profilo: uno che aggiunge la sua estensione
     * dice il nome completo.
     */
    default java.nio.file.Path databaseFile(java.nio.file.Path chosen) {
        return chosen;
    }

    /** Le porte su cui cercare il motore in locale: la predefinita, se c'è. */
    default List<Integer> discoveryPorts() {
        return defaultPort() > 0 ? List.of(defaultPort()) : List.of();
    }

    /**
     * I formati di file di connessioni propri del motore che il plugin sa
     * leggere (per esempio il file delle connessioni di uno strumento del
     * motore). Vuota se nessuno.
     */
    default List<ConnectionFileFormat> connectionFileFormats() {
        return List.of();
    }

    // ---------------------------------------------------------------------
    // Password scaduta

    /**
     * Vero se l'errore d'apertura dice che la password è scaduta e va
     * cambiata. Il predefinito non lo riconosce mai.
     *
     * @param sqlState lo SQLState dell'errore, o {@code null}
     * @param vendorCode il codice d'errore del motore
     * @param message il messaggio, o {@code null}
     */
    default boolean passwordExpired(String sqlState, int vendorCode, String message) {
        return false;
    }

    /**
     * Le proprietà del driver con cui aprire una connessione per cambiare una
     * password scaduta: per i driver che cambiano la password all'accesso, o
     * che aprono una sessione limitata in cui si può solo cambiarla. Il
     * predefinito non ne ha.
     *
     * @param newPassword la password nuova; l'array resta di chi chiama
     * @return le proprietà da aggiungere a quelle dell'apertura
     */
    default Map<String, String> changePasswordProperties(char[] newPassword) {
        return Map.of();
    }

    /**
     * L'istruzione da eseguire nella connessione aperta con
     * {@link #changePasswordProperties(char[])} per cambiare la password
     * dell'utente. Vuota se basta l'apertura, o se il motore non ha un modo.
     *
     * @param user l'utente
     * @param newPassword la password nuova
     * @return l'istruzione, che contiene la password: non va mai scritta nei log
     */
    default Optional<String> changePasswordSql(String user, char[] newPassword) {
        return Optional.empty();
    }

    /** Vero se il plugin sa cambiare una password scaduta. */
    default boolean canChangeExpiredPassword() {
        return !changePasswordProperties(new char[] {'x'}).isEmpty()
                || changePasswordSql("x", new char[] {'x'}).isPresent();
    }
}
