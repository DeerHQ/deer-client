package deer.client.app.grid;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * La finestra «Modifica in blocco»: sceglie che cosa fare sulle celle
 * selezionate e mostra in anteprima come cambiano, prima di scriverle nella
 * griglia come modifiche in sospeso. Il salvataggio resta quello di sempre,
 * con «Mostra SQL» e la conferma degli ambienti protetti.
 */
public final class BulkEditDialog {
    /** Le righe mostrate al massimo nell'anteprima. */
    public static final int PREVIEW_ROWS = 200;

    private BulkEditDialog() {}

    /**
     * Una riga dell'anteprima.
     *
     * @param column la colonna
     * @param before il valore di ora, come testo
     * @param after il valore nuovo, come testo
     */
    public record Preview(String column, String before, String after) {}

    /**
     * Apre la finestra.
     *
     * @param cells quante celle modificabili sono selezionate
     * @param numeric vero se tutte le colonne scelte sono numeriche: propone l'aritmetica
     * @param defaultProblem motivo per cui DEFAULT non si può applicare, o {@code null} se si può
     * @param preview calcola l'anteprima di una modifica, al più {@link #PREVIEW_ROWS} righe
     * @return la modifica scelta, se l'utente conferma
     */
    public static Optional<BulkEdit> show(int cells, boolean numeric, String defaultProblem,
            Function<BulkEdit, List<Preview>> preview) {
        Dialog<BulkEdit> d = new Dialog<>();
        d.initOwner(Fx.owner());
        d.setTitle(I18n.t("grid.bulk.title"));
        d.setHeaderText(I18n.t("grid.bulk.header", cells));
        d.getDialogPane().getStyleClass().add("grid-dialog");
        ToggleGroup kinds = new ToggleGroup();
        RadioButton set = radio(kinds, I18n.t("grid.bulk.set"), BulkEdit.Kind.SET);
        RadioButton toNull = radio(kinds, I18n.t("grid.bulk.null"), BulkEdit.Kind.NULL);
        RadioButton toDefault = radio(kinds, I18n.t("grid.bulk.default"), BulkEdit.Kind.DEFAULT);
        RadioButton replace = radio(kinds, I18n.t("grid.bulk.replace"), BulkEdit.Kind.REPLACE);
        RadioButton affix = radio(kinds, I18n.t("grid.bulk.affix"), BulkEdit.Kind.AFFIX);
        RadioButton arithmetic = radio(kinds, I18n.t("grid.bulk.arithmetic"), BulkEdit.Kind.ARITHMETIC);
        arithmetic.setDisable(!numeric);
        set.setSelected(true);
        TextField value = field(I18n.t("grid.bulk.value"));
        TextField find = field(I18n.t("grid.bulk.find"));
        TextField with = field(I18n.t("grid.bulk.with"));
        CheckBox regex = new CheckBox(I18n.t("grid.find.regex"));
        CheckBox ignoreCase = new CheckBox(I18n.t("grid.bulk.ignoreCase"));
        TextField prefix = field(I18n.t("grid.bulk.prefix"));
        TextField suffix = field(I18n.t("grid.bulk.suffix"));
        ComboBox<BulkEdit.Operator> operator = A11y.name(new ComboBox<>(FXCollections.observableArrayList(
                BulkEdit.Operator.values())), I18n.t("grid.bulk.operator"));
        operator.setValue(BulkEdit.Operator.ADD);
        operator.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(BulkEdit.Operator o) {
                return o == null ? "" : o.symbol();
            }

            @Override
            public BulkEdit.Operator fromString(String s) {
                return null;
            }
        });
        TextField operand = field(I18n.t("grid.bulk.operand"));

        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        int r = 0;
        form.addRow(r++, set, value);
        form.addRow(r++, toNull);
        form.addRow(r++, toDefault);
        form.addRow(r++, replace, find, with);
        form.add(new javafx.scene.layout.HBox(10, regex, ignoreCase), 1, r++, 2, 1);
        form.addRow(r++, affix, prefix, suffix);
        form.addRow(r, arithmetic, operator, operand);

        TableView<Preview> table = A11y.name(new TableView<>(), I18n.t("grid.bulk.preview"));
        table.getColumns().add(col(I18n.t("object.column"), Preview::column, 140));
        table.getColumns().add(col(I18n.t("grid.bulk.before"), Preview::before, 200));
        table.getColumns().add(col(I18n.t("grid.bulk.after"), Preview::after, 200));
        table.setPrefHeight(220);
        table.setPlaceholder(new Label(I18n.t("grid.bulk.noChange")));
        Label problem = new Label();
        problem.getStyleClass().add("muted");

        Runnable refresh = () -> {
            BulkEdit edit = read(kinds, value, find, with, regex, ignoreCase, prefix, suffix, operator, operand);
            String error = null;
            if (edit == null) {
                error = I18n.t("grid.bulk.badNumber");
            } else if (edit.kind() == BulkEdit.Kind.DEFAULT && defaultProblem != null) {
                error = defaultProblem;
            } else {
                try {
                    edit.validate();
                } catch (IllegalArgumentException e) {
                    error = Fx.message(e);
                }
            }
            Node ok = d.getDialogPane().lookupButton(ButtonType.OK);
            if (error != null) {
                problem.setText(error);
                table.getItems().clear();
                ok.setDisable(true);
                return;
            }
            List<Preview> rows = preview.apply(edit);
            table.getItems().setAll(rows);
            problem.setText(I18n.t("grid.bulk.changes", rows.size() >= PREVIEW_ROWS ? PREVIEW_ROWS + "+"
                    : String.valueOf(rows.size())));
            ok.setDisable(rows.isEmpty());
        };
        kinds.selectedToggleProperty().addListener((o, a, b) -> refresh.run());
        for (TextField f : List.of(value, find, with, prefix, suffix, operand)) {
            f.textProperty().addListener((o, a, b) -> refresh.run());
        }
        regex.setOnAction(e -> refresh.run());
        ignoreCase.setOnAction(e -> refresh.run());
        operator.setOnAction(e -> refresh.run());

        VBox box = new VBox(10, form, new Label(I18n.t("grid.bulk.preview")), table, problem);
        VBox.setVgrow(table, Priority.ALWAYS);
        box.setPadding(new Insets(4));
        d.getDialogPane().setContent(box);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        d.setResizable(true);
        refresh.run();
        d.setResultConverter(b -> b == ButtonType.OK
                ? read(kinds, value, find, with, regex, ignoreCase, prefix, suffix, operator, operand) : null);
        return d.showAndWait();
    }

    private static RadioButton radio(ToggleGroup group, String text, BulkEdit.Kind kind) {
        RadioButton r = new RadioButton(text);
        r.setToggleGroup(group);
        r.setUserData(kind);
        return r;
    }

    private static TextField field(String prompt) {
        TextField f = A11y.name(new TextField(), prompt);
        f.setPromptText(prompt);
        return f;
    }

    private static BulkEdit read(ToggleGroup kinds, TextField value, TextField find, TextField with, CheckBox regex,
            CheckBox ignoreCase, TextField prefix, TextField suffix, ComboBox<BulkEdit.Operator> operator,
            TextField operand) {
        BulkEdit.Kind kind = kinds.getSelectedToggle() == null ? BulkEdit.Kind.SET
                : (BulkEdit.Kind) kinds.getSelectedToggle().getUserData();
        return switch (kind) {
            case SET -> BulkEdit.set(value.getText());
            case NULL, DEFAULT -> BulkEdit.of(kind);
            case REPLACE -> BulkEdit.replace(find.getText(), with.getText(), regex.isSelected(),
                    ignoreCase.isSelected());
            case AFFIX -> BulkEdit.affix(prefix.getText(), suffix.getText());
            case ARITHMETIC -> {
                BigDecimal n = GridValues.number(operand.getText() == null ? "" : operand.getText().strip());
                yield n == null ? null : BulkEdit.arithmetic(operator.getValue(), n);
            }
        };
    }

    private static <T> TableColumn<T, String> col(String title, Function<T, String> value, double width) {
        TableColumn<T, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        return c;
    }
}
