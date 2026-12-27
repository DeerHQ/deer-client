package deer.client.platform;

import java.net.URI;
import java.nio.file.Path;

/** Integrazione con il desktop: aprire un indirizzo o un file con l'applicazione predefinita. */
public interface DesktopIntegration {

    void browse(URI uri) throws Exception;

    void open(Path file) throws Exception;
}
