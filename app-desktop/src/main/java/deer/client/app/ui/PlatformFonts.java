package deer.client.app.ui;

import deer.client.platform.OperatingSystem;
import deer.client.platform.SystemFonts;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ServiceLoader;

/** I caratteri che servono prima di JavaFX: su Linux le emoji. */
public final class PlatformFonts {
    private PlatformFonts() {}

    /**
     * Da chiamare prima di avviare JavaFX. Se non riesce l'applicazione parte lo stesso, con i caratteri del sistema.
     *
     * @param cache la cartella della cache dell'applicazione
     */
    public static void prepare(Path cache) {
        for (SystemFonts fonts : ServiceLoader.load(SystemFonts.class)) {
            if (fonts.supports(OperatingSystem.current())) {
                try {
                    fonts.prepare(cache);
                } catch (IOException | RuntimeException e) {
                    // Il log si prepara dopo.
                    System.err.println("Deer Client: caratteri di sistema (" + e.getClass().getSimpleName() + ")");
                }
            }
        }
    }
}
