package deer.client.db.admin;

import deer.client.db.ImportedConnection;
import java.util.Optional;

/** Quello che il plugin sa dei suoi file di rete. */
public interface NetworkFiles {
    /** La riga del primo errore di sintassi, o 0 se il testo è a posto. */
    int errorLine(String text);

    /** L'indirizzo a cui porta un alias, se il testo lo definisce. */
    Optional<ImportedConnection> alias(String text, String alias);
}
