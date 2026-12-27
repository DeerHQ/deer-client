package deer.client.app.features;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * La gestione dei modelli SQL: l'elenco a sinistra, abbreviazione,
 * descrizione e testo del modello scelto a destra; aggiungi, elimina e
 * ripristina i predefiniti. «Salva» scrive il file; «Annulla» lascia i
 * modelli come erano.
 */
public final class SqlTemplatesDialog {
    private final SqlTemplates templates;
    private final Supplier<CompletableFuture<?>> write;
    private final Dialog<ButtonType> dialog = new Dialog<>();
    private final ObservableList<SqlTemplate> items = FXCollections.observableArrayList();
    private final ListView<SqlTemplate> list = A11y.name(new ListView<>(items), I18n.t("access.templatesList"));
    private final TextField name = new TextField();
    private final TextField description = new TextField();
    private final TextArea text = new TextArea();
    private final Label preview = new Label();
    private final Label problems = new Label();
    private final ButtonType save = new ButtonType(I18n.t("features.templates.save"), ButtonBar.ButtonData.OK_DONE);
    private boolean updating;

    /**
     * La gestione dei modelli dati.
     *
     * @param write scrive il file fuori dal thread JavaFX
     */
    public SqlTemplatesDialog(SqlTemplates templates, Supplier<CompletableFuture<?>> write) {
        this.templates = templates;
        this.write = write;
        build();
    }

    /** Mostra la finestra e aspetta; vero se l'utente ha salvato. */
    public boolean showAndWait() {
        while (true) {
            ButtonType answer = dialog.showAndWait().orElse(ButtonType.CANCEL);
            if (answer != save) {
                return false;
            }
            commitEditor();
            List<String> found = SqlTemplates.problems(items);
            if (!found.isEmpty()) {
                Fx.error(I18n.t("features.templates.title"), String.join("\n", found));
                continue;
            }
            templates.setAll(items);
            Fx.on(write.get(), x -> { }, e -> Fx.error(I18n.t("features.templates.title"), e));
            return true;
        }
    }


    private void build() {
        dialog.setTitle(I18n.t("features.templates.title"));
        dialog.setHeaderText(I18n.t("features.templates.header"));
        dialog.setResizable(true);
        FeatureSupport.style(dialog);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        dialog.getDialogPane().getStyleClass().add("sql-templates");

        items.setAll(templates.all());
        list.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(SqlTemplate t, boolean empty) {
                super.updateItem(t, empty);
                setText(empty || t == null ? null : t.name() + (t.description().isEmpty() ? ""
                        : "  — " + t.description()));
            }
        });
        list.setPrefWidth(260);
        // Il modello scelto si aggiorna a ogni modifica (edited), quindi cambiare scelta non perde nulla.
        list.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> showEditor());

        Button add = FeatureSupport.button(I18n.t("features.templates.add"), null, () -> {
            commitEditor();
            SqlTemplate t = new SqlTemplate(uniqueName("tpl"), "", "SELECT ${cursor}");
            items.add(t);
            list.getSelectionModel().select(t);
            name.requestFocus();
        });
        deer.client.app.ui.Icons.with(add, deer.client.app.ui.Icon.ADD);
        Button remove = FeatureSupport.button(I18n.t("features.templates.remove"), null, () -> {
            int i = list.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                updating = true;
                items.remove(i);
                updating = false;
                list.getSelectionModel().clearAndSelect(Math.min(i, items.size() - 1));
                showEditor();
            }
        });
        deer.client.app.ui.Icons.with(remove, deer.client.app.ui.Icon.TRASH);
        remove.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        Button reset = FeatureSupport.button(I18n.t("features.templates.reset"), null, () -> {
            if (Fx.confirm(I18n.t("features.templates.reset"), I18n.t("features.templates.resetConfirm"))) {
                items.setAll(SqlTemplates.defaults());
                list.getSelectionModel().clearAndSelect(0);
            }
        });
        deer.client.app.ui.Icons.with(reset, deer.client.app.ui.Icon.UNDO);
        HBox listBar = new HBox(6, add, remove, reset);
        listBar.setAlignment(Pos.CENTER_LEFT);
        VBox left = new VBox(6, list, listBar);
        VBox.setVgrow(list, Priority.ALWAYS);

        text.getStyleClass().add("feature-code");
        text.setPrefRowCount(10);
        preview.getStyleClass().addAll("muted", "feature-code-label");
        preview.setWrapText(true);
        problems.getStyleClass().add("feature-problems");
        Label hint = new Label(I18n.t("features.templates.hint"));
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        ColumnConstraints labels = new ColumnConstraints();
        labels.setMinWidth(Region.USE_PREF_SIZE);
        form.getColumnConstraints().add(labels);
        form.addRow(0, new Label(I18n.t("features.templates.name")), name);
        form.addRow(1, new Label(I18n.t("features.templates.description")), description);
        GridPane.setHgrow(name, Priority.ALWAYS);
        GridPane.setHgrow(description, Priority.ALWAYS);
        VBox right = new VBox(6, form, new Label(I18n.t("features.templates.text")), text, hint, preview, problems);
        VBox.setVgrow(text, Priority.ALWAYS);
        name.textProperty().addListener((o, a, b) -> edited());
        description.textProperty().addListener((o, a, b) -> edited());
        text.textProperty().addListener((o, a, b) -> edited());

        BorderPane content = new BorderPane();
        content.setLeft(left);
        content.setCenter(right);
        BorderPane.setMargin(right, new Insets(0, 0, 0, 10));
        content.setPrefSize(780, 440);
        dialog.getDialogPane().setContent(content);
        if (!items.isEmpty()) {
            list.getSelectionModel().select(0);
        }
        showEditor();
    }

    private void showEditor() {
        if (updating) {
            return;
        }
        updating = true;
        SqlTemplate t = list.getSelectionModel().getSelectedItem();
        boolean none = t == null;
        name.setDisable(none);
        description.setDisable(none);
        text.setDisable(none);
        name.setText(none ? "" : t.name());
        description.setText(none ? "" : t.description());
        text.setText(none ? "" : t.text());
        updating = false;
        edited();
    }

    private void edited() {
        if (updating) {
            return;
        }
        SqlTemplates.Expansion e = SqlTemplates.expandText(text.getText(), java.util.Map.of());
        String shown = e.text().substring(0, e.cursor()) + "│" + e.text().substring(e.cursor());
        preview.setText(I18n.t("features.templates.preview") + "\n" + shown);
        commitEditor();
        problems.setText(String.join(" · ", SqlTemplates.problems(items)));
    }

    private void commitEditor() {
        commitEditor(list.getSelectionModel().getSelectedIndex());
    }

    private void commitEditor(int index) {
        if (updating || index < 0 || index >= items.size()) {
            return;
        }
        SqlTemplate next = new SqlTemplate(name.getText(), description.getText(), text.getText());
        if (!next.equals(items.get(index))) {
            updating = true;
            items.set(index, next);
            list.getSelectionModel().select(index);
            updating = false;
        }
    }

    private String uniqueName(String base) {
        String n = base;
        int i = 2;
        while (true) {
            String candidate = n;
            if (items.stream().noneMatch(t -> t.name().equalsIgnoreCase(candidate))) {
                return candidate;
            }
            n = base + i++;
        }
    }
}
