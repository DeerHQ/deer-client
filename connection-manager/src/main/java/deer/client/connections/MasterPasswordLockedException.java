package deer.client.connections;

import deer.client.core.Explanation;
import deer.client.platform.ExplainedCredentialException;

/**
 * Un segreto salvato è cifrato con la password principale e l'utente non
 * l'ha scritta: ha annullato la richiesta, oppure nessuno può chiederla.
 */
public final class MasterPasswordLockedException extends ExplainedCredentialException {
    private static final long serialVersionUID = 1L;

    public MasterPasswordLockedException(Explanation explanation) {
        super(explanation);
    }
}
