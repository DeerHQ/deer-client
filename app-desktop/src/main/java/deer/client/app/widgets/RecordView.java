package deer.client.app.widgets;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

/**
 * Vista «record»: una riga del risultato in verticale, una riga per colonna
 * con nome (e tipo) e valore; NULL si vede come {@code [NULL]} in grigio. In
 * alto la navigazione alla riga precedente e successiva, che chiede le righe
 * a chi la usa con {@link #setOnPrevious(Runnable)} e
 * {@link #setOnNext(Runnable)}, la posizione, un filtro per nome di colonna
 * e la copia (anche con Ctrl/Cmd+C) delle righe selezionate, o di tutte.
 */
public final class RecordView extends BorderPane {
    /** Caratteri mostrati al massimo per un valore. */
    public static final int MAX_CELL_CHARS = 2_000;

    /**
     * Una riga della vista: una colonna del record.
     *
     * @param index posizione della colonna nel risultato
     * @param name nome della colonna
     * @param type nome del tipo, anche vuoto
     * @param value il valore, null per NULL
     */
    public record Field(int index, String name, String type, Object value) {}

    private final ObservableList<Field> fields = FXCollections.observableArrayList();
    private final FilteredList<Field> filtered = new FilteredList<>(fields);
    private final TableView<Field> table = A11y.name(new TableView<>(filtered), I18n.t("access.recordTable"));
    private final Button previous = new Button();
    private final Button next = new Button();
    private final Label position = new Label();
    private final TextField filter = new TextField();
    private final Button copy = new Button();
    private Runnable onPrevious;
    private Runnable onNext;
    private IntConsumer onOpenValue;

    /** Crea la vista vuota. */
    public RecordView() {
        getStyleClass().add("record-view");
        Icons.only(previous, Icon.CHEVRON_LEFT, I18n.t("widgets.record.previous"));
        Icons.only(next, Icon.CHEVRON_RIGHT, I18n.t("widgets.record.next"));
        previous.setOnAction(e -> {
            if (onPrevious != null) {
                onPrevious.run();
            }
        });
        next.setOnAction(e -> {
            if (onNext != null) {
                onNext.run();
            }
        });
        previous.setDisable(true);
        next.setDisable(true);
        position.getStyleClass().add("record-position");
        position.setMinWidth(Region.USE_PREF_SIZE);
        filter.setPromptText(I18n.t("widgets.record.filter"));
        filter.setPrefColumnCount(14);
        filter.textProperty().addListener((o, a, b) -> {
            String q = b == null ? "" : b.strip().toLowerCase(Locale.ROOT);
            filtered.setPredicate(q.isEmpty() ? null : f -> f.name().toLowerCase(Locale.ROOT).contains(q));
        });
        copy.setText(I18n.t("widgets.record.copy"));
        Icons.with(copy, Icon.COPY);
        copy.setOnAction(e -> copySelection());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox bar = new HBox(6, previous, position, next, spacer, filter, copy);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().addAll("record-toolbar", "flat-buttons");
        setTop(bar);

        TableColumn<Field, Field> nameCol = new TableColumn<>(I18n.t("widgets.record.column"));
        nameCol.setCellValueFactory(c -> new ReadOnlyObjectWrapper<>(c.getValue()));
        nameCol.setCellFactory(c -> new NameCell());
        nameCol.setPrefWidth(200);
        nameCol.setSortable(false);
        TableColumn<Field, Field> valueCol = new TableColumn<>(I18n.t("widgets.record.value"));
        valueCol.setCellValueFactory(c -> new ReadOnlyObjectWrapper<>(c.getValue()));
        valueCol.setCellFactory(c -> new ValueCell());
        valueCol.setSortable(false);
        valueCol.setPrefWidth(400);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getColumns().add(nameCol);
        table.getColumns().add(valueCol);
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.setPlaceholder(new Label(I18n.t("widgets.record.empty")));
        table.setRowFactory(t -> {
            TableRow<Field> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty() && onOpenValue != null) {
                    onOpenValue.accept(row.getItem().index());
                }
            });
            return row;
        });
        KeyCombination copyKey = new KeyCodeCombination(KeyCode.C, KeyCombination.SHORTCUT_DOWN);
        table.setOnKeyPressed(e -> {
            if (copyKey.match(e)) {
                copySelection();
                e.consume();
            } else if (e.getCode() == KeyCode.ENTER && onOpenValue != null) {
                Field f = table.getSelectionModel().getSelectedItem();
                if (f != null) {
                    onOpenValue.accept(f.index());
                    e.consume();
                }
            }
        });
        MenuItem copyValue = new MenuItem(I18n.t("widgets.record.copyValue"));
        copyValue.setOnAction(e -> {
            Field f = table.getSelectionModel().getSelectedItem();
            if (f != null) {
                put(ValueFormats.copyText(f.value()));
            }
        });
        MenuItem copyName = new MenuItem(I18n.t("widgets.record.copyName"));
        copyName.setOnAction(e -> {
            Field f = table.getSelectionModel().getSelectedItem();
            if (f != null) {
                put(f.name());
            }
        });
        MenuItem copyRows = new MenuItem(I18n.t("widgets.record.copy"));
        copyRows.setOnAction(e -> copySelection());
        table.setContextMenu(new ContextMenu(copyValue, copyName, copyRows));
        A11y.contextMenuKey(table);
        setCenter(table);
    }

    /**
     * Mostra una riga. Le tre liste vanno lette in parallelo; {@code typeNames}
     * può essere null o più corta (tipo vuoto).
     */
    public void show(List<String> columnNames, List<String> typeNames, List<?> values) {
        List<Field> list = new ArrayList<>(columnNames.size());
        for (int i = 0; i < columnNames.size(); i++) {
            String type = typeNames != null && i < typeNames.size() && typeNames.get(i) != null ? typeNames.get(i) : "";
            Object v = values != null && i < values.size() ? values.get(i) : null;
            list.add(new Field(i, columnNames.get(i), type, v));
        }
        int selected = table.getSelectionModel().getSelectedIndex();
        fields.setAll(list);
        if (selected >= 0 && selected < filtered.size()) {
            table.getSelectionModel().clearAndSelect(selected);
        }
    }

    /** Svuota la vista e spegne la navigazione. */
    public void clear() {
        fields.clear();
        position.setText("");
        setHasPrevious(false);
        setHasNext(false);
    }

    /**
     * La posizione della riga mostrata, contata da 0, e il numero di righe;
     * {@code rowCount < 0} se non è noto.
     */
    public void setPosition(int rowIndex, int rowCount) {
        if (rowIndex < 0) {
            position.setText("");
        } else if (rowCount < 0) {
            position.setText(I18n.t("widgets.record.row", rowIndex + 1));
        } else {
            position.setText(I18n.t("widgets.record.rowOf", rowIndex + 1, rowCount));
        }
    }

    /** Chi mostra la riga precedente (di solito richiamando {@link #show}). */
    public void setOnPrevious(Runnable action) {
        this.onPrevious = action;
    }

    /** Chi mostra la riga successiva. */
    public void setOnNext(Runnable action) {
        this.onNext = action;
    }

    /** Abilita il pulsante della riga precedente. */
    public void setHasPrevious(boolean has) {
        previous.setDisable(!has);
    }

    /** Abilita il pulsante della riga successiva. */
    public void setHasNext(boolean has) {
        next.setDisable(!has);
    }

    /** Doppio clic o Invio su una colonna: riceve l'indice della colonna, per aprire il valore. */
    public void setOnOpenValue(IntConsumer action) {
        this.onOpenValue = action;
    }

    /** Le colonne mostrate ora, senza filtro. */
    public List<Field> fields() {
        return List.copyOf(fields);
    }

    private void copySelection() {
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(this)) {
            return;
        }
        List<Field> chosen = table.getSelectionModel().getSelectedItems();
        List<Field> source = chosen.isEmpty() ? filtered : chosen;
        put(ValueFormats.recordText(source.stream().map(Field::name).toList(),
                source.stream().map(Field::value).toList()));
    }

    private static void put(String text) {
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    private static final class NameCell extends TableCell<Field, Field> {
        {
            // La riga è fatta di icone ed etichette: il lettore di schermo ne legge i testi.
            deer.client.app.ui.A11y.readGraphic(this);
        }

        private final Label name = new Label();
        private final Label type = new Label();
        private final HBox box = new HBox(6, name, type);

        NameCell() {
            name.getStyleClass().add("record-name");
            type.getStyleClass().add("record-type");
            box.setAlignment(Pos.CENTER_LEFT);
        }

        @Override
        protected void updateItem(Field item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            if (empty || item == null) {
                setGraphic(null);
                setTooltip(null);
            } else {
                name.setText(item.name());
                type.setText(item.type());
                setGraphic(box);
            }
        }
    }

    private static final class ValueCell extends TableCell<Field, Field> {
        {
            // La riga è fatta di icone ed etichette: il lettore di schermo ne legge i testi.
            deer.client.app.ui.A11y.readGraphic(this);
        }

        @Override
        protected void updateItem(Field item, boolean empty) {
            super.updateItem(item, empty);
            getStyleClass().remove("record-null");
            if (empty || item == null) {
                setText(null);
            } else if (item.value() == null) {
                setText("[NULL]");
                getStyleClass().add("record-null");
            } else {
                setText(ValueFormats.cellText(item.value(), MAX_CELL_CHARS));
            }
        }
    }
}
