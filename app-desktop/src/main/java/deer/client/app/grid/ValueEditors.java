package deer.client.app.grid;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.widgets.JsonFormatter;
import deer.client.db.ValueKind;
import deer.client.engine.DataEditor;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.control.cell.TextFieldListCell;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * Gli editor dei tipi speciali, nella cella e nel pannello «Valore»: lista
 * per gli array, scelta tra i valori ammessi per i tipi enumerati, «Genera»
 * per gli UUID, le parti di un intervallo, e il controllo del JSON prima di
 * salvarlo. Il genere della colonna lo decide il plugin
 * ({@code DatabasePlugin.valueKind} e {@code enumValues}); qui solo testo.
 */
public final class ValueEditors {
    /**
     * Una voce di un elenco, distinta da come si mostra: un testo {@code [NULL]} o {@code [DEFAULT]} è un dato,
     * non la parola del database.
     *
     * @param value il testo, {@code null} per NULL o {@link DataEditor#DEFAULT_MARKER}
     */
    record Choice(Object value) {
        static final Choice NULL = new Choice(null);

        /** Vero se è un dato, non NULL o DEFAULT. */
        boolean isText() {
            return value instanceof String;
        }

        String text() {
            return value == null ? null : value.toString();
        }

        /** Come si legge: NULL e DEFAULT senza parentesi, come nella pillola della griglia. */
        @Override
        public String toString() {
            return value == null ? "NULL" : DataEditor.isDefault(value) ? "DEFAULT" : text();
        }
    }

    /** La classe di stile di un editor con un valore non valido. */
    public static final String INVALID = "value-invalid";

    private ValueEditors() {}

    /**
     * Il problema del testo per una colonna del genere dato, o {@code null}
     * se va bene: JSON non valido, UUID o intervallo scritti male, valore
     * fuori dalla lista di un tipo enumerato.
     *
     * @param enumValues i valori ammessi, vuoto se la colonna non è enumerata
     */
    public static String problem(ValueKind kind, List<String> enumValues, String text) {
        if (text == null || enumValues.isEmpty() && text.equals(DataEditor.DEFAULT_TEXT)) {
            return null;
        }
        if (!enumValues.isEmpty() && !enumValues.contains(text)) {
            return I18n.t("grid.type.enumInvalid", text);
        }
        return switch (kind) {
            case JSON -> JsonFormatter.isValid(text.strip()) ? null : I18n.t("grid.type.jsonInvalid");
            case UUID -> isUuid(text) ? null : I18n.t("grid.type.uuidInvalid");
            case INTERVAL -> IntervalText.isValid(text) ? null : I18n.t("grid.type.intervalInvalid");
            case ARRAY -> {
                try {
                    ArrayText.parse(text);
                    yield null;
                } catch (IllegalArgumentException e) {
                    yield Fx.message(e);
                }
            }
            case PLAIN -> null;
        };
    }

    /**
     * Il problema del testo scritto in una colonna booleana, o {@code null} se si
     * può salvare o se la colonna non è booleana.
     */
    public static String booleanProblem(int jdbcType, String typeName, String text) {
        boolean bool = jdbcType == java.sql.Types.BOOLEAN || "bool".equalsIgnoreCase(typeName)
                || "boolean".equalsIgnoreCase(typeName);
        if (!bool || text == null || text.equals(DataEditor.NULL_MARKER)
                || text.equals(DataEditor.DEFAULT_TEXT) || text.isBlank()
                || DataEditor.isBoolean(text)) {
            return null;
        }
        return I18n.t("grid.type.booleanInvalid");
    }

    /** Vero se il testo è un UUID nella forma con i trattini. */
    public static boolean isUuid(String text) {
        String s = text.strip();
        if (!s.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
            return false;
        }
        try {
            UUID.fromString(s);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Un UUID nuovo, casuale. */
    public static String newUuid() {
        return UUID.randomUUID().toString();
    }

    // -------------------------------------------------------------- nella cella

    /**
     * Un editor di cella.
     *
     * @param node ciò che si mette nella cella
     * @param confirm chiude l'editor: scrive il valore se è cambiato, altrimenti annulla. Falso se il valore non è
     *     valido, e l'editor resta aperto
     */
    public record CellEditor(Node node, BooleanSupplier confirm) {}

    /**
     * L'editor della cella per una colonna speciale, o {@code null} per il
     * campo di testo normale.
     *
     * @param commit riceve il testo nuovo ({@code null} per NULL)
     * @param cancel annulla la modifica
     * @param delimiter il separatore degli elementi, per un array
     */
    public static CellEditor cellEditor(ValueKind kind, List<String> enumValues, Object value,
            Consumer<String> commit, Runnable cancel, char delimiter) {
        String text = value == null ? "" : GridValues.text(value);
        if (!enumValues.isEmpty()) {
            ObservableList<Choice> choices = FXCollections.observableArrayList();
            enumValues.forEach(v -> choices.add(new Choice(v)));
            choices.add(Choice.NULL);
            ComboBox<Choice> combo = A11y.name(new ComboBox<>(choices), I18n.t("access.cellEdit"));
            combo.setCellFactory(l -> new ChoiceCell());
            combo.setButtonCell(new ChoiceCell());
            combo.setValue(value == null ? Choice.NULL : new Choice(DataEditor.isDefault(value) ? value : text));
            combo.setMaxWidth(Double.MAX_VALUE);
            combo.setOnAction(e -> commit.accept(combo.getValue().text()));
            escape(combo, cancel);
            javafx.application.Platform.runLater(combo::show);
            // Una scelta si scrive da sé: qui l'elenco è rimasto com'era.
            return new CellEditor(combo, () -> {
                cancel.run();
                return true;
            });
        }
        if (kind == ValueKind.PLAIN) {
            return null;
        }
        TextField field = A11y.name(new TextField(text), I18n.t("access.cellEdit"));
        HBox.setHgrow(field, Priority.ALWAYS);
        escape(field, cancel);
        BooleanSupplier confirm = () -> {
            if (field.getText().equals(text)) {
                // Anche un NULL lasciato com'era: il testo vuoto non sarebbe valido.
                cancel.run();
                return true;
            }
            String p = problem(kind, enumValues, field.getText());
            if (p != null) {
                mark(field, p);
                return false;
            }
            commit.accept(field.getText());
            return true;
        };
        field.setOnAction(e -> confirm.getAsBoolean());
        field.textProperty().addListener((o, a, b) -> mark(field, problem(kind, enumValues, b)));
        Button extra = switch (kind) {
            case UUID -> smallButton("⟳", I18n.t("grid.type.generate"), () -> commit.accept(newUuid()));
            case ARRAY -> smallButton("…", I18n.t("grid.type.editList"), () -> editArray(field.getText(),
                    delimiter).ifPresent(commit));
            case INTERVAL -> smallButton("…", I18n.t("grid.type.editInterval"), () -> editInterval(field.getText())
                    .ifPresent(commit));
            default -> null;
        };
        HBox box = extra == null ? new HBox(field) : new HBox(2, field, extra);
        box.setAlignment(Pos.CENTER_LEFT);
        box.focusedProperty().addListener((o, a, b) -> {
            if (b) {
                field.requestFocus();
            }
        });
        javafx.application.Platform.runLater(() -> {
            field.requestFocus();
            field.selectAll();
        });
        return new CellEditor(box, confirm);
    }

    private static void escape(Node node, Runnable cancel) {
        node.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                cancel.run();
                e.consume();
            }
        });
    }

    /** Segna in rosso il campo se c'è un problema, e lo dice nel suggerimento. */
    public static void mark(TextField field, String problem) {
        field.getStyleClass().remove(INVALID);
        field.setTooltip(problem == null ? null : new Tooltip(problem));
        if (problem != null) {
            field.getStyleClass().add(INVALID);
        }
    }

    private static Button smallButton(String text, String tip, Runnable action) {
        Button b = A11y.name(new Button(text), tip);
        b.setTooltip(new Tooltip(tip));
        b.getStyleClass().add("cell-editor-button");
        b.setOnAction(e -> action.run());
        b.setFocusTraversable(false);
        return b;
    }

    // ------------------------------------------------------- nel pannello Valore

    /**
     * Gli strumenti del pannello «Valore» per una colonna speciale, o
     * {@code null} se non ce ne sono.
     *
     * @param editable vero se la cella si può modificare
     * @param commit riceve il testo nuovo da scrivere nella cella
     * @param delimiter il separatore degli elementi, per un array
     */
    public static Node valueTools(ValueKind kind, List<String> enumValues, Object value, boolean editable,
            Consumer<String> commit, char delimiter) {
        String text = value == null ? "" : GridValues.text(value);
        HBox box = new HBox(6);
        box.setAlignment(Pos.CENTER_LEFT);
        box.getStyleClass().add("value-type-tools");
        if (!enumValues.isEmpty()) {
            ComboBox<String> combo = A11y.name(new ComboBox<>(FXCollections.observableArrayList(enumValues)),
                    I18n.t("grid.type.enumChoose"));
            combo.setValue(value == null ? null : text);
            combo.setPromptText(I18n.t("grid.type.enumChoose"));
            combo.setDisable(!editable);
            combo.setOnAction(e -> {
                if (combo.getValue() != null && !combo.getValue().equals(text)) {
                    commit.accept(combo.getValue());
                }
            });
            box.getChildren().addAll(new Label(I18n.t("grid.type.enum", enumValues.size())), combo);
            return box;
        }
        switch (kind) {
            case UUID -> {
                Button generate = new Button(I18n.t("grid.type.generate"));
                generate.setDisable(!editable);
                generate.setOnAction(e -> commit.accept(newUuid()));
                box.getChildren().addAll(new Label("UUID"), generate);
            }
            case ARRAY -> {
                int n;
                try {
                    n = ArrayText.parse(text, delimiter).size();
                } catch (IllegalArgumentException e) {
                    n = -1;
                }
                Button list = new Button(I18n.t("grid.type.editList"));
                list.setDisable(!editable);
                list.setOnAction(e -> editArray(text, delimiter).ifPresent(commit));
                box.getChildren().addAll(new Label(n < 0 ? I18n.t("grid.type.arrayInvalid")
                        : I18n.t("grid.type.array", n)), list);
            }
            case INTERVAL -> {
                Button edit = new Button(I18n.t("grid.type.editInterval"));
                edit.setDisable(!editable);
                edit.setOnAction(e -> editInterval(text).ifPresent(commit));
                box.getChildren().addAll(new Label(I18n.t("grid.type.interval")), edit);
            }
            case JSON -> {
                boolean valid = value == null || JsonFormatter.isValid(text.strip());
                Label state = new Label(valid ? I18n.t("grid.type.jsonValid") : I18n.t("grid.type.jsonInvalid"));
                state.getStyleClass().add(valid ? "muted" : INVALID);
                box.getChildren().add(state);
            }
            case PLAIN -> {
                return null;
            }
        }
        return box;
    }

    // ------------------------------------------------------------------ finestre

    /** La lista degli elementi di un array: aggiunge, toglie, sposta, NULL. */
    public static Optional<String> editArray(String current) {
        return editArray(current, ',');
    }

    /** Come {@link #editArray(String)}, con il separatore del tipo. */
    public static Optional<String> editArray(String current, char delimiter) {
        List<String> elements;
        try {
            elements = new ArrayList<>(ArrayText.parse(current, delimiter));
        } catch (IllegalArgumentException e) {
            Fx.error(I18n.t("grid.type.editList"), e);
            return Optional.empty();
        }
        Dialog<String> d = new Dialog<>();
        d.initOwner(Fx.owner());
        d.setTitle(I18n.t("grid.type.editList"));
        d.setHeaderText(I18n.t("grid.type.editListHeader"));
        d.getDialogPane().getStyleClass().add("grid-dialog");
        ObservableList<Choice> items = FXCollections.observableArrayList();
        elements.forEach(e -> items.add(new Choice(e)));
        ListView<Choice> list = A11y.name(new ListView<>(items), I18n.t("grid.type.elements"));
        list.setEditable(true);
        list.setCellFactory(l -> new ElementCell());
        list.setPrefSize(360, 260);
        Button add = new Button(I18n.t("grid.type.add"));
        add.setOnAction(e -> {
            items.add(new Choice(""));
            list.getSelectionModel().selectLast();
            list.edit(items.size() - 1);
        });
        Button remove = new Button(I18n.t("grid.type.remove"));
        remove.setOnAction(e -> {
            int i = list.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                items.remove(i);
            }
        });
        Button setNull = new Button("NULL");
        setNull.setOnAction(e -> {
            int i = list.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                items.set(i, Choice.NULL);
            }
        });
        Button up = new Button("↑");
        A11y.name(up, I18n.t("grid.type.up"));
        up.setOnAction(e -> move(list, -1));
        Button down = new Button("↓");
        A11y.name(down, I18n.t("grid.type.down"));
        down.setOnAction(e -> move(list, 1));
        VBox buttons = new VBox(6, add, remove, setNull, up, down);
        buttons.getChildren().forEach(n -> ((Button) n).setMaxWidth(Double.MAX_VALUE));
        HBox box = new HBox(8, list, buttons);
        HBox.setHgrow(list, Priority.ALWAYS);
        box.setPadding(new Insets(4));
        d.getDialogPane().setContent(box);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        d.setResultConverter(b -> b == ButtonType.OK ? ArrayText.format(items.stream()
                .map(Choice::text).toList(), current, delimiter) : null);
        return d.showAndWait();
    }

    /** Una voce: NULL e DEFAULT in corsivo attenuato, un dato com'è. */
    private static void look(ListCell<Choice> cell, Choice item, boolean empty) {
        boolean word = !empty && item != null && !item.isText();
        cell.getStyleClass().remove("value-word");
        if (word) {
            cell.getStyleClass().add("value-word");
        }
    }

    private static final class ChoiceCell extends ListCell<Choice> {
        @Override
        protected void updateItem(Choice item, boolean empty) {
            super.updateItem(item, empty);
            setText(empty || item == null ? null : item.toString());
            look(this, item, empty);
        }
    }

    /** Un elemento di un array: NULL si apre come casella vuota, e uscirne senza scrivere lo lascia NULL. */
    static final class ElementCell extends TextFieldListCell<Choice> {
        ElementCell() {
            setConverter(new StringConverter<>() {
                @Override
                public String toString(Choice c) {
                    return c == null || !isEditing() ? String.valueOf(c) : c.isText() ? c.text() : "";
                }

                @Override
                public Choice fromString(String s) {
                    return s.isEmpty() && Choice.NULL.equals(getItem()) ? Choice.NULL : new Choice(s);
                }
            });
        }

        @Override
        public void updateItem(Choice item, boolean empty) {
            super.updateItem(item, empty);
            look(this, item, empty);
        }
    }

    private static void move(ListView<Choice> list, int delta) {
        int i = list.getSelectionModel().getSelectedIndex();
        int j = i + delta;
        if (i < 0 || j < 0 || j >= list.getItems().size()) {
            return;
        }
        Choice v = list.getItems().remove(i);
        list.getItems().add(j, v);
        list.getSelectionModel().select(j);
    }

    /** Le parti di un intervallo: anni, mesi, giorni, ore, minuti, secondi. */
    public static Optional<String> editInterval(String current) {
        IntervalText start;
        try {
            start = IntervalText.parse(current);
        } catch (IllegalArgumentException | ArithmeticException e) {
            start = IntervalText.ZERO;
        }
        IntervalText base = start;
        Dialog<String> d = new Dialog<>();
        d.initOwner(Fx.owner());
        d.setTitle(I18n.t("grid.type.editInterval"));
        d.setHeaderText(I18n.t("grid.type.editIntervalHeader"));
        d.getDialogPane().getStyleClass().add("grid-dialog");
        TextField y = number(I18n.t("grid.type.years"), String.valueOf(base.years()));
        TextField mo = number(I18n.t("grid.type.months"), String.valueOf(base.months()));
        TextField dd = number(I18n.t("grid.type.days"), String.valueOf(base.days()));
        TextField h = number(I18n.t("grid.type.hours"), String.valueOf(base.hours()));
        TextField mi = number(I18n.t("grid.type.minutes"), String.valueOf(base.minutes()));
        TextField s = number(I18n.t("grid.type.seconds"), base.seconds().stripTrailingZeros().toPlainString());
        Label preview = new Label();
        preview.getStyleClass().add("mono");
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        form.addRow(0, new Label(I18n.t("grid.type.years")), y, new Label(I18n.t("grid.type.months")), mo,
                new Label(I18n.t("grid.type.days")), dd);
        form.addRow(1, new Label(I18n.t("grid.type.hours")), h, new Label(I18n.t("grid.type.minutes")), mi,
                new Label(I18n.t("grid.type.seconds")), s);
        form.add(preview, 0, 2, 6, 1);
        Runnable update = () -> {
            String text = read(base, y, mo, dd, h, mi, s);
            preview.setText(text == null ? I18n.t("grid.type.intervalInvalid") : text);
            d.getDialogPane().lookupButton(ButtonType.OK).setDisable(text == null);
        };
        d.getDialogPane().setContent(form);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        for (TextField f : List.of(y, mo, dd, h, mi, s)) {
            f.textProperty().addListener((o, a, b) -> update.run());
        }
        update.run();
        d.setResultConverter(b -> b == ButtonType.OK ? read(base, y, mo, dd, h, mi, s) : null);
        return d.showAndWait();
    }

    private static TextField number(String name, String value) {
        TextField f = A11y.name(new TextField(value), name);
        f.setPrefColumnCount(5);
        return f;
    }

    private static String read(IntervalText base, TextField y, TextField mo, TextField d, TextField h, TextField mi,
            TextField s) {
        try {
            return base.with(Long.parseLong(y.getText().strip()), Long.parseLong(mo.getText().strip()),
                    Long.parseLong(d.getText().strip()), Long.parseLong(h.getText().strip()),
                    Long.parseLong(mi.getText().strip()), new BigDecimal(s.getText().strip())).format();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
