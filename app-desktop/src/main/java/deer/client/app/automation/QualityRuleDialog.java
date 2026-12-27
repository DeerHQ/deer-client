package deer.client.app.automation;

import deer.client.analysis.quality.QualityRule;
import deer.client.analysis.quality.QualityStore;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.List;
import java.util.Optional;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.util.StringConverter;

/** Crea o modifica una regola di qualità dei dati: il tipo decide quali campi servono. */
final class QualityRuleDialog {
    private QualityRuleDialog() {}

    /**
     * Il dialogo.
     *
     * @param rule quella da modificare, o {@code null}
     * @param newId l'id di una regola nuova
     */
    static Optional<QualityRule> edit(QualityRule rule, String newId) {
        Dialog<QualityRule> dialog = new Dialog<>();
        dialog.setTitle(I18n.t(rule == null ? "quality.rule.new" : "quality.rule.edit"));
        if (Fx.owner() != null) {
            dialog.initOwner(Fx.owner());
        }
        ButtonType ok = new ButtonType(I18n.t("an.save"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        AnalysisStyles.apply(dialog.getDialogPane());
        TextField name = field(rule == null ? "" : rule.name(), "quality.rule.name");
        ComboBox<QualityRule.Kind> kind = A11y.name(new ComboBox<>(), I18n.t("quality.rule.kind"));
        kind.getItems().setAll(QualityRule.Kind.values());
        kind.setConverter(new StringConverter<>() {
            @Override
            public String toString(QualityRule.Kind k) {
                return k == null ? "" : QualityWindow.kindName(k);
            }

            @Override
            public QualityRule.Kind fromString(String s) {
                return null;
            }
        });
        kind.setValue(rule == null ? QualityRule.Kind.NOT_NULL : rule.kind());
        TextField schema = field(rule == null ? "" : rule.schema(), "quality.rule.schema");
        TextField table = field(rule == null ? "" : rule.table(), "quality.rule.table");
        TextField column = field(rule == null ? "" : rule.column(), "quality.rule.column");
        TextField min = field(rule == null ? "" : rule.min(), "quality.rule.min");
        TextField max = field(rule == null ? "" : rule.max(), "quality.rule.max");
        TextField pattern = field(rule == null ? "" : rule.pattern(), "quality.rule.pattern");
        TextField refSchema = field(rule == null ? "" : rule.refSchema(), "quality.rule.refSchema");
        TextField refTable = field(rule == null ? "" : rule.refTable(), "quality.rule.refTable");
        TextField refColumn = field(rule == null ? "" : rule.refColumn(), "quality.rule.refColumn");
        Spinner<Integer> hours = A11y.name(new Spinner<>(1, QualityRule.MAX_AGE_LIMIT,
                rule == null || rule.maxAgeHours() < 1 ? 24 : rule.maxAgeHours()), I18n.t("quality.rule.hours"));
        hours.setEditable(true);
        TextArea sql = A11y.name(new TextArea(rule == null ? "" : rule.sql()), I18n.t("quality.rule.sql"));
        sql.setPrefRowCount(4);
        sql.getStyleClass().add("code-area");
        Label problem = new Label(I18n.t("quality.rule.hint"));
        problem.setWrapText(true);
        Runnable update = () -> {
            QualityRule.Kind k = kind.getValue();
            boolean custom = k == QualityRule.Kind.CUSTOM_SQL;
            for (Control c : List.of(schema, table, column)) {
                c.setDisable(custom);
            }
            min.setDisable(k != QualityRule.Kind.RANGE);
            max.setDisable(k != QualityRule.Kind.RANGE);
            pattern.setDisable(k != QualityRule.Kind.REGEX);
            for (Control c : List.of(refSchema, refTable, refColumn)) {
                c.setDisable(k != QualityRule.Kind.FOREIGN_KEY);
            }
            hours.setDisable(k != QualityRule.Kind.FRESHNESS);
            sql.setDisable(!custom);
        };
        kind.valueProperty().addListener((o, a, b) -> update.run());
        update.run();
        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(8);
        g.setPadding(new Insets(10));
        int r = 0;
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.kind"), kind), kind);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.name"), name), name);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.schema"), schema), schema);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.table"), table), table);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.column"), column), column);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.min"), min), min);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.max"), max), max);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.pattern"), pattern), pattern);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.refSchema"), refSchema), refSchema);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.refTable"), refTable), refTable);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.refColumn"), refColumn), refColumn);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.hours"), hours), hours);
        g.addRow(r++, AnalysisStyles.label(I18n.t("quality.rule.sql"), sql), sql);
        g.add(problem, 0, r, 2, 1);
        dialog.getDialogPane().setContent(g);
        dialog.getDialogPane().setPrefWidth(640);
        java.util.function.Supplier<QualityRule> build = () -> {
            QualityRule.Kind k = kind.getValue();
            boolean custom = k == QualityRule.Kind.CUSTOM_SQL;
            boolean fk = k == QualityRule.Kind.FOREIGN_KEY;
            boolean range = k == QualityRule.Kind.RANGE;
            return new QualityRule(rule == null ? newId : rule.id(), name.getText(), k,
                    custom ? "" : schema.getText(), custom ? "" : table.getText(), custom ? "" : column.getText(),
                    range ? min.getText() : "", range ? max.getText() : "",
                    k == QualityRule.Kind.REGEX ? pattern.getText() : "", fk ? refSchema.getText() : "",
                    fk ? refTable.getText() : "", fk ? refColumn.getText() : "",
                    k == QualityRule.Kind.FRESHNESS ? hours.getValue() : 0, custom ? sql.getText() : "",
                    rule != null && rule.disabled());
        };
        dialog.getDialogPane().lookupButton(ok).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            String why;
            try {
                // Anche la query rifiutata si dice qui: a modulo chiuso il testo scritto sarebbe perso.
                why = QualityStore.refusal(build.get()).map(AutomationTexts::ruleRefusal).orElse(null);
            } catch (IllegalArgumentException ex) {
                why = Fx.message(ex);
            }
            if (why != null) {
                problem.setText(why);
                if (!problem.getStyleClass().contains("tile-error")) {
                    problem.getStyleClass().add("tile-error");
                }
                e.consume();
            }
        });
        dialog.setResultConverter(b -> b == ok ? build.get() : null);
        return dialog.showAndWait();
    }

    private static TextField field(String value, String key) {
        return A11y.name(new TextField(value), I18n.t(key));
    }
}
