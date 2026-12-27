package deer.client.app.ui;

import com.sun.glass.events.ViewEvent;
import com.sun.glass.events.WindowEvent;
import com.sun.glass.ui.Screen;
import com.sun.glass.ui.View;
import com.sun.javafx.stage.WindowHelper;
import com.sun.javafx.tk.TKStage;
import deer.client.platform.OperatingSystem;
import deer.client.platform.WindowPlace;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.geometry.Rectangle2D;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Una finestra passata su uno schermo con un'altra scala prende quella scala.
 *
 * <p>Mentre si trascina una finestra, Windows la ingrandisce appena sta per metà sullo schermo nuovo. JavaFX
 * 25 non ascolta quell'avviso (JDK-8346281): cambia schermo da sé, e solo quando la finestra, già ingrandita,
 * ci sta per il 60%. Una finestra grande non ci arriva mai: testo e pulsanti restano alla scala di prima e i
 * menu si aprono sull'altro schermo. Qui, a ogni spostamento, si chiede al sistema dove sta la finestra; se
 * JavaFX ne ha in mente un altro, si fa ciò che farebbe lui cambiando schermo. Se invece JavaFX arriva per
 * primo, la misura cambia due volte, e {@link KeptSize} la rimette com'era.
 *
 * <p>JavaFX non ha un'API per farlo: si usa il suo codice interno, come in {@link TitleBars}. Con un JavaFX che
 * non lo ha più non cambia nulla.
 */
public final class WindowScales {
    private static final Logger LOG = LoggerFactory.getLogger(WindowScales.class);
    private static final Object KNOWN = new Object();
    /** I posti già riletti senza trovarli, vedi {@link #reread}. */
    private static final Set<WindowPlace.Place> REREAD = new HashSet<>();
    private static WindowPlace system;
    private static Internals internals;

    /** Ciò che si ricorda di una finestra. */
    private static final class Known {
        final KeptSize size = new KeptSize();
        boolean asked;
    }

    private WindowScales() {}

    /**
     * Da qui in poi vale per le finestre aperte e per quelle che si apriranno. Va chiamato sul thread
     * dell'interfaccia; la seconda volta, e fuori da Windows, non fa niente.
     */
    public static void install() {
        if (system == null && OperatingSystem.current() == OperatingSystem.WINDOWS) {
            ServiceLoader.load(WindowPlace.class).findFirst().ifPresent(WindowScales::install);
        }
    }

    private static void install(WindowPlace place) {
        try {
            internals = Internals.load();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOG.debug("Scala delle finestre: resta quella di JavaFX", e);
            return;
        }
        system = place;
        List.copyOf(Window.getWindows()).forEach(WindowScales::watch);
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) {
                change.getAddedSubList().forEach(WindowScales::watch);
            }
        });
        // Cambia la scala di uno schermo: una finestra ingrandita resta dov'è, e da sé non direbbe niente.
        javafx.stage.Screen.getScreens().addListener((ListChangeListener<javafx.stage.Screen>) change ->
                Platform.runLater(() -> List.copyOf(Window.getWindows()).forEach(WindowScales::follow)));
    }

    private static void watch(Window window) {
        // I menu seguono lo schermo della finestra che li apre.
        if (!(window instanceof Stage) || window.getProperties().containsKey(KNOWN)) {
            return;
        }
        Known known = new Known();
        window.getProperties().put(KNOWN, known);
        ChangeListener<Object> moved = (o, a, b) -> {
            if (!known.asked) {
                known.asked = true;
                // Dopo l'evento del sistema: qui la finestra può avere la posizione nuova e ancora la misura vecchia.
                Platform.runLater(() -> {
                    known.asked = false;
                    follow(window);
                });
            }
        };
        List.of(window.xProperty(), window.yProperty(), window.widthProperty(), window.heightProperty(),
                window.focusedProperty()).forEach(p -> p.addListener(moved));
    }

    /** Se JavaFX e il sistema non sono d'accordo sullo schermo di una finestra, vale il sistema. */
    private static void follow(Window window) {
        if (!(window.getProperties().get(KNOWN) instanceof Known known)) {
            return;
        }
        try {
            TKStage peer = WindowHelper.getPeer(window);
            Optional<WindowPlace.Place> place = peer == null ? Optional.empty() : system.of(peer.getRawHandle());
            Optional<com.sun.glass.ui.Window> glass = peer == null ? Optional.empty()
                    : com.sun.glass.ui.Window.getWindows().stream()
                            .filter(w -> w.getRawHandle() == peer.getRawHandle()).findFirst();
            if (place.isPresent() && glass.isPresent() && !glass.get().isMinimized()) {
                screen(place.get()).ifPresent(s -> {
                    if (differs(glass.get(), s)) {
                        move(internals, glass.get(), s);
                    }
                    keepSize(glass.get(), known.size);
                });
            }
        } catch (RuntimeException | LinkageError e) {
            // Un altro JavaFX: resta ciò che fa lui.
            LOG.debug("Scala della finestra: resta quella di JavaFX", e);
        }
    }

    /** Lo schermo di JavaFX in quel posto; vuoto se la sua scala non è quella del sistema, per esempio imposta. */
    private static Optional<Screen> screen(WindowPlace.Place place) {
        return reread(place, WindowScales::matching, Screen::notifySettingsChanged);
    }

    /**
     * Ciò che si trova in un posto. Se non c'è, la scala può essere cambiata con l'app aperta mentre JavaFX ricorda
     * ancora quella di prima: si rilegge, ma una volta sola finché non si trova, perché può non trovarsi mai.
     */
    static <S> Optional<S> reread(WindowPlace.Place place, Function<WindowPlace.Place, Optional<S>> find,
            Runnable read) {
        Optional<S> found = find.apply(place);
        if (found.isPresent()) {
            REREAD.remove(place);
        } else if (REREAD.add(place)) {
            read.run();
            found = find.apply(place);
        }
        return found;
    }

    private static Optional<Screen> matching(WindowPlace.Place place) {
        return Screen.getScreens().stream().filter(s -> s.getNativeScreen() == place.screen())
                .filter(s -> Math.abs(s.getPlatformScaleX() - place.scale()) < 0.01).findFirst();
    }

    private static boolean differs(com.sun.glass.ui.Window window, Screen screen) {
        return window.getScreen().getNativeScreen() != screen.getNativeScreen()
                || window.getPlatformScaleX() != screen.getPlatformScaleX();
    }

    /** Ciò che fa JavaFX quando una finestra cambia schermo, senza spostarla né cambiarne la misura. */
    static void move(Internals internals, com.sun.glass.ui.Window window, Screen screen) {
        int width = window.getWidth();
        int height = window.getHeight();
        float scaleX = screen.getPlatformScaleX();
        float scaleY = screen.getPlatformScaleY();
        call(internals.screen(), window, screen);
        call(internals.scale(), window, scaleX, scaleY, screen.getRecommendedOutputScaleX(),
                screen.getRecommendedOutputScaleY());
        if (window.getView() != null) {
            window.getView().updateLocation();
        }
        if (free(window)) {
            // La stessa misura in pixel, detta con la scala nuova: è quella che JavaFX ricorda per la prossima volta.
            // Un'inezia in meno, perché arrotonda per eccesso.
            resize(window, (width - 0.01f) / scaleX, (height - 0.01f) / scaleY);
        }
        call(internals.moved(), window, window.getX(), window.getY());
        int state = window.isMaximized() ? WindowEvent.MAXIMIZE : WindowEvent.RESIZE;
        call(internals.resized(), window, state, width, height);
        if (window.getView() != null) {
            // I pixel del contenuto sono gli stessi, e da sé JavaFX non lo disporrebbe di nuovo con la scala nuova.
            call(internals.content(), window.getView(), ViewEvent.RESIZE);
        }
    }

    private static void keepSize(com.sun.glass.ui.Window window, KeptSize size) {
        if (free(window) && !docked(window)) {
            float scale = window.getPlatformScaleX();
            float height = window.getHeight() / window.getPlatformScaleY();
            size.back(scale, window.getWidth() / scale, height, System.nanoTime())
                    .ifPresent(s -> resize(window, (float) s.width(), (float) s.height()));
        }
    }

    /** Vero se la misura è quella che le ha dato l'utente: né ingrandita né a tutto schermo. */
    private static boolean free(com.sun.glass.ui.Window window) {
        return !window.isMaximized() && window.getView() != null && !window.getView().isInFullscreen();
    }

    /** Vero se l'ha disposta Windows, per esempio a metà con Win+freccia: ogni schermo le dà un'altra misura. */
    private static boolean docked(com.sun.glass.ui.Window window) {
        Screen s = window.getScreen();
        int left = s.toPlatformX(s.getVisibleX());
        int top = s.toPlatformY(s.getVisibleY());
        return KeptSize.docked(new Rectangle2D(window.getX(), window.getY(), window.getWidth(), window.getHeight()),
                new Rectangle2D(left, top, s.getVisibleWidth() * s.getPlatformScaleX(),
                        s.getVisibleHeight() * s.getPlatformScaleY()), s.getPlatformScaleX());
    }

    private static void resize(com.sun.glass.ui.Window window, float width, float height) {
        // La posizione non cambia, ma JavaFX la guarda lo stesso per scegliere lo schermo.
        float x = window.getScreen().fromPlatformX(window.getX());
        float y = window.getScreen().fromPlatformY(window.getY());
        window.setBounds(x, y, false, false, width, height, 0, 0, 0, 0);
    }

    /** I metodi con cui JavaFX dice a una sua finestra, e al contenuto, che è cambiato qualcosa. */
    record Internals(Method screen, Method scale, Method moved, Method resized, Method content) {
        static Internals load() throws ReflectiveOperationException {
            Class<?> window = com.sun.glass.ui.Window.class;
            return new Internals(method(window, "notifyMoveToAnotherScreen", Screen.class),
                    method(window, "notifyScaleChanged", float.class, float.class, float.class, float.class),
                    method(window, "notifyMove", int.class, int.class),
                    method(window, "notifyResize", int.class, int.class, int.class),
                    method(View.class, "notifyView", int.class));
        }

        private static Method method(Class<?> type, String name, Class<?>... types) throws ReflectiveOperationException {
            Method method = type.getDeclaredMethod(name, types);
            method.setAccessible(true);
            return method;
        }
    }

    private static void call(Method method, Object target, Object... values) {
        try {
            method.invoke(target, values);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(method.getName(), e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(method.getName(), e);
        }
    }
}
