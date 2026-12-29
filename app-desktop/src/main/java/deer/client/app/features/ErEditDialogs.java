package deer.client.app.features;

import deer.client.app.Fx;
import deer.client.app.I18n;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Le finestre della modalità di modifica del diagramma ER: la tabella (nome
 * e colonne) e la relazione tra due tabelle. Non toccano il database:
 * restituiscono ciò che l'utente ha scelto, che {@link ErChangeSet} accumula.
 */
public final class ErEditDialogs {
    private ErEditDialogs() {}

    /**
     * Nome e colonne di una tabella.
     *
     * @param name il nome
     * @param columns le colonne
     * @param retainedNames il nome prima e dopo la modifica per le righe conservate
     */
    public record TableEdit(String name, List<ColumnSpec> columns, Map<String, String> retainedNames) {}

    /**
     * Una relazione.
     *
     * @param childColumns le colonne della tabella figlia, nuove o esistenti
     * @param parentColumns le colonne puntate, nello stesso ordine
     * @param name il nome del vincolo
     * @param onDelete la regola in cancellazione
     */
    public record Relation(List<String> childColumns, List<String> parentColumns, String name, String onDelete) {}

    /**
     * La finestra di una tabella: il nome (solo per una tabella nuova) e le
     * colonne, con nome, tipo, lunghezza, {@code NOT NULL} e chiave primaria.
     *
     * @param spec la tabella com'è adesso
     * @param isNew vero per una tabella nuova: il nome si può scrivere
     */
    public static Optional<TableEdit> table(TableSpec spec, boolean isNew, List<String> types) {
        Dialog<ButtonType> dialog = new Dialog<>();
        FeatureSupport.style(dialog);
        dialog.setTitle(isNew ? I18n.t("er.edit.newTable") : I18n.t("er.edit.columnsOf", spec.table().name()));
        dialog.setResizable(true);
        TextField name = new TextField(spec.table().name());
        name.setDisable(!isNew);
        name.setPromptText(I18n.t("er.edit.tableName"));
        GridPane grid = new GridPane();
        grid.setHgap(6);
        grid.setVgap(4);
        List<ColumnRow> rows = new ArrayList<>();
        Runnable[] relayout = new Runnable[1];
        relayout[0] = () -> {
            grid.getChildren().clear();
            grid.addRow(0, header("er.edit.colName"), header("er.edit.colType"), header("er.edit.colLength"),
                    header("er.edit.colNotNull"), header("er.edit.colPk"), new Label());
            for (int i = 0; i < rows.size(); i++) {
                ColumnRow r = rows.get(i);
                Button remove = new Button("−");
                remove.setTooltip(new javafx.scene.control.Tooltip(I18n.t("er.edit.removeColumn")));
                remove.setOnAction(e -> {
                    rows.remove(r);
                    relayout[0].run();
                });
                grid.addRow(i + 1, r.name, r.type, r.length, r.notNull, r.pk, remove);
            }
        };
        for (ColumnSpec c : spec.columns()) {
            rows.add(new ColumnRow(c, types));
        }
        if (rows.isEmpty()) {
            ColumnRow id = new ColumnRow(new ColumnSpec(null, "id", "INTEGER", 0, 0, true, "", true, false, ""),
                    types);
            rows.add(id);
        }
        relayout[0].run();
        Button add = new Button(I18n.t("er.edit.addColumn"));
        add.setOnAction(e -> {
            rows.add(new ColumnRow(ColumnSpec.of("", "VARCHAR").withOriginalName(null), types));
            relayout[0].run();
        });
        ScrollPane scroll = new ScrollPane(grid);
        scroll.setFitToWidth(true);
        scroll.setPrefSize(620, 300);
        HBox top = new HBox(8, new Label(I18n.t("er.edit.tableName")), name);
        top.setAlignment(Pos.CENTER_LEFT);
        VBox box = new VBox(8, top, scroll, add);
        box.setPadding(new Insets(8));
        dialog.getDialogPane().setContent(box);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        while (true) {
            Optional<ButtonType> b = dialog.showAndWait();
            if (b.isEmpty() || b.get() != ButtonType.OK) {
                return Optional.empty();
            }
            try {
                List<ColumnSpec> columns = new ArrayList<>();
                Map<String, String> retainedNames = new HashMap<>();
                for (ColumnRow r : rows) {
                    ColumnSpec column = r.toSpec();
                    columns.add(column);
                    if (!isNew && !r.base.name().isEmpty()) {
                        retainedNames.put(r.base.name(), column.name());
                    }
                }
                if (name.getText().isBlank()) {
                    throw new IllegalArgumentException(I18n.t("er.edit.nameRequired"));
                }
                return Optional.of(new TableEdit(name.getText().strip(), columns, retainedNames));
            } catch (IllegalArgumentException e) {
                Fx.error(dialog.getTitle(), e);
            }
        }
    }

    private static Label header(String key) {
        Label l = new Label(I18n.t(key));
        l.getStyleClass().add("feature-subtitle");
        return l;
    }

    /** Una riga della finestra della tabella. */
    private static final class ColumnRow {
        final String original;
        final TextField name = new TextField();
        final ComboBox<String> type = new ComboBox<>();
        final TextField length = new TextField();
        final CheckBox notNull = new CheckBox();
        final CheckBox pk = new CheckBox();
        final ColumnSpec base;

        ColumnRow(ColumnSpec c, List<String> types) {
            base = c;
            original = c.originalName();
            name.setText(c.name());
            name.setPrefColumnCount(14);
            type.getItems().setAll(types);
            type.setEditable(true);
            type.setValue(c.type());
            type.setPrefWidth(170);
            length.setText(c.length() > 0 ? c.length() + (c.scale() > 0 ? "," + c.scale() : "") : "");
            length.setPrefColumnCount(5);
            // Il testo dell'editor arriva solo quando la finestra si mostra: la lunghezza di adesso è di questo tipo.
            type.getEditor().setText(c.type());
            TypeSize.follow(type.getEditor().textProperty(), TypeSize::of, length.textProperty(), null);
            notNull.setSelected(c.notNull());
            pk.setSelected(c.primaryKey());
            pk.selectedProperty().addListener((o, a, b) -> {
                if (b) {
                    notNull.setSelected(true);
                }
            });
        }

        ColumnSpec toSpec() {
            String t = type.getEditor().getText() == null || type.getEditor().getText().isBlank()
                    ? type.getValue() : type.getEditor().getText();
            int len = 0;
            int scale = 0;
            String l = length.getText().strip();
            if (!l.isEmpty()) {
                try {
                    String[] parts = l.split(",");
                    len = Integer.parseInt(parts[0].strip());
                    scale = parts.length > 1 ? Integer.parseInt(parts[1].strip()) : 0;
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException(I18n.t("er.edit.badLength", l), e);
                }
            }
            return new ColumnSpec(original, name.getText(), t, len, scale, notNull.isSelected() || pk.isSelected(),
                    base.defaultValue(), pk.isSelected(), base.autoIncrement(), base.comment(), base.generation(),
                    base.generated(), base.keyPosition());
        }
    }

    /**
     * La finestra di una relazione dalla tabella figlia alla padre: per ogni
     * colonna della chiave primaria del padre (o, senza chiave primaria, per
     * la colonna scelta) si sceglie una colonna del figlio, oppure se ne crea
     * una nuova con il nome proposto.
     */
    public static Optional<Relation> relation(TableSpec child, TableSpec parent) {
        List<String> parentKey = parent.primaryKey().isEmpty() ? List.of(parent.columns().getFirst().name())
                : parent.primaryKey();
        Dialog<ButtonType> dialog = new Dialog<>();
        FeatureSupport.style(dialog);
        dialog.setTitle(I18n.t("er.edit.relationTitle"));
        dialog.setHeaderText(I18n.t("er.edit.relationHeader", child.table().name(), parent.table().name()));
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        grid.addRow(0, header("er.edit.parentColumn"), header("er.edit.childColumn"));
        List<ComboBox<String>> choices = new ArrayList<>();
        for (int i = 0; i < parentKey.size(); i++) {
            ComboBox<String> c = new ComboBox<>();
            c.setEditable(true);
            child.columns().forEach(col -> c.getItems().add(col.name()));
            String proposed = parent.table().name().toLowerCase(java.util.Locale.ROOT) + "_" + parentKey.get(i);
            String existing = child.columns().stream().map(ColumnSpec::name)
                    .filter(n -> n.equalsIgnoreCase(proposed)).findFirst().orElse(null);
            c.setValue(existing != null ? existing : proposed);
            c.setPrefWidth(220);
            choices.add(c);
            grid.addRow(i + 1, new Label(parent.table().name() + "." + parentKey.get(i)), c);
        }
        TextField name = new TextField("fk_" + child.table().name() + "_" + parent.table().name());
        ComboBox<String> onDelete = new ComboBox<>();
        onDelete.getItems().setAll("NO ACTION", "RESTRICT", "CASCADE", "SET NULL");
        onDelete.setValue("NO ACTION");
        int row = parentKey.size() + 1;
        grid.addRow(row, new Label(I18n.t("er.edit.constraintName")), name);
        grid.addRow(row + 1, new Label(I18n.t("er.edit.onDelete")), onDelete);
        Label hint = new Label(I18n.t("er.edit.newColumnHint"));
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        VBox box = new VBox(8, grid, hint);
        box.setPadding(new Insets(8));
        dialog.getDialogPane().setContent(box);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Optional<ButtonType> b = dialog.showAndWait();
        if (b.isEmpty() || b.get() != ButtonType.OK) {
            return Optional.empty();
        }
        List<String> childCols = new ArrayList<>();
        for (ComboBox<String> c : choices) {
            String v = c.getEditor().getText() == null || c.getEditor().getText().isBlank() ? c.getValue()
                    : c.getEditor().getText();
            childCols.add(v == null ? "" : v.strip());
        }
        return Optional.of(new Relation(childCols, parentKey, name.getText().strip(), onDelete.getValue()));
    }
}
