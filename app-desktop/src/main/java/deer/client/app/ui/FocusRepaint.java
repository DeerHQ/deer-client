package deer.client.app.ui;

import java.util.List;
import java.util.Locale;
import javafx.collections.ListChangeListener;
import javafx.scene.Scene;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Una finestra che perde o riprende il fuoco si ridisegna per intero.
 *
 * <p>Con Direct3D, se in quel momento JavaFX ridisegna solo un pezzo della
 * finestra (il cursore dell'editor che scompare, il bordo di un campo), una
 * superficie grande quanto la finestra resta impegnata nella memoria della
 * scheda grafica fino all'uscita: qualche megabyte per ogni finestra di
 * dialogo aperta e chiusa. L'heap non la mostra e il GC non la libera. Con il
 * ridisegno intero non succede.
 *
 * <p>Vale solo su Windows, dove il difetto è stato misurato.
 */
public final class FocusRepaint {
    /** Nelle proprietà di una finestra: la finestra è già seguita. */
    private static final Object WATCHED = new Object();
    private static boolean installed;

    private FocusRepaint() {}

    /**
     * Da qui in poi vale per le finestre aperte e per quelle che si
     * apriranno. Va chiamato sul thread dell'interfaccia; la seconda volta, e
     * fuori da Windows, non fa niente.
     */
    public static void install() {
        if (installed || !appliesTo(System.getProperty("os.name", ""))) {
            return;
        }
        installed = true;
        for (Window w : List.copyOf(Window.getWindows())) {
            watch(w);
        }
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) {
                for (Window w : change.getAddedSubList()) {
                    watch(w);
                }
            }
        });
    }

    static boolean appliesTo(String osName) {
        return osName.toLowerCase(Locale.ROOT).startsWith("windows");
    }

    static void watch(Window window) {
        if (!(window instanceof Stage) || window.getProperties().putIfAbsent(WATCHED, Boolean.TRUE) != null) {
            return;
        }
        // Subito, non al fotogramma dopo: deve essere intero proprio il disegno del cambio di fuoco.
        window.focusedProperty().addListener((o, a, focused) -> repaint(window.getScene()));
    }

    /** Il prossimo disegno della scena sarà intero: JavaFX lo fa quando cambia lo sfondo della scena. */
    private static void repaint(Scene scene) {
        if (scene != null && !scene.fillProperty().isBound()) {
            scene.setFill(same(scene.getFill()));
        }
    }

    /**
     * Lo stesso colore in un altro oggetto: per JavaFX lo sfondo è cambiato,
     * a vedersi no. Uno sfondo che non è un colore resta com'è.
     */
    static Paint same(Paint fill) {
        return fill instanceof Color c ? new Color(c.getRed(), c.getGreen(), c.getBlue(), c.getOpacity()) : fill;
    }
}
