package deer.client.app.grid;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** Le finestre della griglia: colonne visibili, copia avanzata, regole di colore, SQL generato. */
public final class GridDialogs {
    private GridDialogs() {}

    private static <T> Dialog<T> dialog(String title) {
        Dialog<T> d = new Dialog<>();
        d.initOwner(Fx.owner());
        d.setTitle(title);
        d.setHeaderText(title);
        d.getDialogPane().getStyleClass().add("grid-dialog");
        return d;
    }

    /**
     * Sceglie le colonne visibili.
     *
     * @param names i nomi delle colonne, nell'ordine
     * @param hidden le posizioni delle colonne nascoste ora
     * @return le posizioni delle colonne da nascondere, se l'utente conferma
     */
    public static Optional<Set<Integer>> columns(List<String> names, Set<Integer> hidden) {
        Dialog<Set<Integer>> d = dialog(I18n.t("grid.columns.title"));
        List<CheckBox> boxes = new ArrayList<>();
        VBox list = new VBox(4);
        for (int i = 0; i < names.size(); i++) {
            CheckBox box = new CheckBox(names.get(i));
            box.setMnemonicParsing(false);
            box.setSelected(!hidden.contains(i));
            boxes.add(box);
            list.getChildren().add(box);
        }
        TextField search = new TextField();
        search.setPromptText(I18n.t("grid.columns.search"));
        search.textProperty().addListener((o, a, b) -> {
            String needle = b == null ? "" : b.strip().toLowerCase(java.util.Locale.ROOT);
            for (CheckBox box : boxes) {
                boolean show = needle.isEmpty() || box.getText().toLowerCase(java.util.Locale.ROOT).contains(needle);
                box.setVisible(show);
                box.setManaged(show);
            }
        });
        Button all = new Button(I18n.t("grid.columns.all"));
        all.setOnAction(e -> boxes.stream().filter(CheckBox::isVisible).forEach(b -> b.setSelected(true)));
        Button none = new Button(I18n.t("grid.columns.none"));
        none.setOnAction(e -> boxes.stream().filter(CheckBox::isVisible).forEach(b -> b.setSelected(false)));
        HBox buttons = new HBox(6, all, none);
        ScrollPane scroll = new ScrollPane(list);
        scroll.setFitToWidth(true);
        scroll.setPrefSize(320, 340);
        VBox content = new VBox(8, search, buttons, scroll);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        d.getDialogPane().setContent(content);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        d.setResultConverter(b -> {
            if (b != ButtonType.OK) {
                return null;
            }
            Set<Integer> out = new LinkedHashSet<>();
            for (int i = 0; i < boxes.size(); i++) {
                if (!boxes.get(i).isSelected()) {
                    out.add(i);
                }
            }
            return out;
        });
        return d.showAndWait();
    }

    /** Sceglie le opzioni della copia avanzata, partendo da quelle date. */
    public static Optional<CopyOptions> advancedCopy(CopyOptions initial) {
        Dialog<CopyOptions> d = dialog(I18n.t("grid.copy.title"));
        ComboBox<String> delimiter = new ComboBox<>(FXCollections.observableArrayList(
                I18n.t("grid.copy.tab"), ";", ",", "|", I18n.t("grid.copy.space")));
        delimiter.setEditable(true);
        delimiter.setValue(delimiterLabel(initial.delimiter()));
        CheckBox header = new CheckBox(I18n.t("grid.copy.header"));
        header.setSelected(initial.header());
        ToggleGroup quoting = new ToggleGroup();
        RadioButton never = radio(I18n.t("grid.copy.quoteNever"), CopyOptions.Quoting.NEVER, quoting);
        RadioButton needed = radio(I18n.t("grid.copy.quoteNeeded"), CopyOptions.Quoting.WHEN_NEEDED, quoting);
        RadioButton always = radio(I18n.t("grid.copy.quoteAlways"), CopyOptions.Quoting.ALWAYS, quoting);
        for (var t : quoting.getToggles()) {
            t.setSelected(t.getUserData() == initial.quoting());
        }
        ComboBox<String> quote = new ComboBox<>(FXCollections.observableArrayList("\"", "'"));
        quote.setValue(String.valueOf(initial.quote()));
        TextField nullText = new TextField(initial.nullText());
        nullText.setPromptText(I18n.t("grid.copy.nullEmpty"));
        ComboBox<String> lines = new ComboBox<>(FXCollections.observableArrayList("LF (\\n)", "CRLF (\\r\\n)"));
        lines.setValue(initial.lineSeparator().equals("\r\n") ? "CRLF (\\r\\n)" : "LF (\\n)");
        CheckBox rowsOnly = new CheckBox(I18n.t("grid.copy.selectedRows"));
        rowsOnly.setSelected(initial.selectedRowsOnly());
        CheckBox colsOnly = new CheckBox(I18n.t("grid.copy.selectedColumns"));
        colsOnly.setSelected(initial.selectedColumnsOnly());

        GridPane grid = form();
        int r = 0;
        grid.addRow(r++, new Label(I18n.t("grid.copy.delimiter")), delimiter);
        grid.addRow(r++, new Label(I18n.t("grid.copy.quoting")), new HBox(10, never, needed, always));
        grid.addRow(r++, new Label(I18n.t("grid.copy.quote")), quote);
        grid.addRow(r++, new Label(I18n.t("grid.copy.null")), nullText);
        grid.addRow(r++, new Label(I18n.t("grid.copy.lines")), lines);
        grid.add(header, 1, r++);
        grid.add(rowsOnly, 1, r++);
        grid.add(colsOnly, 1, r);
        d.getDialogPane().setContent(grid);
        ButtonType copy = new ButtonType(I18n.t("results.copy"), javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(copy, ButtonType.CANCEL);
        d.setResultConverter(b -> b != copy ? null : new CopyOptions(delimiterValue(delimiter.getValue()),
                header.isSelected(), (CopyOptions.Quoting) quoting.getSelectedToggle().getUserData(),
                quote.getValue() == null || quote.getValue().isEmpty() ? '"' : quote.getValue().charAt(0),
                nullText.getText(), lines.getValue().startsWith("CRLF") ? "\r\n" : "\n", rowsOnly.isSelected(),
                colsOnly.isSelected()));
        return d.showAndWait();
    }

    private static RadioButton radio(String text, CopyOptions.Quoting value, ToggleGroup group) {
        RadioButton b = new RadioButton(text);
        b.setUserData(value);
        b.setToggleGroup(group);
        return b;
    }

    private static String delimiterLabel(String delimiter) {
        return switch (delimiter) {
            case "\t" -> I18n.t("grid.copy.tab");
            case " " -> I18n.t("grid.copy.space");
            default -> delimiter;
        };
    }

    private static String delimiterValue(String label) {
        if (label == null || label.isEmpty() || label.equals(I18n.t("grid.copy.tab"))) {
            return "\t";
        }
        return label.equals(I18n.t("grid.copy.space")) ? " " : label;
    }

    private static GridPane form() {
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(8);
        grid.setPadding(new Insets(4));
        return grid;
    }

    /**
     * Modifica le regole di colore.
     *
     * @param columns i nomi delle colonne
     * @param rules le regole attuali
     * @return le regole nuove, se l'utente conferma
     */
    public static Optional<List<ColorRule>> colorRules(List<String> columns, List<ColorRule> rules) {
        Dialog<List<ColorRule>> d = dialog(I18n.t("grid.colors.title"));
        List<ColorRule.Column> choices = ColorRule.columns(columns);
        boolean hasDuplicateLabels = choices.stream().anyMatch(c -> c.occurrence() > 1);
        Map<ColorRule.Column, String> captions = new HashMap<>();
        for (int i = 0; i < choices.size(); i++) {
            ColorRule.Column choice = choices.get(i);
            captions.put(choice, hasDuplicateLabels ? (i + 1) + " · " + choice.label() : choice.label());
        }
        ListView<ColorRule> list = A11y.name(new ListView<>(FXCollections.observableArrayList(rules)),
                I18n.t("access.colorRules"));
        list.setPrefSize(460, 200);
        list.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(ColorRule rule, boolean empty) {
                super.updateItem(rule, empty);
                getStyleClass().removeIf(s -> s.startsWith("cell-rule-"));
                if (empty || rule == null) {
                    setText(null);
                } else {
                    setText(describe(rule, captions.getOrDefault(rule.column(), rule.column().label())));
                    getStyleClass().add(rule.color().styleClass());
                }
            }
        });
        ComboBox<ColorRule.Column> column = new ComboBox<>(FXCollections.observableArrayList(choices));
        column.setConverter(converter(captions::get));
        column.getSelectionModel().selectFirst();
        List<CellFilter.Operator> ops = new ArrayList<>(List.of(CellFilter.Operator.values()));
        ops.remove(CellFilter.Operator.IN);
        ComboBox<CellFilter.Operator> operator = new ComboBox<>(FXCollections.observableArrayList(ops));
        operator.setConverter(converter(GridDialogs::operatorLabel));
        operator.setValue(CellFilter.Operator.EQUAL);
        TextField value = new TextField();
        value.setPromptText(I18n.t("grid.colors.value"));
        value.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
                () -> operator.getValue() != null && operator.getValue().unary(), operator.valueProperty()));
        ComboBox<ColorRule.Color> color = new ComboBox<>(FXCollections.observableArrayList(ColorRule.Color.values()));
        color.setConverter(converter(GridDialogs::colorLabel));
        color.setValue(ColorRule.Color.GREEN);
        Button add = new Button(I18n.t("grid.colors.add"));
        add.setOnAction(e -> {
            if (column.getValue() != null && operator.getValue() != null && color.getValue() != null) {
                list.getItems().add(new ColorRule(column.getValue(), operator.getValue(), value.getText(),
                        color.getValue()));
            }
        });
        Button remove = new Button(I18n.t("grid.colors.remove"));
        remove.setOnAction(e -> {
            int i = list.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                list.getItems().remove(i);
            }
        });
        Button clear = new Button(I18n.t("grid.colors.clear"));
        clear.setOnAction(e -> list.getItems().clear());
        column.setAccessibleText(I18n.t("access.ruleColumn"));
        operator.setAccessibleText(I18n.t("access.ruleOperator"));
        value.setAccessibleText(I18n.t("grid.colors.value"));
        color.setAccessibleText(I18n.t("access.ruleColor"));
        HBox editor = new HBox(6, column, operator, value, color, add);
        editor.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(value, Priority.ALWAYS);
        Label hint = new Label(I18n.t("grid.colors.hint"));
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        VBox content = new VBox(8, editor, list, new HBox(6, remove, clear), hint);
        d.getDialogPane().setContent(content);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        d.setResultConverter(b -> b == ButtonType.OK ? List.copyOf(list.getItems()) : null);
        return d.showAndWait();
    }

    /** La regola in parole, per l'elenco. */
    private static String describe(ColorRule rule, String column) {
        return column + " " + operatorLabel(rule.operator())
                + (rule.operator().unary() ? "" : " " + rule.value()) + " → " + colorLabel(rule.color());
    }

    /** Come si mostra un operatore nei menu e nelle finestre. */
    public static String operatorLabel(CellFilter.Operator op) {
        return op == CellFilter.Operator.CONTAINS ? I18n.t("grid.op.contains") : op.symbol();
    }

    private static String colorLabel(ColorRule.Color c) {
        return switch (c) {
            case GREEN -> I18n.t("grid.color.green");
            case RED -> I18n.t("grid.color.red");
            case YELLOW -> I18n.t("grid.color.yellow");
            case BLUE -> I18n.t("grid.color.blue");
            case PURPLE -> I18n.t("grid.color.purple");
            case GRAY -> I18n.t("grid.color.gray");
        };
    }

    private static <T> StringConverter<T> converter(java.util.function.Function<T, String> f) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? "" : f.apply(value);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }

    /** Mostra un testo SQL generato, con un pulsante per copiarlo. */
    public static void showSql(String title, String sql) {
        Dialog<ButtonType> d = dialog(title);
        TextArea area = A11y.name(new TextArea(sql), I18n.t("access.sqlPreview"));
        area.setEditable(false);
        area.getStyleClass().add("output");
        area.setPrefSize(720, 320);
        d.getDialogPane().setContent(area);
        ButtonType copy = new ButtonType(I18n.t("results.copy"), javafx.scene.control.ButtonBar.ButtonData.LEFT);
        d.getDialogPane().getButtonTypes().addAll(copy, ButtonType.CLOSE);
        Button copyButton = (Button) d.getDialogPane().lookupButton(copy);
        copyButton.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            ClipboardContent content = new ClipboardContent();
            // Non il testo dell'area, che toglie i caratteri di controllo.
            content.putString(sql);
            Clipboard.getSystemClipboard().setContent(content);
            e.consume();
        });
        d.showAndWait();
    }
}
