package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.WindowFit;
import deer.client.sqltools.ParamValue;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;

/**
 * Chiede i valori dei parametri di una query ({@code :nome}, {@code ?},
 * {@code ${nome}}). Per ogni parametro si sceglie il tipo: testo (tra apici,
 * con gli apici raddoppiati), numero (controllato), NULL, o espressione SQL
 * scritta com'è. I valori restano in memoria per la volta successiva.
 */
final class ParametersDialog {
    /** Il tipo scelto per un parametro. */
    enum Kind {
        TEXT, NUMBER, NULL, EXPRESSION;

        @Override
        public String toString() {
            return switch (this) {
                case TEXT -> I18n.t("params.kind.text");
                case NUMBER -> I18n.t("params.kind.number");
                case NULL -> I18n.t("params.kind.null");
                case EXPRESSION -> I18n.t("params.kind.expression");
            };
        }
    }

    /** L'ultimo valore dato a un parametro. */
    record Remembered(Kind kind, String text) {}

    /** L'esito: valori da sostituire, oppure l'esecuzione senza sostituire nulla. */
    sealed interface Answer {
        record Values(Map<String, ParamValue> values) implements Answer {}

        record Unchanged() implements Answer {}
    }

    private ParametersDialog() {}

    static Optional<Answer> ask(List<String> names, Map<String, Remembered> memory) {
        Dialog<Answer> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("params.title"));
        dialog.setHeaderText(I18n.t("params.header"));
        dialog.getDialogPane().getStyleClass().add("params-dialog");
        ButtonType run = new ButtonType(I18n.t("params.run"), ButtonBar.ButtonData.OK_DONE);
        ButtonType raw = new ButtonType(I18n.t("params.noSubstitution"), ButtonBar.ButtonData.OTHER);
        dialog.getDialogPane().getButtonTypes().addAll(run, raw, ButtonType.CANCEL);
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        grid.setPadding(new Insets(8));
        Map<String, TextField> fields = new LinkedHashMap<>();
        Map<String, ComboBox<Kind>> kinds = new LinkedHashMap<>();
        int row = 0;
        for (String name : names) {
            Remembered last = memory.getOrDefault(name, new Remembered(Kind.TEXT, ""));
            Label label = new Label(name.chars().allMatch(Character::isDigit) ? "? #" + name : name);
            TextField field = new TextField(last.text());
            field.setPrefColumnCount(28);
            ComboBox<Kind> kind = new ComboBox<>(FXCollections.observableArrayList(Kind.values()));
            kind.setValue(last.kind());
            field.disableProperty().bind(kind.valueProperty().isEqualTo(Kind.NULL));
            GridPane.setHgrow(field, Priority.ALWAYS);
            // Il nome del parametro è l'etichetta del valore; il tipo dice di quale parametro è.
            label.setLabelFor(field);
            kind.setAccessibleText(I18n.t("access.paramType", label.getText()));
            // Il tipo entra nella griglia dopo tutti i valori: così Tab passa da un valore al successivo.
            grid.add(label, 0, row);
            grid.add(field, 2, row++);
            fields.put(name, field);
            kinds.put(name, kind);
        }
        int kindRow = 0;
        for (ComboBox<Kind> kind : kinds.values()) {
            grid.add(kind, 1, kindRow++);
        }
        Label hint = new Label(I18n.t("params.hint"));
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        grid.add(hint, 0, row, 3, 1);
        // Con molti parametri scorrono i campi: i pulsanti restano nello schermo.
        WindowFit.scrolling(dialog, grid);
        // Dopo la comparsa, quando la barra ha già dato il fuoco al pulsante predefinito. Non Fx.later, che qui
        // eseguirebbe subito, né setOnShown, che arriva prima della finestra.
        Platform.runLater(() -> fields.values().stream().filter(f -> !f.isDisabled()).findFirst().ifPresent(f -> {
            f.requestFocus();
            f.selectAll();
        }));
        dialog.getDialogPane().lookupButton(run).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            for (var entry : kinds.entrySet()) {
                if (entry.getValue().getValue() == Kind.NUMBER && !isNumber(fields.get(entry.getKey()).getText())) {
                    Fx.error(I18n.t("params.title"), I18n.t("params.notNumber", entry.getKey()));
                    e.consume();
                    return;
                }
            }
        });
        dialog.setResultConverter(button -> {
            if (button == raw) {
                return new Answer.Unchanged();
            }
            if (button != run) {
                return null;
            }
            Map<String, ParamValue> values = new LinkedHashMap<>();
            for (String name : names) {
                Kind k = kinds.get(name).getValue();
                String text = fields.get(name).getText();
                memory.put(name, new Remembered(k, text));
                values.put(name, switch (k) {
                    case TEXT -> ParamValue.string(text);
                    case NUMBER -> ParamValue.number(text.strip());
                    case NULL -> ParamValue.nullValue();
                    case EXPRESSION -> ParamValue.raw(text);
                });
            }
            return new Answer.Values(values);
        });
        return dialog.showAndWait();
    }

    /** Lo stesso controllo di {@link ParamValue#number}, che poi il valore deve superare. */
    static boolean isNumber(String text) {
        try {
            ParamValue.number(text);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
