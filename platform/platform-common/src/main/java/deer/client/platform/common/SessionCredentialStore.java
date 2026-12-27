package deer.client.platform.common;

import deer.client.core.Secret;
import deer.client.platform.CredentialStore;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ripiego quando il sistema non offre un archivio: tiene le password solo in
 * memoria, fino alla chiusura. Non scrive mai su disco.
 */
public final class SessionCredentialStore implements CredentialStore {
    private final Map<String, char[]> secrets = new ConcurrentHashMap<>();

    @Override
    public String displayName() {
        return "Solo per questa sessione";
    }

    @Override
    public String id() {
        return "session";
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public void store(String key, Secret secret) {
        secrets.put(key, secret.chars());
    }

    @Override
    public Optional<Secret> read(String key) {
        return Optional.ofNullable(secrets.get(key)).map(Secret::of);
    }

    @Override
    public void delete(String key) {
        secrets.remove(key);
    }
}
