package deer.client.app.tools;

import deer.client.ai.AiConfig;
import deer.client.ai.AiProviderKind;
import deer.client.connections.CredentialKeys;
import deer.client.core.ConnectionProfile;
import deer.client.core.NetworkProfile;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Tutte le chiavi dell'archivio credenziali che l'applicazione può aver
 * scritto, per riscriverle quando si attiva, cambia o toglie la password
 * principale. Chi aggiunge un segreto salvato con una chiave nuova la
 * aggiunge qui; le chiavi scritte con la password principale attiva le
 * ricorda comunque {@code master-password.json}.
 */
public final class SecurityKeys {
    private SecurityKeys() {}

    /** Le chiavi di connessioni, profili di rete e chiavi dell'assistente AI. */
    public static List<String> collect(List<ConnectionProfile> connections, List<NetworkProfile> networks) {
        Set<String> keys = new LinkedHashSet<>();
        for (ConnectionProfile p : connections) {
            keys.addAll(CredentialKeys.all(p));
        }
        for (NetworkProfile n : networks) {
            keys.addAll(CredentialKeys.all(n));
        }
        for (AiProviderKind k : AiProviderKind.values()) {
            keys.add(AiConfig.credentialKey(k));
        }
        // La passphrase della cartella sincronizzata del profilo.
        keys.add(deer.client.app.sync.SyncSettings.PASSPHRASE_KEY);
        return List.copyOf(keys);
    }
}
