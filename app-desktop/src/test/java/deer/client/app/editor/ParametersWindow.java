package deer.client.app.editor;

import java.util.HashMap;
import java.util.List;
import java.util.stream.IntStream;

/** La finestra «Parametri», che è di package, per i modi «lingue» e «finestre-ferme» di UiSmoke. */
public final class ParametersWindow {
    private ParametersWindow() {}

    /** Come la apre l'editor per una query con due parametri; torna quando si chiude. */
    public static void show() {
        ParametersDialog.ask(List.of("nome", "citta"), new HashMap<>());
    }

    /** Come {@link #show()}, con tanti parametri quanti servono a non farli stare nello schermo. */
    public static void show(int parameters) {
        ParametersDialog.ask(IntStream.rangeClosed(1, parameters).mapToObj(i -> "p" + i).toList(), new HashMap<>());
    }
}
