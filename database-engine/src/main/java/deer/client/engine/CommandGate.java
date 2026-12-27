package deer.client.engine;

import deer.client.core.ConnectionCommand;
import deer.client.core.ConnectionProfile;

/**
 * Dice se un comando della shell di una connessione è stato approvato
 * dall'utente così com'è scritto. {@link ConnectionFactory} non esegue un
 * comando che il guardiano non approva: senza guardiano non ne esegue
 * nessuno.
 */
@FunctionalInterface
public interface CommandGate {
    /**
     * @param kind l'uso del comando
     * @param profile la connessione che lo possiede
     * @param command il testo esatto
     * @return vero se l'utente ha approvato questo testo per questo uso e questa connessione
     */
    boolean approved(ConnectionCommand.Kind kind, ConnectionProfile profile, String command);
}
