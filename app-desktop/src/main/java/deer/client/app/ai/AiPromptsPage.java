package deer.client.app.ai;

import deer.client.ai.PromptTemplate;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.ArrayList;
import java.util.List;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * La pagina «Prompt salvati» delle preferenze: modelli con un nome e le
 * variabili {@code {selection}}, {@code {table}} e {@code {dialect}}, che il
 * pannello AI riempie prima di mettere il testo nel campo. Si salvano con
 * l'OK delle preferenze.
 */
public final class AiPromptsPage {
    private final AppContext app;
    private final ObservableList<PromptTemplate> items;
    private final ListView<PromptTemplate> list;
    private final TextField name = A11y.name(new TextField(), I18n.t("ai.prompts.name"));
    private final TextArea text = A11y.name(new TextArea(), I18n.t("ai.prompts.text"));
    private final Label variables = new Label();
    private final BorderPane root = new BorderPane();
    private boolean updating;

    public AiPromptsPage(AppContext app) {
        this.app = app;
        items = FXCollections.observableArrayList(AiPrefs.prompts(app));
        list = A11y.name(new ListView<>(items), I18n.t("ai.prompts.title"));
        list.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(PromptTemplate t, boolean empty) {
                super.updateItem(t, empty);
                setText(empty || t == null ? null : t.name().isEmpty() ? "…" : t.name());
            }
        });
        list.setPrefWidth(220);
        list.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> selected(b));
        Button add = new Button(I18n.t("ai.prompts.add"));
        add.setOnAction(e -> {
            items.add(new PromptTemplate(I18n.t("ai.prompts.newName"), "{selection}"));
            list.getSelectionModel().selectLast();
            name.requestFocus();
        });
        Button remove = new Button(I18n.t("ai.prompts.remove"));
        remove.setOnAction(e -> {
            int i = list.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                items.remove(i);
            }
        });
        Button reset = new Button(I18n.t("ai.prompts.reset"));
        reset.setOnAction(e -> items.setAll(AiPrefs.defaultPrompts()));
        text.setWrapText(true);
        text.setPrefRowCount(10);
        name.textProperty().addListener((o, a, b) -> edited());
        text.textProperty().addListener((o, a, b) -> edited());
        variables.setWrapText(true);
        variables.getStyleClass().add("prefs-hint");
        Label hint = new Label(I18n.t("ai.prompts.hint"));
        hint.setWrapText(true);
        hint.getStyleClass().add("prefs-hint");
        VBox editor = new VBox(6, new Label(I18n.t("ai.prompts.name")), name, new Label(I18n.t("ai.prompts.text")),
                text, variables, hint);
        VBox.setVgrow(text, Priority.ALWAYS);
        editor.setPadding(new Insets(0, 0, 0, 10));
        root.setLeft(new VBox(6, list, new HBox(6, add, remove), reset));
        VBox.setVgrow(list, Priority.ALWAYS);
        root.setCenter(editor);
        root.getStyleClass().add("prefs-page");
        if (!items.isEmpty()) {
            list.getSelectionModel().selectFirst();
        } else {
            selected(null);
        }
    }

    private void selected(PromptTemplate t) {
        updating = true;
        name.setText(t == null ? "" : t.name());
        text.setText(t == null ? "" : t.text());
        name.setDisable(t == null);
        text.setDisable(t == null);
        updating = false;
        refreshVariables(t);
    }

    private void edited() {
        int i = list.getSelectionModel().getSelectedIndex();
        if (updating || i < 0) {
            return;
        }
        PromptTemplate t = new PromptTemplate(name.getText(), text.getText());
        updating = true;
        items.set(i, t);
        list.getSelectionModel().select(i);
        updating = false;
        refreshVariables(t);
    }

    private void refreshVariables(PromptTemplate t) {
        variables.setText(t == null ? "" : I18n.t("ai.prompts.variables", String.join(", ",
                t.variables().stream().map(v -> "{" + v + "}").toList())));
    }

    /** La pagina da mettere in una scheda. */
    public Node node() {
        return root;
    }

    /** I modelli come sono adesso nella pagina, senza quelli senza nome o testo. */
    public List<PromptTemplate> prompts() {
        List<PromptTemplate> out = new ArrayList<>();
        for (PromptTemplate t : items) {
            if (!t.name().isBlank() && !t.text().isBlank()) {
                out.add(t);
            }
        }
        return out;
    }

    /** Salva i modelli: valgono subito e si scrivono in sottofondo. */
    public void save() {
        Fx.on(AiPrefs.savePrompts(app, prompts()), done -> { }, e -> Fx.error(I18n.t("ai.prompts.title"), e));
    }
}
