package deer.client.app.ui;

import com.sun.javafx.stage.WindowHelper;
import com.sun.javafx.tk.TKStage;
import deer.client.platform.OperatingSystem;
import deer.client.platform.TitleBar;
import java.util.ServiceLoader;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * La barra del titolo delle finestre nel colore del tema. La disegna
 * Windows, e JavaFX 25 non le passa lo schema di colori della scena: si chiede
 * al sistema, con l'identificativo interno della finestra perché JavaFX non ha
 * un'API per averlo. Sugli altri sistemi non si carica nulla.
 */
final class TitleBars {
    private static final Logger LOG = LoggerFactory.getLogger(TitleBars.class);
    private static final TitleBar SYSTEM = OperatingSystem.current() == OperatingSystem.WINDOWS ? find() : null;

    private TitleBars() {}

    /** Va chiamato sul thread dell'interfaccia, anche per una finestra che sta per mostrarsi. */
    static void setDark(Window window, boolean dark) {
        if (SYSTEM == null) {
            return;
        }
        try {
            TKStage peer = WindowHelper.getPeer(window);
            if (peer != null) {
                SYSTEM.setDark(peer.getRawHandle(), dark);
            }
        } catch (RuntimeException | LinkageError e) {
            // Un altro JavaFX: la barra resta del colore del sistema.
            LOG.debug("Barra del titolo: resta quella del sistema", e);
        }
    }

    private static TitleBar find() {
        return ServiceLoader.load(TitleBar.class).findFirst().orElse(null);
    }
}
