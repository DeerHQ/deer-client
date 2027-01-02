package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.features.SqlTemplate;
import deer.client.app.features.SqlTemplates;
import deer.client.app.shell.FileDialogs;
import deer.client.app.sqleditor.SnippetFiles;
import deer.client.app.ui.A11y;
import java.io.File;
import java.util.List;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/**
 * La pagina «Snippet» delle preferenze: i modelli SQL che Tab espande dopo
 * l'abbreviazione, con i punti di sosta ({@code ${1:nome}}, lo stesso numero
 * si rispecchia, {@code ${0}} è l'uscita) e i segnaposto di prima
 * ({@code ${table}}, {@code ${cursor}}). Aggiungere, togliere, modificare,
 * tornare ai predefiniti, importare ed esportare in JSON.
 */
public final class SnippetsPreferencesPage {
    private final AppContext app;
    /** {@code null} finché i modelli non sono letti: non si salva un elenco che non si è visto. */
    private SqlTemplates templates;
    /** Gli snippet com'erano all'apertura. */
    private List<SqlTemplate> shown = List.of();
    private final ListView<SqlTemplate> list = A11y.name(new ListView<>(), I18n.t("snippets.list"));
    private final TextField name = new TextField();
    private final TextField description = new TextField();
    private final TextArea text = new TextArea();
    private final Label problems = new Label();
    private final BorderPane root = new BorderPane();
    private boolean loading;

    public SnippetsPreferencesPage(AppContext app) {
        this.app = app;
        list.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(SqlTemplate t, boolean empty) {
                super.updateItem(t, empty);
                setText(empty || t == null ? null : t.name() + (t.description().isEmpty() ? "" : "  ·  "
                        + t.description()));
            }
        });
        A11y.name(name, I18n.t("snippets.name"));
        A11y.name(description, I18n.t("snippets.description"));
        A11y.name(text, I18n.t("snippets.text"));
        text.getStyleClass().add("output");
        text.setPrefRowCount(10);
        list.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            loading = true;
            name.setText(b == null ? "" : b.name());
            description.setText(b == null ? "" : b.description());
            text.setText(b == null ? "" : b.text());
            loading = false;
        });
        name.textProperty().addListener((o, a, b) -> edited());
        description.textProperty().addListener((o, a, b) -> edited());
        text.textProperty().addListener((o, a, b) -> edited());
        Button add = new Button(I18n.t("snippets.add"));
        add.setOnAction(e -> {
            list.getItems().add(new SqlTemplate("nuovo", "", "SELECT ${1:colonne} FROM ${2:tabella} WHERE ${0}"));
            list.getSelectionModel().selectLast();
            name.requestFocus();
        });
        Button remove = new Button(I18n.t("snippets.remove"));
        remove.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        remove.setOnAction(e -> list.getItems().remove(list.getSelectionModel().getSelectedIndex()));
        Button defaults = new Button(I18n.t("snippets.defaults"));
        defaults.setOnAction(e -> {
            if (Fx.confirm(I18n.t("snippets.defaults"), I18n.t("snippets.defaultsConfirm"))) {
                list.getItems().setAll(SqlTemplates.defaults());
            }
        });
        Button importButton = new Button(I18n.t("snippets.import"));
        importButton.setOnAction(e -> importFile());
        Button exportButton = new Button(I18n.t("snippets.export"));
        exportButton.setOnAction(e -> exportFile());
        HBox buttons = new HBox(6, add, remove, defaults, importButton, exportButton);
        GridPane form = new GridPane(8, 8);
        ColumnConstraints labels = new ColumnConstraints();
        labels.setMinWidth(Region.USE_PREF_SIZE);
        ColumnConstraints fields = new ColumnConstraints();
        fields.setHgrow(Priority.ALWAYS);
        form.getColumnConstraints().addAll(labels, fields);
        form.addRow(0, new Label(I18n.t("snippets.name")), name);
        form.addRow(1, new Label(I18n.t("snippets.description")), description);
        form.addRow(2, new Label(I18n.t("snippets.text")), text);
        GridPane.setVgrow(text, Priority.ALWAYS);
        Label hint = new Label(I18n.t("snippets.hint"));
        hint.setWrapText(true);
        hint.getStyleClass().add("prefs-hint");
        problems.getStyleClass().add("prefs-hint");
        problems.setWrapText(true);
        VBox right = new VBox(8, form, hint, problems);
        right.setPadding(new Insets(0, 0, 0, 8));
        SplitPane split = new SplitPane(list, right);
        split.setDividerPositions(0.34);
        root.setCenter(split);
        root.setBottom(buttons);
        BorderPane.setMargin(buttons, new Insets(8, 0, 0, 0));
        root.getStyleClass().add("prefs-page");
        root.setDisable(true);
        Fx.onWhileAlive(app.templatesLoading(), this, SnippetsPreferencesPage::show,
                (page, e) -> Fx.error(I18n.t("snippets.title"), e));
    }

    private void show(SqlTemplates read) {
        templates = read;
        shown = read.all();
        list.getItems().setAll(shown);
        if (!list.getItems().isEmpty()) {
            list.getSelectionModel().selectFirst();
        }
        root.setDisable(false);
    }

    private void edited() {
        int i = list.getSelectionModel().getSelectedIndex();
        if (loading || i < 0) {
            return;
        }
        list.getItems().set(i, new SqlTemplate(name.getText(), description.getText(), text.getText()));
        list.getSelectionModel().select(i);
        List<String> p = SqlTemplates.problems(list.getItems());
        problems.setText(String.join("\n", p));
    }

    private void importFile() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON, .snippet", "*.json", "*.snippet"));
        File f = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, root.getScene() == null ? null : root.getScene().getWindow());
        if (f == null) {
            return;
        }
        app.fileWork().show(I18n.t("snippets.import"), f.toPath(), () -> SnippetFiles.read(f.toPath()), read -> {
            long existing = read.stream().filter(t -> list.getItems().stream()
                    .anyMatch(o -> o.name().equalsIgnoreCase(t.name()))).count();
            if (existing > 0 && !deer.client.app.Fx.confirm(I18n.t("snippets.import"),
                    I18n.t("snippets.overwrite", existing))) {
                return;
            }
            list.getItems().setAll(SnippetFiles.merge(list.getItems(), read));
            problems.setText(I18n.t("snippets.imported", read.size()));
        });
    }

    private void exportFile() {
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("snippet.json");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, root.getScene() == null ? null : root.getScene().getWindow());
        if (f == null) {
            return;
        }
        List<SqlTemplate> shown = List.copyOf(list.getItems());
        app.fileWork().show(I18n.t("snippets.export"), f.toPath(), () -> {
            SnippetFiles.write(f.toPath(), shown);
            return null;
        }, done -> { });
    }

    /** @return il contenuto della pagina */
    public Node node() {
        return root;
    }

    /** Salva gli snippet, se non hanno problemi (nomi vuoti o ripetuti). */
    public void save() {
        if (templates == null) {
            return;
        }
        List<SqlTemplate> next = List.copyOf(list.getItems());
        if (!SqlTemplates.problems(next).isEmpty()) {
            Fx.error(I18n.t("snippets.title"), String.join("\n", SqlTemplates.problems(next)));
            return;
        }
        if (next.equals(shown)) {
            // Niente da scrivere: il file può essere cambiato da fuori.
            return;
        }
        templates.setAll(next);
        Fx.on(app.saveTemplates(), x -> { }, e -> Fx.error(I18n.t("snippets.title"), e));
    }
}
