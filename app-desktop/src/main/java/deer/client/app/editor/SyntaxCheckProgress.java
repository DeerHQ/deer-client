package deer.client.app.editor;

import deer.client.app.I18n;
import java.util.concurrent.CompletableFuture;
import javafx.animation.PauseTransition;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.stage.Modality;
import javafx.util.Duration;

/** «Annulla» per il controllo sul server: compare solo se la risposta tarda. */
final class SyntaxCheckProgress {
    private final Alert alert = new Alert(Alert.AlertType.INFORMATION, I18n.t("exec.syntaxCheck.running"),
            ButtonType.CANCEL);
    private final PauseTransition delay = new PauseTransition(Duration.millis(700));
    private boolean closed;

    SyntaxCheckProgress(CompletableFuture<Void> cancel) {
        alert.setTitle(I18n.t("exec.syntaxCheck.title"));
        alert.setHeaderText(null);
        alert.initModality(Modality.NONE);
        alert.setOnHidden(e -> {
            if (!closed) {
                cancel.complete(null);
            }
        });
        delay.setOnFinished(e -> alert.show());
        delay.play();
    }

    void close() {
        closed = true;
        delay.stop();
        alert.close();
    }
}
