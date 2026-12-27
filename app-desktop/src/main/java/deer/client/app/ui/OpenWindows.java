package deer.client.app.ui;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Una finestra già aperta per la stessa cosa torna davanti, invece di
 * aprirne una uguale. «La stessa cosa» è la classe della finestra con
 * ciò su cui lavora: la connessione, o la sessione se la finestra legge da
 * quella. Non tiene in memoria le finestre chiuse: guarda quelle aperte.
 */
public final class OpenWindows {
    /** Nelle proprietà di una finestra: che cosa mostra. */
    private static final Object OPENED = new Object();

    private record Opened(Object window, Class<?> kind, List<Object> subject) {}

    private OpenWindows() {}

    /**
     * Da chiamare appena aperta la finestra.
     *
     * @param window l'oggetto da ritrovare con {@link #find}, o la classe se non ce n'è uno
     * @param subject su che cosa lavora
     */
    public static void opened(Stage stage, Object window, Object... subject) {
        Class<?> kind = window instanceof Class<?> c ? c : window.getClass();
        stage.getProperties().put(OPENED, new Opened(window, kind, Arrays.asList(subject)));
    }

    /** Porta davanti la finestra già aperta: falso se non c'è, e va aperta. */
    public static boolean front(Class<?> kind, Object... subject) {
        return stage(kind, subject).isPresent();
    }

    /** Come {@link #front}, e restituisce la finestra. */
    public static <T> Optional<T> find(Class<T> kind, Object... subject) {
        return stage(kind, subject).map(s -> kind.cast(((Opened) s.getProperties().get(OPENED)).window()));
    }

    private static Optional<Stage> stage(Class<?> kind, Object... subject) {
        List<Object> wanted = Arrays.asList(subject);
        Optional<Stage> found = Window.getWindows().stream()
                .filter(w -> w instanceof Stage && w.isShowing() && w.hasProperties()
                        && w.getProperties().get(OPENED) instanceof Opened o && o.kind() == kind
                        && o.subject().equals(wanted))
                .map(Stage.class::cast).findFirst();
        found.ifPresent(OpenWindows::front);
        return found;
    }

    /** Davanti alle altre, anche se era ridotta a icona. */
    public static void front(Stage stage) {
        stage.setIconified(false);
        stage.toFront();
        stage.requestFocus();
    }
}
