package deer.client.platform.macos;

import deer.client.platform.CredentialStore;
import deer.client.platform.CredentialStoreProvider;
import deer.client.platform.OperatingSystem;

public final class MacCredentialStoreProvider implements CredentialStoreProvider {
    @Override
    public boolean supports(OperatingSystem os) {
        return os == OperatingSystem.MACOS;
    }

    @Override
    public CredentialStore create() {
        return new MacKeychainCredentialStore();
    }
}
