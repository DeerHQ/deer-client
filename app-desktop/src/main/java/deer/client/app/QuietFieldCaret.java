package deer.client.app;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.List;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.event.EventHandler;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.skin.TextInputControlSkin;
import javafx.scene.input.InputEvent;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

/**
 * Il cursore dei campi di testo di JavaFX ({@code TextField},
 * {@code TextArea}) smette di lampeggiare dopo un po' che è fermo.
 *
 * <p>JavaFX lo fa lampeggiare con una {@code Timeline} infinita: finché un
 * campo ha il fuoco c'è un'animazione in corso, e JavaFX fa un impulso (CSS,
 * layout, limiti di tutta la scena) 60 volte al secondo anche se nessuno
 * scrive. Qui, come per l'editor ({@link QuietCaret}) e come fa GTK
 * ({@code gtk-cursor-blink-timeout}), dopo {@link #TIMEOUT} senza tasti, clic
 * né spostamenti il lampeggio si ferma e il cursore resta acceso; riprende
 * da solo al primo tasto o clic, perché è JavaFX a riaccenderlo.
 *
 * <p>Vale per ogni finestra: segue il nodo con il fuoco di ogni scena.
 */
public final class QuietFieldCaret {
    /** Dopo quanto tempo fermo il cursore smette di lampeggiare e resta acceso. */
    static final Duration TIMEOUT = QuietCaret.TIMEOUT;

    /** Nelle proprietà di una finestra o di una scena: è già seguita. */
    private static final Object FOLLOWED = new Object();
    private static boolean installed;

    private QuietFieldCaret() {}

    /**
     * Da qui in poi vale per le finestre aperte e per quelle che si
     * apriranno. Va chiamato sul thread dell'interfaccia; la seconda volta
     * non fa niente.
     */
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
        for (Window w : List.copyOf(Window.getWindows())) {
            follow(w);
        }
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) {
                for (Window w : change.getAddedSubList()) {
                    follow(w);
                }
            }
        });
    }

    private static void follow(Window window) {
        if (window.getProperties().putIfAbsent(FOLLOWED, Boolean.TRUE) != null) {
            return;
        }
        window.sceneProperty().addListener((o, a, scene) -> follow(scene));
        // Una finestra chiusa non lampeggia: il conto si ferma subito, e niente la tiene in memoria.
        window.addEventHandler(WindowEvent.WINDOW_HIDDEN, e -> {
            if (window.getScene() != null && window.getScene().getProperties().get(FOLLOWED) instanceof Follower f) {
                f.arm();
            }
        });
        follow(window.getScene());
    }

    private static void follow(Scene scene) {
        if (scene == null || scene.getProperties().containsKey(FOLLOWED)) {
            return;
        }
        Follower follower = new Follower();
        scene.getProperties().put(FOLLOWED, follower);
        scene.focusOwnerProperty().addListener((o, a, owner) -> follower.focusOwner(owner));
        follower.focusOwner(scene.getFocusOwner());
    }

    /** Il campo con il fuoco di una scena e il tempo che gli resta da lampeggiare. */
    private static final class Follower {
        private final FxPeriodic timeout = weakTimeout(new WeakReference<>(this));
        private final ChangeListener<Object> moved = (o, a, b) -> arm();
        private final EventHandler<InputEvent> input = e -> arm();
        private TextInputControl field;

        /** Il fuoco della scena è passato a {@code owner}: si segue se è un campo di testo. */
        void focusOwner(Node owner) {
            if (field != null) {
                field.focusedProperty().removeListener(moved);
                field.caretPositionProperty().removeListener(moved);
                field.removeEventHandler(KeyEvent.KEY_PRESSED, input);
                field.removeEventHandler(KeyEvent.KEY_RELEASED, input);
                field.removeEventHandler(MouseEvent.MOUSE_PRESSED, input);
                field.removeEventHandler(MouseEvent.MOUSE_RELEASED, input);
            }
            field = owner instanceof TextInputControl t ? t : null;
            if (field != null) {
                // Con il fuoco alla finestra, e a ogni spostamento del cursore, il conto ricomincia.
                field.focusedProperty().addListener(moved);
                field.caretPositionProperty().addListener(moved);
                // JavaFX riaccende il lampeggio quando un tasto o il mouse si rilasciano, anche se nulla si sposta.
                field.addEventHandler(KeyEvent.KEY_PRESSED, input);
                field.addEventHandler(KeyEvent.KEY_RELEASED, input);
                field.addEventHandler(MouseEvent.MOUSE_PRESSED, input);
                field.addEventHandler(MouseEvent.MOUSE_RELEASED, input);
            }
            arm();
        }

        /**
         * Il timer vive in un esecutore che dura quanto l'app: arriva a chi segue il campo con un riferimento
         * debole, così un conto in corso non tiene in memoria la finestra chiusa.
         */
        private static FxPeriodic weakTimeout(WeakReference<Follower> follower) {
            FxPeriodic[] timer = new FxPeriodic[1];
            timer[0] = new FxPeriodic(TIMEOUT, () -> {
                Follower f = follower.get();
                if (f == null) {
                    timer[0].stop();
                } else {
                    f.quiet();
                }
            });
            return timer[0];
        }

        /**
         * Il conto ricomincia se il campo ha il fuoco in una finestra mostrata; altrimenti si ferma (senza
         * fuoco il cursore non si vede).
         */
        private void arm() {
            timeout.stop();
            if (field != null && field.isFocused() && field.getScene() != null
                    && field.getScene().getWindow() != null && field.getScene().getWindow().isShowing()) {
                timeout.play();
            }
        }

        /** Il tempo è passato: il lampeggio si ferma e il cursore resta acceso. */
        private void quiet() {
            timeout.stop();
            if (field != null && field.isFocused() && field.getSkin() instanceof TextInputControlSkin<?> skin) {
                skin.setCaretAnimating(false);
            }
        }
    }
}
