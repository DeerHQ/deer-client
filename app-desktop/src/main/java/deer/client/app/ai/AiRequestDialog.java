package deer.client.app.ai;

import deer.client.ai.AiPrompt;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Una richiesta all'assistente da una funzione del client (spiegare un
 * oggetto, correggere un errore): la finestra mostra il testo esatto che
 * parte, lo manda solo col pulsante «Invia», mostra la risposta mentre arriva
 * e la passa alle azioni scelte da chi l'ha aperta.
 */
public final class AiRequestDialog {

    /**
     * Un'azione sulla risposta, attiva quando la risposta è arrivata.
     *
     * @param label il testo del pulsante
     * @param onReply riceve il testo della risposta
     * @param closes vero se l'azione chiude la finestra
     */
    public record Action(String label, Consumer<String> onReply, boolean closes) {}

    private final AppContext app;
    private final Stage stage = new Stage();
    private final AiPrompt prompt;
    private final TextArea preview = A11y.name(new TextArea(), I18n.t("access.aiPreview"));
    private final TextArea answer = A11y.name(new TextArea(), I18n.t("access.aiAnswer"));
    private final Label config = new Label();
    private final Label status = new Label();
    private final ProgressIndicator progress = new ProgressIndicator();
    private final Button send = new Button(I18n.t("ai.send"));
    private final Button stop = new Button(I18n.t("ai.stop"));
    private final List<Button> actionButtons = new ArrayList<>();
    private CompletableFuture<String> running;
    private String reply = "";

    private AiRequestDialog(AppContext app, AiPrompt prompt) {
        this.app = app;
        this.prompt = prompt;
    }

    /**
     * Apre la finestra. Non manda nulla finché l'utente non preme «Invia».
     *
     * @param title il titolo
     * @param header che cosa fa la richiesta, in una riga
     * @param prompt il testo che parte
     * @param actions le azioni sulla risposta
     */
    public static AiRequestDialog show(AppContext app, String title, String header, AiPrompt prompt,
            List<Action> actions) {
        AiRequestDialog d = new AiRequestDialog(app, prompt);
        d.build(title, header, actions);
        return d;
    }

    private void build(String title, String header, List<Action> actions) {
        Label head = new Label(header);
        head.setWrapText(true);
        config.getStyleClass().add("muted");
        config.setWrapText(true);
        showConfig();
        preview.setEditable(false);
        preview.setWrapText(true);
        preview.getStyleClass().addAll("output", "mono");
        answer.setEditable(false);
        answer.setWrapText(true);
        answer.setPromptText(I18n.t("ai.answerPrompt"));
        VBox top = new VBox(6, head, config);
        VBox left = new VBox(4, new Label(I18n.t("ai.preview")), preview);
        VBox.setVgrow(preview, Priority.ALWAYS);
        VBox right = new VBox(4, new Label(I18n.t("ai.answer")), answer);
        VBox.setVgrow(answer, Priority.ALWAYS);
        SplitPane split = new SplitPane(left, right);
        split.setDividerPositions(0.5);
        progress.setVisible(false);
        progress.setPrefSize(18, 18);
        send.getStyleClass().add("accent");
        send.setOnAction(e -> send());
        stop.setDisable(true);
        stop.setOnAction(e -> stop());
        Button close = new Button(I18n.t("ai.close"));
        close.setOnAction(e -> stage.close());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        status.setWrapText(true);
        HBox buttons = new HBox(8, progress, status, spacer);
        for (Action a : actions) {
            Button b = new Button(a.label());
            b.setDisable(true);
            b.setOnAction(e -> {
                a.onReply().accept(reply);
                if (a.closes()) {
                    stage.close();
                }
            });
            actionButtons.add(b);
            buttons.getChildren().add(b);
        }
        buttons.getChildren().addAll(stop, send, close);
        buttons.setAlignment(Pos.CENTER_LEFT);
        BorderPane content = new BorderPane(split);
        content.setTop(top);
        content.setBottom(buttons);
        BorderPane.setMargin(top, new Insets(0, 0, 8, 0));
        BorderPane.setMargin(buttons, new Insets(8, 0, 0, 0));
        content.setPadding(new Insets(10));
        content.getStyleClass().add("tool-window");
        Scene scene = new Scene(content, 980, 560);
        // Il proprietario è la finestra attiva: dentro un dialogo modale resta usabile.
        javafx.stage.Window owner = javafx.stage.Window.getWindows().stream()
                .filter(w -> w.isShowing() && w.isFocused()).findFirst().orElse(Fx.owner());
        if (owner != null && owner.getScene() != null) {
            scene.getStylesheets().addAll(Fx.owner() != null && Fx.owner().getScene() != null
                    ? Fx.owner().getScene().getStylesheets() : owner.getScene().getStylesheets());
            stage.initOwner(owner);
        }
        stage.setScene(scene);
        stage.setTitle(title);
        stage.setOnHidden(e -> stop());
        refresh();
        stage.show();
        Fx.onWhileAlive(AiSettings.check(app), this, (dialog, changed) -> {
            if (changed) {
                dialog.showConfig();
                dialog.refresh();
            }
        }, (dialog, e) -> dialog.status.setText("✗ " + Fx.message(e)));
    }

    private void showConfig() {
        config.setText(AiCalls.problem(app).orElseGet(
                () -> I18n.t("ai.configured", AiSettings.describe(AiSettings.load(app)))));
    }

    private void refresh() {
        preview.setText(PreviewLines.wrapped(prompt.preview()));
        send.setDisable(running != null || AiCalls.problem(app).isPresent());
    }

    /** Manda la richiesta, come il pulsante «Invia». */
    public void send() {
        if (running != null) {
            return;
        }
        reply = "";
        answer.clear();
        actionButtons.forEach(b -> b.setDisable(true));
        progress.setVisible(true);
        stop.setDisable(false);
        status.setText(I18n.t("ai.sending"));
        running = AiCalls.send(app, prompt, answer::appendText);
        refresh();
        Fx.on(running, text -> {
            finished();
            reply = text;
            answer.setText(text);
            status.setText("✓");
            actionButtons.forEach(b -> b.setDisable(false));
        }, e -> {
            finished();
            status.setText(e instanceof CancellationException ? I18n.t("ai.cancelled") : "✗ " + Fx.message(e));
        });
    }

    private void finished() {
        running = null;
        progress.setVisible(false);
        stop.setDisable(true);
        refresh();
    }

    private void stop() {
        CompletableFuture<String> f = running;
        if (f != null) {
            f.cancel(true);
        }
    }

    /** La risposta arrivata, vuota prima. */
    public String reply() {
        return reply;
    }

    /** Il testo dell'anteprima: ciò che parte. */
    public String previewText() {
        return preview.getText();
    }

    /** Vero mentre la richiesta è in corso. */
    public boolean busy() {
        return running != null;
    }

    /** Preme il pulsante di un'azione, per le prove. */
    public void runAction(int index) {
        actionButtons.get(index).fire();
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }
}
