package deer.client.app;

import deer.client.app.ui.A11y;
import deer.client.app.ui.ActiveWindow;
import java.util.concurrent.CompletableFuture;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.event.EventHandler;
import javafx.geometry.Pos;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.input.InputEvent;
import javafx.scene.layout.HBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Aspetta un lavoro sul disco o sul database senza fermare il thread JavaFX, per i
 * passi che devono finire prima di quello dopo: cambiare workspace, crearlo,
 * rinominarlo, uscire dall’app, disconnettersi con una transazione aperta. La finestra continua a disegnarsi e le altre a rispondere; tasti
 * e mouse di questa si fermano subito, così ciò che si sta salvando non cambia
 * intanto. Se il disco è lento compare una finestra con «Annulla».
 */
final class PatientWait {
    /** Dopo quanto si dice che cosa si aspetta: prima sarebbe solo un lampo. */
    static final Duration SHOW_AFTER = Duration.millis(300);

    /** Ciò che il lavoro tiene finché non finisce: non la finestra, che dopo un «Annulla» si può chiudere. */
    private static final class Loop {
        private boolean running = true;

        void leave(boolean finished) {
            if (running) {
                running = false;
                Platform.exitNestedEventLoop(this, finished);
            }
        }
    }

    private final Loop loop = new Loop();
    private final Stage window;
    private Dialog<ButtonType> dialog;

    private PatientWait(Stage window) {
        this.window = window;
    }

    /**
     * Torna quando il lavoro è finito o l'utente ha annullato. Sul thread
     * JavaFX, da un'azione dell'utente. Annullare non ferma il lavoro: smette
     * solo di aspettarlo.
     *
     * @param window la finestra da cui si parte, o {@code null} se non ce n'è una
     * @param text che cosa si aspetta e che cosa succede annullando
     * @return vero se il lavoro è finito, riuscito o no; falso se l'utente ha annullato
     */
    static boolean until(Stage window, CompletableFuture<?> work, String title, String text) {
        return work.isDone() || new PatientWait(window).run(work, title, text);
    }

    private boolean run(CompletableFuture<?> work, String title, String text) {
        EventHandler<InputEvent> still = Event::consume;
        if (window != null) {
            window.addEventFilter(InputEvent.ANY, still);
        }
        PauseTransition slow = new PauseTransition(SHOW_AFTER);
        slow.setOnFinished(e -> {
            // Con un'altra finestra di dialogo aperta (una domanda, un errore) non si aspetta il disco.
            if (Window.getWindows().stream().anyMatch(w -> w.getScene().getRoot() instanceof DialogPane)) {
                slow.playFromStart();
            } else {
                show(title, text);
            }
        });
        slow.play();
        Loop waiting = loop;
        work.whenComplete((value, error) -> Platform.runLater(() -> waiting.leave(true)));
        try {
            return (Boolean) Platform.enterNestedEventLoop(loop);
        } finally {
            loop.running = false;
            slow.stop();
            if (window != null) {
                window.removeEventFilter(InputEvent.ANY, still);
            }
            if (dialog != null) {
                dialog.close();
            }
        }
    }

    private void show(String title, String text) {
        if (!loop.running) {
            return;
        }
        dialog = new Dialog<>();
        dialog.initOwner(window);
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.setTitle(title);
        dialog.setHeaderText(null);
        ActiveWindow.closesItself(dialog);
        ProgressIndicator busy = A11y.name(new ProgressIndicator(), text);
        busy.setPrefSize(28, 28);
        busy.setMinSize(28, 28);
        Label label = new Label(text);
        label.setWrapText(true);
        label.setMaxWidth(420);
        HBox content = new HBox(12, busy, label);
        content.setAlignment(Pos.CENTER_LEFT);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CANCEL);
        // «Annulla», Esc o la chiusura della finestra; dopo la fine del lavoro non fa più nulla.
        dialog.setOnHidden(e -> loop.leave(false));
        dialog.show();
    }
}
