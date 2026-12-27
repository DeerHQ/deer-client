package deer.client.app.ui;

import deer.client.app.I18n;
import java.util.List;
import java.util.stream.Stream;
import javafx.event.ActionEvent;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Il lavoro di una finestra di dialogo che resta aperta finché non è riuscito. Mentre lavora il modulo e i
 * pulsanti sono spenti e «Annulla» ferma il lavoro; «Continua in background», o la chiusura, nasconde la finestra. Un
 * errore si legge sotto il modulo, che resta come l'utente lo ha scritto; se la
 * finestra era nascosta, torna. Si usa dal thread dell'interfaccia.
 */
public final class DialogWork {
    private final Dialog<ButtonType> dialog;
    private final Node form;
    private final List<ButtonType> actions;
    private final Runnable ready;
    private final ButtonType background = new ButtonType(I18n.t("sqlaction.background"), ButtonBar.ButtonData.LEFT);
    private final Label status = new Label();
    private final HBox working = new HBox(8, A11y.name(new ProgressBar(), I18n.t("sqlaction.working")), status);
    private final TextArea error = A11y.name(new TextArea(), I18n.t("access.errorDetails"));
    private Runnable cancel;
    private Node focus;

    /**
     * Aggiunge in fondo a {@code content} l'avanzamento e l'errore. Il dialogo ha già i suoi pulsanti, con
     * {@link ButtonType#CANCEL}.
     *
     * @param form ciò che si spegne mentre lavora, o {@code null}
     * @param actions i pulsanti che si spengono mentre lavora
     * @param ready riaccende i pulsanti che si possono premere, dopo un errore
     */
    public DialogWork(Dialog<ButtonType> dialog, VBox content, Node form, List<ButtonType> actions, Runnable ready) {
        this.dialog = dialog;
        this.form = form;
        this.actions = List.copyOf(actions);
        this.ready = ready;
        working.setAlignment(Pos.CENTER_LEFT);
        error.setEditable(false);
        error.setWrapText(true);
        error.getStyleClass().add("dialog-error");
        content.getChildren().addAll(working, error);
        show(working, false);
        show(error, false);
        button(ButtonType.CANCEL).addEventFilter(ActionEvent.ACTION, e -> {
            if (cancel != null) {
                e.consume();
                status.setText(I18n.t("sqlaction.cancelling"));
                cancel.run();
            }
        });
    }

    /** Comincia: {@code onCancel} ferma il lavoro, che finisce comunque con {@link #failed} o {@link #succeeded}. */
    public void start(Runnable onCancel) {
        cancel = onCancel;
        DialogPane pane = dialog.getDialogPane();
        focus = pane.getScene() == null ? null : pane.getScene().getFocusOwner();
        status.setText(I18n.t("sqlaction.working"));
        show(error, false);
        show(working, true);
        pane.getButtonTypes().add(background);
        // Prima di spegnere il resto: il fuoco non deve finire su un controllo a caso.
        button(ButtonType.CANCEL).requestFocus();
        parts().forEach(n -> n.setDisable(true));
        fit();
    }

    /** L'avanzamento, accanto alla barra. */
    public void progress(String text) {
        if (cancel != null) {
            status.setText(text);
        }
    }

    /** Riuscito: la finestra si chiude, se è ancora aperta. */
    public void succeeded() {
        stop();
        if (dialog.isShowing()) {
            dialog.close();
        }
    }

    /** Non riuscito: la finestra torna com'era prima, con il messaggio; vuoto se non c'è niente da dire. */
    public void failed(String message) {
        stop();
        parts().forEach(n -> n.setDisable(false));
        ready.run();
        error.setText(message);
        error.setPrefRowCount(Math.clamp(message.lines().count() + 1, 3, 8));
        show(error, !message.isEmpty());
        if (!dialog.isShowing()) {
            dialog.show();
        }
        fit();
        if (focus != null) {
            focus.requestFocus();
        }
    }

    private void stop() {
        cancel = null;
        show(working, false);
        dialog.getDialogPane().getButtonTypes().remove(background);
    }

    private List<Node> parts() {
        return Stream.concat(Stream.ofNullable(form), actions.stream().map(this::button))
                .filter(java.util.Objects::nonNull).toList();
    }

    private Button button(ButtonType type) {
        return (Button) dialog.getDialogPane().lookupButton(type);
    }

    /** Se ciò che è comparso non ci sta, la finestra si allunga di quanto manca. */
    private void fit() {
        DialogPane pane = dialog.getDialogPane();
        pane.applyCss();
        double missing = pane.prefHeight(pane.getWidth()) - pane.getHeight();
        if (missing > 0 && pane.getHeight() > 0) {
            dialog.setHeight(dialog.getHeight() + missing);
        }
    }

    private static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }
}
