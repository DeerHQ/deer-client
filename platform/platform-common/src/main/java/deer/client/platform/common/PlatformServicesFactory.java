package deer.client.platform.common;

import deer.client.platform.Architecture;
import deer.client.platform.CredentialStore;
import deer.client.platform.CredentialStoreProvider;
import deer.client.platform.OperatingSystem;
import deer.client.platform.PlatformServices;
import java.util.ServiceLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Costruisce i servizi del sistema corrente scegliendo l'adapter giusto. */
public final class PlatformServicesFactory {
    private static final Logger LOG = LoggerFactory.getLogger(PlatformServicesFactory.class);

    private PlatformServicesFactory() {}

    public static PlatformServices create() {
        OperatingSystem os = OperatingSystem.current();
        return new PlatformServices(os, Architecture.current(), DirectoryResolver.resolve(), credentials(os),
                new CommandDesktopIntegration(os));
    }

    static CredentialStore credentials(OperatingSystem os) {
        for (CredentialStoreProvider provider : ServiceLoader.load(CredentialStoreProvider.class)) {
            if (provider.supports(os)) {
                CredentialStore store = provider.create();
                if (store.isAvailable()) {
                    LOG.info("Archivio credenziali: {}", store.displayName());
                    return store;
                }
                LOG.warn("Archivio credenziali {} non disponibile su questo computer", store.displayName());
            }
        }
        LOG.warn("Nessun archivio credenziali del sistema: le password restano solo in memoria");
        return new SessionCredentialStore();
    }
}
