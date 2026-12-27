package deer.client.app.ai;

import deer.client.ai.LineDiff;
import deer.client.app.I18n;
import java.util.List;
import javafx.beans.value.ChangeListener;
import javafx.event.EventHandler;
import javafx.geometry.Bounds;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TitledPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Popup;
import org.fxmisc.richtext.CodeArea;

/**
 * Una proposta dell'assistente nell'editor SQL, come un completamento in
 * linea: mentre arriva si vede in grigio; poi come differenza (righe tolte e
 * aggiunte) da accettare con Tab o «Accetta», o da rifiutare con Esc o
 * «Rifiuta». Il testo dell'editor cambia solo all'accettazione, e non si
 * esegue nulla. Se l'utente cambia il testo mentre la proposta è aperta, la
 * proposta si ritira.
 */
public final class AiSuggestion {
    private final CodeArea code;
    private final Popup popup = new Popup();
    private final VBox lines = new VBox();
    private final Label title = new Label();
    private final Label status = new Label();
    private final Button accept = new Button(I18n.t("ai.suggestion.accept"));
    private final Button reject = new Button(I18n.t("ai.suggestion.reject"));
    private final TitledPane sent = new TitledPane();
    private final TextArea text = new TextArea();
    private final EventHandler<KeyEvent> keys = this::key;
    private final ChangeListener<String> edits = (o, a, b) -> reject();
    private Runnable onAccept;
    private Runnable onCancel;
    private boolean ready;
    private boolean applying;

    /**
     * @param code l'editor
     * @param heading che cosa propone, per esempio «Proposta per: conta i clienti»
     * @param sentText il testo che è partito, mostrato in una sezione chiusa
     */
    public AiSuggestion(CodeArea code, String heading, String sentText) {
        this.code = code;
        title.setText(heading);
        title.getStyleClass().add("ai-title");
        title.setMaxWidth(640);
        title.setWrapText(true);
        status.getStyleClass().add("muted");
        accept.getStyleClass().add("accent");
        accept.setDisable(true);
        accept.setOnAction(e -> accept());
        reject.setOnAction(e -> reject());
        text.setEditable(false);
        text.setWrapText(true);
        text.setPrefRowCount(8);
        text.getStyleClass().addAll("output", "mono");
        sent.setText(I18n.t("ai.whatIsSent"));
        sent.setContent(text);
        sent.setExpanded(false);
        sent.setAnimated(false);
        showSent(sentText);
        ScrollPane scroll = new ScrollPane(lines);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(160);
        scroll.setMaxHeight(320);
        scroll.setPrefWidth(620);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox buttons = new HBox(8, status, spacer, reject, accept);
        buttons.setAlignment(Pos.CENTER_LEFT);
        VBox box = new VBox(6, title, scroll, sent, buttons);
        box.getStyleClass().add("ai-suggestion");
        box.setMaxWidth(660);
        popup.getContent().add(box);
        popup.setAutoHide(false);
        popup.setHideOnEscape(false);
        // Se il fuoco è nella proposta (dopo un clic lì dentro) i tasti non passano dall'editor.
        popup.getScene().addEventFilter(KeyEvent.KEY_PRESSED, keys);
    }

    private void showSent(String sentText) {
        text.setText(sentText);
        // Una proposta che non viene da una richiesta all'assistente non ha un testo partito da mostrare.
        sent.setVisible(!sentText.isBlank());
        sent.setManaged(!sentText.isBlank());
    }

    /** Che cosa si sta aspettando prima di mandare la richiesta. */
    public void setStatus(String waiting) {
        status.setText(waiting);
    }

    /** La richiesta parte adesso, con questo testo. */
    public void sending(String sentText) {
        showSent(sentText);
        status.setText(I18n.t("ai.sending"));
    }

    /** Mostra la proposta vicino a una posizione del testo, in attesa della risposta. */
    public void show(int offset) {
        status.setText(I18n.t("ai.sending"));
        if (code.getScene() != null) {
            code.getScene().getStylesheets().forEach(s -> {
                if (!popup.getScene().getStylesheets().contains(s)) {
                    popup.getScene().getStylesheets().add(s);
                }
            });
        }
        Bounds b = code.getCharacterBoundsOnScreen(Math.max(0, Math.min(offset, code.getLength() - 1)),
                Math.max(0, Math.min(offset + 1, code.getLength()))).orElseGet(() -> code.localToScreen(
                code.getBoundsInLocal()));
        if (code.getScene() != null && code.getScene().getWindow() != null) {
            popup.show(code.getScene().getWindow(), b.getMinX(), b.getMaxY() + 4);
        }
        code.addEventFilter(KeyEvent.KEY_PRESSED, keys);
        code.textProperty().addListener(edits);
    }

    /** Il testo arrivato finora, in grigio. */
    public void streaming(String partial) {
        lines.getChildren().clear();
        for (String l : partial.split("\n", -1)) {
            Label label = new Label(l);
            label.getStyleClass().addAll("ai-diff-line", "ai-ghost");
            lines.getChildren().add(label);
        }
    }

    /**
     * La proposta è pronta: la differenza fra il testo di prima e quello nuovo.
     *
     * @param before il testo che la proposta sostituisce; vuoto per un'aggiunta
     * @param after il testo proposto
     * @param apply applica la proposta all'editor; si chiama solo all'accettazione
     */
    public void ready(String before, String after, Runnable apply) {
        this.onAccept = apply;
        ready = true;
        lines.getChildren().clear();
        List<LineDiff.Line> diff = LineDiff.diff(before, after);
        for (LineDiff.Line l : diff) {
            Label label = new Label(l.toString());
            label.getStyleClass().addAll("ai-diff-line", switch (l.op()) {
                case ADDED -> "ai-diff-added";
                case REMOVED -> "ai-diff-removed";
                case SAME -> "ai-diff-same";
            });
            label.setMaxWidth(Double.MAX_VALUE);
            lines.getChildren().add(label);
        }
        accept.setDisable(after.isBlank());
        status.setText(I18n.t("ai.suggestion.keys"));
    }

    /** La richiesta è fallita: si mostra il motivo, la proposta resta da chiudere. */
    public void failed(String message) {
        ready = false;
        accept.setDisable(true);
        status.setText("✗ " + message);
    }

    /** Chiamato se l'utente rifiuta mentre la risposta arriva: annulla la richiesta. */
    public void setOnCancel(Runnable cancel) {
        this.onCancel = cancel;
    }

    /** Accetta la proposta: il testo entra nell'editor, senza essere eseguito. */
    public void accept() {
        if (!ready || onAccept == null) {
            return;
        }
        applying = true;
        close();
        onAccept.run();
        code.requestFocus();
    }

    /** Rifiuta la proposta, o annulla la richiesta se la risposta sta arrivando. */
    public void reject() {
        if (applying) {
            return;
        }
        if (!ready && onCancel != null) {
            onCancel.run();
        }
        close();
    }

    private void close() {
        code.removeEventFilter(KeyEvent.KEY_PRESSED, keys);
        code.textProperty().removeListener(edits);
        popup.hide();
    }

    private void key(KeyEvent e) {
        if (e.getCode() == KeyCode.TAB && ready && !e.isShiftDown() && !e.isShortcutDown()) {
            accept();
            e.consume();
        } else if (e.getCode() == KeyCode.ESCAPE) {
            reject();
            e.consume();
        }
    }

    /** Vero se la proposta è aperta. */
    public boolean isShowing() {
        return popup.isShowing();
    }

    /** Vero se la proposta è pronta da accettare. */
    public boolean isReady() {
        return ready && popup.isShowing();
    }

    /** Le righe mostrate, per le prove. */
    public List<String> shownLines() {
        return lines.getChildren().stream().map(n -> ((Label) n).getText()).toList();
    }
}
