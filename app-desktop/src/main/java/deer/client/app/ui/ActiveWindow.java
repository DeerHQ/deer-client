package deer.client.app.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.geometry.Point2D;
import javafx.geometry.Rectangle2D;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.stage.Window;

/**
 * La finestra su cui si sta lavorando: le conferme e gli errori
 * compaiono lì, e una finestra nuova si apre centrata su quella, dentro lo
 * schermo. JavaFX centra sullo schermo ogni finestra che non è di dialogo,
 * anche quando l'app è da un'altra parte.
 */
public final class ActiveWindow {
    /** Le finestre aperte, da quella usata per ultima. Chi si chiude esce subito dall'elenco. */
    private static final List<Stage> RECENT = new ArrayList<>();
    /** Nelle proprietà di una finestra: l'ascoltatore del fuoco. */
    private static final Object WATCHED = new Object();
    /** Nelle proprietà di una finestra: si chiude dal codice, alla fine di un lavoro. */
    private static final Object CLOSES_ITSELF = new Object();
    private static boolean installed;

    private ActiveWindow() {}

    /** Da qui in poi segue le finestre. Va chiamato sul thread dell'interfaccia; la seconda volta non fa niente. */
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
        for (Window w : List.copyOf(Window.getWindows())) {
            opened(w);
        }
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) {
                RECENT.removeAll(change.getRemoved());
                for (Window w : List.copyOf(change.getAddedSubList())) {
                    // Prima che JavaFX le dia una posizione: così non si vede saltare.
                    place(w);
                    opened(w);
                }
            }
        });
    }

    /**
     * La finestra usata per ultima tra quelle aperte. Chiusa una finestra di
     * dialogo è di nuovo quella da cui era partita. Una ridotta a icona conta
     * solo se lo sono tutte.
     */
    public static Optional<Stage> current() {
        return RECENT.stream().filter(s -> s.isShowing() && !s.isIconified()).findFirst()
                .or(() -> RECENT.stream().filter(Window::isShowing).findFirst());
    }

    /**
     * Questa finestra si chiude alla fine di un lavoro, senza che nessuno la
     * chiuda: niente deve stare sopra di lei. Con la proprietaria JavaFX chiude
     * anche l'avviso: un errore non letto da nessuno, o una conferma che vale
     * «Annulla». Va detto prima di aprirla.
     */
    public static void closesItself(Window window) {
        window.getProperties().put(CLOSES_ITSELF, true);
    }

    /** Come {@link #closesItself(Window)}, per una finestra di dialogo. */
    public static void closesItself(Dialog<?> dialog) {
        closesItself(dialog.getDialogPane().getScene().getWindow());
    }

    private static void opened(Window window) {
        // La tavolozza e «Cerca ovunque» si chiudono con la scelta: niente può stare sopra di loro.
        if (!(window instanceof Stage stage) || stage.getStyle() != StageStyle.DECORATED
                || stage.getProperties().containsKey(CLOSES_ITSELF)) {
            return;
        }
        used(stage);
        if (stage.getProperties().get(WATCHED) == null) {
            ChangeListener<Boolean> focus = (o, a, focused) -> {
                if (focused && stage.isShowing()) {
                    used(stage);
                }
            };
            stage.getProperties().put(WATCHED, focus);
            stage.focusedProperty().addListener(focus);
        }
    }

    private static void used(Stage stage) {
        RECENT.remove(stage);
        RECENT.addFirst(stage);
    }

    // ------------------------------------------------------------------ posizione

    private static void place(Window window) {
        if (!(window instanceof Stage stage) || stage.getOwner() == null || stage.getScene() == null
                || stage.isMaximized() || stage.isFullScreen()) {
            return;
        }
        Stage from = current().orElse(null);
        if (from == null || from.isIconified() || from == stage || Double.isNaN(from.getX()) || Double.isNaN(from.getWidth())) {
            return;
        }
        Rectangle2D over = new Rectangle2D(from.getX(), from.getY(), from.getWidth(), from.getHeight());
        Rectangle2D screen = screen(over);
        double[] size = size(stage, from);
        if (stage.getScene().getRoot() instanceof DialogPane) {
            // Una finestra di dialogo la centra già JavaFX, ma può uscire dallo schermo.
            if (!Double.isNaN(stage.getX()) && !Double.isNaN(stage.getY())) {
                stage.setX(inside(stage.getX(), size[0], screen.getMinX(), screen.getMaxX()));
                stage.setY(inside(stage.getY(), size[1], screen.getMinY(), screen.getMaxY()));
            }
            return;
        }
        if (!Double.isNaN(stage.getX()) || !Double.isNaN(stage.getY())) {
            return; // la posizione l'ha già scelta chi la apre, o l'utente l'ultima volta
        }
        if (stage.isResizable() && size[0] > screen.getWidth()) {
            stage.setWidth(size[0] = screen.getWidth());
        }
        if (stage.isResizable() && size[1] > screen.getHeight()) {
            stage.setHeight(size[1] = screen.getHeight());
        }
        Point2D at = centered(size[0], size[1], over, screen);
        stage.setX(at.getX());
        stage.setY(at.getY());
    }

    /** La misura che avrà la finestra, con una cornice come quella di {@code from}. */
    private static double[] size(Stage stage, Stage from) {
        Scene scene = stage.getScene();
        Parent root = scene.getRoot();
        double width = scene.getWidth();
        double height = scene.getHeight();
        if (width <= 0 || height <= 0 || root instanceof DialogPane) {
            root.applyCss();
            width = root.prefWidth(-1);
            height = root.prefHeight(width);
        }
        Scene other = from.getScene();
        double sides = other == null ? 0 : Math.max(0, from.getWidth() - other.getWidth());
        double bars = other == null ? 0 : Math.max(0, from.getHeight() - other.getHeight());
        return new double[] {Double.isNaN(stage.getWidth()) ? width + sides : stage.getWidth(),
            Double.isNaN(stage.getHeight()) ? height + bars : stage.getHeight()};
    }

    /** Lo schermo su cui sta il centro della finestra, senza le barre del sistema. */
    private static Rectangle2D screen(Rectangle2D over) {
        double x = over.getMinX() + over.getWidth() / 2;
        double y = over.getMinY() + over.getHeight() / 2;
        return Screen.getScreens().stream().filter(s -> s.getBounds().contains(x, y)).findFirst()
                .or(() -> Screen.getScreensForRectangle(over).stream().findFirst())
                .orElseGet(Screen::getPrimary).getVisualBounds();
    }

    /** Dove sta l'angolo di una finestra centrata su {@code over}, spostata quanto basta a stare nello schermo. */
    static Point2D centered(double width, double height, Rectangle2D over, Rectangle2D screen) {
        return new Point2D(
                inside(over.getMinX() + (over.getWidth() - width) / 2, width, screen.getMinX(), screen.getMaxX()),
                inside(over.getMinY() + (over.getHeight() - height) / 2, height, screen.getMinY(), screen.getMaxY()));
    }

    /** Se non ci sta, conta l'inizio: la barra del titolo deve restare raggiungibile. */
    private static double inside(double at, double length, double min, double max) {
        return Math.max(min, Math.min(at, max - length));
    }
}
