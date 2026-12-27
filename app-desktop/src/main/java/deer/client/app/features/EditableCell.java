package deer.client.app.features;

import deer.client.app.I18n;
import javafx.beans.property.StringProperty;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.TableCell;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

/**
 * Una cella di testo, con o senza elenco di proposte, che conferma con Invio,
 * con Tab, con il clic altrove e quando perde il fuoco; Esc annulla. Le celle
 * di JavaFX confermano solo con Invio e il resto perde il testo.
 */
final class EditableCell<R> extends TableCell<R, String> {
    private final ObservableList<String> choices;
    private final CellDraft draft = new CellDraft();
    private TextField field;
    private ComboBox<String> box;

    /** Senza proposte. */
    EditableCell() {
        this(null);
    }

    /** Con un elenco di proposte, in cui si può anche scrivere altro. */
    EditableCell(ObservableList<String> choices) {
        this.choices = choices;
        getStyleClass().add(choices == null ? "text-field-table-cell" : "combo-box-table-cell");
    }

    @Override
    public void startEdit() {
        super.startEdit();
        if (!isEditing() || !(getTableColumn().getCellObservableValue(getIndex()) instanceof StringProperty property)) {
            return;
        }
        if (field == null) {
            build();
        }
        String value = property.get() == null ? "" : property.get();
        if (box != null) {
            box.setValue(value);
        }
        field.setText(value);
        draft.begin(property);
        setText(null);
        setGraphic(editorNode());
        editorNode().requestFocus();
        field.selectAll();
    }

    private Node editorNode() {
        return box != null ? box : field;
    }

    private void build() {
        if (choices == null) {
            field = new TextField();
        } else {
            box = new ComboBox<>(choices);
            box.setEditable(true);
            box.setMaxWidth(Double.MAX_VALUE);
            box.setOnHidden(e -> {
                if (isEditing()) {
                    commitEdit(field.getText());
                }
            });
            field = box.getEditor();
        }
        field.setAccessibleText(I18n.t("access.cellEdit"));
        Node node = editorNode();
        node.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                draft.discard();
                cancelEdit();
                e.consume();
            } else if (e.getCode() == KeyCode.ENTER) {
                commitEdit(field.getText());
                e.consume();
            }
        });
        node.focusWithinProperty().addListener((o, was, now) -> {
            if (!now && isEditing()) {
                commitEdit(field.getText());
            }
        });
    }

    @Override
    public void commitEdit(String value) {
        draft.confirm(value);
        super.commitEdit(value);
        show(value);
    }

    @Override
    public void cancelEdit() {
        // La tabella annulla la modifica anche per un clic su un'altra cella: il testo si tiene.
        if (field != null) {
            draft.confirm(field.getText());
        }
        super.cancelEdit();
        show(getItem());
    }

    @Override
    protected void updateItem(String item, boolean empty) {
        super.updateItem(item, empty);
        if (empty) {
            setText(null);
            setGraphic(null);
        } else if (!isEditing()) {
            show(item);
        }
    }

    private void show(String value) {
        setGraphic(null);
        setText(isEmpty() ? null : value);
    }
}
