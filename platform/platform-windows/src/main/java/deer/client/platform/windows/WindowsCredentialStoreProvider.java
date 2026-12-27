package deer.client.platform.windows;

import deer.client.platform.CredentialStore;
import deer.client.platform.CredentialStoreProvider;
import deer.client.platform.OperatingSystem;

public final class WindowsCredentialStoreProvider implements CredentialStoreProvider {
    @Override
    public boolean supports(OperatingSystem os) {
        return os == OperatingSystem.WINDOWS;
    }

    @Override
    public CredentialStore create() {
        return new WindowsCredentialStore();
    }
}
