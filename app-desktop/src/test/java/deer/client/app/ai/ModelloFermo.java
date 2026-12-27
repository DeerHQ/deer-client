package deer.client.app.ai;

import deer.client.ai.local.LocalAi;
import deer.client.app.AppContext;
import java.util.concurrent.CompletableFuture;
import javafx.scene.Parent;

/** Il riquadro del modello sul computer, che guarda i suoi file solo dopo {@code go}. */
public final class ModelloFermo {
    private ModelloFermo() {}

    public static Parent pane(AppContext app, CompletableFuture<Void> go) {
        // La stessa cartella, che ancora nessuno ha guardato: il riquadro non sa niente.
        LocalAi.configure(app.platform().directories().data().resolve("ai"));
        return (Parent) new LocalModelPane(app, local -> {
            go.join();
            return local.status();
        }).node();
    }
}
