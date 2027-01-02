package deer.client.db;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Un formato di file di connessioni scritto da un altro strumento. Legge il
 * testo del file e restituisce le connessioni trovate, senza eseguire né
 * aprire nulla. Un file malformato dà {@link IOException} con un messaggio
 * da mostrare; una voce malformata si salta e lo dice in
 * {@link ImportedConnection#notes()}.
 */
public interface ConnectionFileFormat {

    /** Che cosa contiene il file. */
    enum Kind {
        /** Connessioni da proporre come profili nuovi. */
        CONNECTIONS,
        /**
         * Solo password, da abbinare ai profili che esistono già (server,
         * porta, database, utente; {@code *} vale per tutti).
         */
        PASSWORDS
    }

    /** Identificatore stabile, per esempio {@code dbeaver}. */
    String id();

    /** Nome mostrato. */
    String displayName();

    /** Che cosa contiene. */
    default Kind kind() {
        return Kind.CONNECTIONS;
    }

    /** I nomi o i modelli ({@code *.xml}) dei file del formato, per il selettore. */
    List<String> filePatterns();

    /**
     * Dove lo strumento tiene di solito il file su questo computer, se lo si
     * sa; il file può non esistere.
     *
     * @param home la cartella dell'utente
     */
    default Optional<Path> defaultLocation(Path home) {
        return Optional.empty();
    }

    /**
     * Legge le connessioni dal testo del file.
     *
     * @param content il testo del file
     * @return le connessioni, nell'ordine del file
     * @throws IOException se il file non è del formato
     */
    List<ImportedConnection> parse(String content) throws IOException;

    /**
     * Le voci del file che non si riconoscono e quindi non arrivano da {@code parse}, per il rapporto.
     *
     * @param content il file, già letto bene da {@code parse}
     * @return i nomi delle voci saltate
     */
    default java.util.List<String> unrecognized(String content) {
        return java.util.List.of();
    }
}
