package deer.client.platform;

import deer.client.core.Secret;
import java.util.Optional;

/**
 * Archivio delle credenziali del sistema operativo: Windows Credential
 * Manager, portachiavi di macOS, Secret Service su Linux. Un'implementazione
 * non scrive mai un segreto in chiaro su disco né negli argomenti di un
 * processo.
 */
public interface CredentialStore {

    /**
     * Nome in italiano, per esempio «Portachiavi di macOS», per i log. Nell'interfaccia
     * il nome si traduce a partire da {@link #id()}.
     */
    String displayName();

    /**
     * Identificatore stabile dell'archivio, che l'interfaccia usa per tradurne il nome:
     * {@code macos-keychain}, {@code windows-credentials}, {@code secret-service},
     * {@code session}. Vuoto per un archivio che non ha un nome tradotto.
     */
    default String id() {
        return "";
    }

    /** Vero se l'archivio si può usare su questo computer. */
    boolean isAvailable();

    void store(String key, Secret secret) throws CredentialException;

    Optional<Secret> read(String key) throws CredentialException;

    void delete(String key) throws CredentialException;
}
