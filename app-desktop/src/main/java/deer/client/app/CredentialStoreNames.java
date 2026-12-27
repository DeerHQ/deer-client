package deer.client.app;

import deer.client.platform.CredentialStore;

/**
 * Il nome dell'archivio delle credenziali nella lingua dell'interfaccia. Il
 * modulo platform non traduce: qui si sceglie la chiave dall'identificatore
 * stabile dell'archivio, e un archivio senza chiave mostra il suo nome.
 */
public final class CredentialStoreNames {
    private CredentialStoreNames() {
    }

    /** Il nome tradotto di {@code store}. */
    public static String of(CredentialStore store) {
        String id = store.id();
        if (id == null || id.isBlank()) {
            return store.displayName();
        }
        String key = "credentials.store." + id;
        String text = I18n.t(key);
        return text.equals(key) ? store.displayName() : text;
    }
}
