package deer.client.app.shell;

import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Region;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * La misura iniziale della finestra principale dentro lo schermo. Con
 * una scala alta lo schermo ha pochi punti: 1920×1080 al 150% ne ha 720 in
 * altezza e la finestra predefinita, da 800, partirebbe con la barra del
 * titolo e il menu fuori dal bordo.
 */
public final class WindowFit {
    /** Posto per la barra del titolo e i bordi, che prima di mostrare la finestra non si conoscono. */
    static final double DECORATION = 48;

    private WindowFit() {}

    /** Prima di {@code show()}: riduce la finestra se con la sua scena non sta nello schermo principale. */
    public static void toScreen(Stage stage) {
        Scene scene = stage.getScene();
        Rectangle2D available = Screen.getPrimary().getVisualBounds();
        if (exceeds(scene.getWidth(), available.getWidth())) {
            stage.setWidth(available.getWidth());
        }
        if (exceeds(scene.getHeight(), available.getHeight())) {
            stage.setHeight(available.getHeight());
        }
    }

    /**
     * Quando la finestra di dialogo compare la riporta dentro lo schermo. Dopo, perché {@code setOnShown}
     * arriva prima della finestra, che non ha ancora né posto né misura.
     */
    public static void onOpen(Dialog<?> dialog) {
        dialog.setOnShown(e -> Platform.runLater(() -> {
            if (dialog.getDialogPane().getScene().getWindow() instanceof Stage stage && stage.isShowing()) {
                grow(stage, 0);
            }
        }));
    }

    /**
     * Mette in una finestra di dialogo un contenuto che può essere più alto dello schermo: allora scorre, con il
     * campo attivo sempre in vista, e i pulsanti restano dentro. Se ci sta, si vede com'era.
     */
    public static void scrolling(Dialog<?> dialog, Region content) {
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        dialog.getDialogPane().setContent(scroll);
        limit(dialog, scroll, content);
    }

    /**
     * Come {@link #scrolling}, per chi compone da sé il contenuto del dialogo e fa scorrere solo una sua
     * parte: quando il dialogo sta per comparire accorcia {@code scroll} di quanto serve perché stia nello
     * schermo della finestra che lo apre.
     */
    public static void limit(Dialog<?> dialog, ScrollPane scroll, Region content) {
        dialog.setResizable(true);
        dialog.setOnShowing(e -> {
            DialogPane pane = dialog.getDialogPane();
            pane.applyCss();
            Window owner = dialog.getOwner();
            Rectangle2D screen = owner == null ? Screen.getPrimary().getVisualBounds()
                    : screen(owner.getX() + owner.getWidth() / 2, owner.getY() + owner.getHeight() / 2);
            double over = pane.prefHeight(-1) + DECORATION - screen.getHeight();
            if (over > 0) {
                scroll.setPrefViewportHeight(Math.max(0, content.prefHeight(-1) - over));
            }
        });
        onOpen(dialog);
    }

    /**
     * Allunga una finestra aperta di {@code extra}, senza uscire dallo schermo su cui sta: prima la sposta in
     * su, poi la ferma all'altezza disponibile. Con zero la riporta soltanto dentro.
     */
    public static void grow(Stage stage, double extra) {
        Rectangle2D over = new Rectangle2D(stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
        Rectangle2D screen = screen(over.getMinX() + over.getWidth() / 2, over.getMinY() + over.getHeight() / 2);
        double height = Math.min(over.getHeight() + extra, screen.getHeight());
        double top = top(over.getMinY(), height, screen.getMinY(), screen.getMaxY());
        if (top != over.getMinY()) {
            stage.setY(top);
        }
        if (height != over.getHeight()) {
            stage.setHeight(height);
        }
    }

    /** Lo spazio disponibile sullo schermo che contiene il punto, o sul principale se nessuno lo contiene. */
    private static Rectangle2D screen(double x, double y) {
        return Screen.getScreens().stream().filter(s -> s.getBounds().contains(x, y)).findFirst()
                .orElseGet(Screen::getPrimary).getVisualBounds();
    }

    /** Dove sta il bordo alto di una finestra perché quello basso resti nello schermo. */
    static double top(double y, double height, double min, double max) {
        return Math.max(min, Math.min(y, max - height));
    }

    /** Se il contenuto, con barra del titolo e bordi, supera lo spazio disponibile. */
    static boolean exceeds(double content, double available) {
        return content + DECORATION > available;
    }
}
