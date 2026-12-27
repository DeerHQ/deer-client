package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.sqleditor.PlanHighlighter;
import deer.client.app.ui.A11y;
import deer.client.app.ui.PlainCodeArea;
import java.util.Collection;
import java.util.List;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.BorderPane;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.model.StyleSpansBuilder;

/**
 * Il piano di esecuzione come testo, evidenziato: costi, righe e tempi, le
 * letture complete in rosso, quelle per indice in verde, i join. A sinistra
 * la struttura dei nodi: un clic porta alla riga.
 */
public final class PlanTextView extends BorderPane {
    private final CodeArea text = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()), I18n.t("access.planText"));
    private final ListView<PlanHighlighter.Node> nodes = A11y.name(new ListView<>(), I18n.t("writing.plan.nodes"));

    PlanTextView() {
        text.setEditable(false);
        text.getStyleClass().add("sql-plan-text");
        nodes.getStyleClass().add("sql-plan-nodes");
        nodes.setPlaceholder(new Label(I18n.t("writing.plan.noNodes")));
        nodes.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(PlanHighlighter.Node node, boolean empty) {
                super.updateItem(node, empty);
                getStyleClass().removeAll(PlanHighlighter.FULL_SCAN, PlanHighlighter.INDEX_SCAN,
                        PlanHighlighter.JOIN, PlanHighlighter.OPERATION);
                if (empty || node == null) {
                    setText(null);
                    return;
                }
                setText("  ".repeat(Math.min(12, node.depth() / 2)) + node.label());
                getStyleClass().add(node.style());
            }
        });
        nodes.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null && b.line() < text.getParagraphs().size()) {
                text.moveTo(b.line(), 0);
                text.showParagraphAtTop(Math.max(0, b.line() - 2));
            }
        });
        SplitPane split = new SplitPane(nodes, new VirtualizedScrollPane<>(text));
        split.setDividerPositions(0.3);
        setCenter(split);
    }

    /**
     * Mostra un piano.
     *
     * @param plan il piano come testo
     */
    void setText(String plan) {
        String value = plan == null ? "" : plan;
        text.replaceText(value);
        List<PlanHighlighter.Span> spans = PlanHighlighter.spans(value);
        if (!value.isEmpty()) {
            StyleSpansBuilder<Collection<String>> b = new StyleSpansBuilder<>();
            int at = 0;
            for (PlanHighlighter.Span s : spans) {
                b.add(List.of(), s.start() - at);
                b.add(List.of(s.style()), s.end() - s.start());
                at = s.end();
            }
            b.add(List.of(), value.length() - at);
            text.setStyleSpans(0, b.create());
        }
        nodes.getItems().setAll(PlanHighlighter.nodes(value));
        // Il testo appena messo lascia il cursore in fondo, e la vista lo segue.
        text.moveTo(0);
        text.requestFollowCaret();
    }

    /** @return il piano mostrato */
    public String getText() {
        return text.getText();
    }

    /** @return i nodi mostrati nella struttura */
    List<PlanHighlighter.Node> nodes() {
        return List.copyOf(nodes.getItems());
    }

    /** @return gli stili del testo, per le prove */
    List<String> stylesAt(int index) {
        return List.copyOf(text.getStyleOfChar(index));
    }

    /**
     * Il testo non si modifica mai: il metodo c'è perché la vista prende il
     * posto di un'area di testo.
     *
     * @param editable ignorato
     */
    void setEditable(boolean editable) {
        text.setEditable(false);
    }
}
