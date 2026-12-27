package deer.client.platform.linux;

import deer.client.platform.CredentialStore;
import deer.client.platform.CredentialStoreProvider;
import deer.client.platform.OperatingSystem;

public final class LinuxCredentialStoreProvider implements CredentialStoreProvider {
    @Override
    public boolean supports(OperatingSystem os) {
        return os == OperatingSystem.LINUX;
    }

    @Override
    public CredentialStore create() {
        return new SecretServiceCredentialStore();
    }
}
