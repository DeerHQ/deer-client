package deer.client.app.ui;

import java.util.List;
import javafx.collections.ListChangeListener;
import javafx.event.EventHandler;
import javafx.scene.control.DialogPane;
import javafx.scene.layout.Region;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

/**
 * Una finestra di dialogo si apre subito alta quanto il suo contenuto.
 *
 * <p>Quando una finestra sta per comparire, JavaFX dispone il pannello prima
 * che la scena abbia un'altezza: {@link DialogPane} la legge come zero e si
 * riduce al suo minimo, cioè intestazione e pulsanti, senza il contenuto. La
 * finestra viene chiesta al sistema così, e quella giusta subito dopo. Se il
 * gestore delle finestre risponde tardi alla prima richiesta, la finestra
 * resta bassa: «Connessione» senza campi, «Preferenze» senza preferenze.
 *
 * <p>Qui, fino a quando la finestra è comparsa, il minimo del pannello è la
 * sua altezza preferita: la prima richiesta è già quella giusta. Dopo, il
 * minimo torna com'era, e la finestra si può rimpicciolire come prima.
 */
public final class DialogHeights {
    private static boolean installed;

    private DialogHeights() {}

    /** Da qui in poi vale per ogni finestra che si apre. Va chiamato sul thread dell'interfaccia. */
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
        // Una finestra entra nell'elenco prima che JavaFX ne calcoli la misura.
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) {
                for (Window w : List.copyOf(change.getAddedSubList())) {
                    if (w.getScene() != null && w.getScene().getRoot() instanceof DialogPane pane) {
                        hold(w, pane);
                    }
                }
            }
        });
    }

    /** Tiene il pannello alto quanto il contenuto finché la finestra non è comparsa. */
    private static void hold(Window window, DialogPane pane) {
        if (pane.getMinHeight() != Region.USE_COMPUTED_SIZE) {
            return; // l'altezza minima l'ha già scelta chi ha fatto la finestra
        }
        pane.setMinHeight(Region.USE_PREF_SIZE);
        window.addEventHandler(WindowEvent.WINDOW_SHOWN, new EventHandler<>() {
            @Override public void handle(WindowEvent shown) {
                window.removeEventHandler(WindowEvent.WINDOW_SHOWN, this);
                pane.setMinHeight(Region.USE_COMPUTED_SIZE);
            }
        });
    }
}
