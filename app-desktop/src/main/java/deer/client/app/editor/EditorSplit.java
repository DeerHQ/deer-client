package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.PlainCodeArea;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.SplitPane;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.LineNumberFactory;

/**
 * Due viste dello stesso testo, con cursore e scorrimento propri. Condividono il documento, quindi una modifica
 * si vede subito nell'altra, e «Annulla» resta quello della prima. I comandi dell'editor agiscono sulla prima
 * vista: prima di ognuno le si dà il cursore della seconda.
 */
final class EditorSplit {
    static final String NONE = "";
    static final String BELOW = "below";
    static final String SIDE = "side";

    private final BorderPane pane;
    private final PlainCodeArea area;
    private Node single;
    private String mode = NONE;

    EditorSplit(BorderPane pane, PlainCodeArea area) {
        this.pane = pane;
        this.area = area;
    }

    String mode() {
        return mode;
    }

    void show(String wanted) {
        if (wanted == null || wanted.equals(mode)) {
            return;
        }
        if (!NONE.equals(mode)) {
            SplitPane shown = (SplitPane) pane.getCenter();
            shown.getItems().clear();
            pane.setCenter(single);
        }
        mode = NONE;
        if (!BELOW.equals(wanted) && !SIDE.equals(wanted)) {
            return;
        }
        single = pane.getCenter();
        pane.setCenter(null);
        SplitPane split = new SplitPane(single, new VirtualizedScrollPane<>(second()));
        split.setOrientation(BELOW.equals(wanted) ? Orientation.VERTICAL : Orientation.HORIZONTAL);
        pane.setCenter(split);
        mode = wanted;
    }

    private PlainCodeArea second() {
        PlainCodeArea second = new PlainCodeArea(area.getContent());
        second.setUndoManager(org.fxmisc.richtext.util.UndoUtils.noOpUndoManager());
        second.setHistoryStep((redo, step) -> {
            if (redo) {
                area.redo();
            } else {
                area.undo();
            }
        });
        second.setParagraphGraphicFactory(LineNumberFactory.get(second));
        second.getStyleClass().setAll(area.getStyleClass());
        second.getStylesheets().setAll(area.getStylesheets());
        second.setStyle(area.getStyle());
        A11y.name(second, I18n.t("access.sqlCode"));
        second.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.isShortcutDown() || e.getCode().isFunctionKey()) {
                carry(second);
            }
        });
        second.focusedProperty().addListener((o, was, focused) -> {
            if (!focused) {
                carry(second);
            }
        });
        return second;
    }

    private void carry(PlainCodeArea second) {
        int length = area.getLength();
        area.selectRange(Math.min(second.getAnchor(), length), Math.min(second.getCaretPosition(), length));
    }
}
