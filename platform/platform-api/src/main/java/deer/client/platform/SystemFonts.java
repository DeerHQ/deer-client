package deer.client.platform;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Prepara i caratteri del sistema prima che parta JavaFX, dove da soli non bastano. Si trova con
 * {@link java.util.ServiceLoader}; dove non serve non c'è un adapter.
 */
public interface SystemFonts {

    boolean supports(OperatingSystem os);

    /**
     * Da chiamare una volta, prima di avviare JavaFX.
     *
     * @param cache una cartella dell'applicazione dove scrivere ciò che serve
     * @throws IOException se non si può preparare: l'applicazione parte con i caratteri del sistema
     */
    void prepare(Path cache) throws IOException;
}
