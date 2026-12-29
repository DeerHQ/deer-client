package deer.client.app.ai;

import deer.client.ai.AiConfig;
import deer.client.ai.AiEnvironment;
import deer.client.ai.ProviderPreset;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.Secret;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * La pagina «Assistente AI» delle preferenze: servizio (con i preset per
 * Anthropic, OpenAI, Ollama, LM Studio, OpenRouter, Azure OpenAI, Mistral,
 * Groq, Gemini e un servizio compatibile con OpenAI a scelta), modello con
 * l'elenco chiesto al servizio, indirizzo, versione dell'API per Azure,
 * chiave, funzioni del modello e scelte del pannello AI. La chiave si salva
 * o si cancella subito, nell'archivio del sistema; il resto con l'OK delle
 * preferenze.
 */
public final class AiPreferencesPage {
    private final AppContext app;
    private final ComboBox<Optional<ProviderPreset>> provider = new ComboBox<>();
    private final ComboBox<String> model = new ComboBox<>();
    private final Button listModels = new Button(I18n.t("ai.prefs.listModels"));
    private final TextField baseUrl = new TextField();
    private final TextField apiVersion = new TextField();
    private final Label apiVersionLabel = new Label(I18n.t("ai.prefs.apiVersion"));
    private final PasswordField key = new PasswordField();
    private final Label keyState = new Label();
    /** Quante volte si è chiesto dello stato della chiave: vale la risposta all'ultima. */
    private int keyAsked;
    private final CheckBox vision = new CheckBox(I18n.t("ai.prefs.vision"));
    private final CheckBox tools = new CheckBox(I18n.t("ai.prefs.tools"));
    private final CheckBox saveChats = new CheckBox(I18n.t("ai.prefs.saveChats"));
    private final CheckBox agentTools = new CheckBox(I18n.t("ai.prefs.agentTools"));
    private final Label env = new Label();
    private final Label modelsState = new Label();
    private final GridPane grid = new GridPane();
    private final LocalModelPane local;
    // Le righe di un servizio in rete: per il modello sul computer non servono.
    private final List<Node> remoteOnly = new ArrayList<>();
    private final ScrollPane root = new ScrollPane(grid);

    public AiPreferencesPage(AppContext app) {
        this.app = app;
        AiConfig config = AiSettings.saved(app);
        List<Optional<ProviderPreset>> items = new ArrayList<>();
        items.add(Optional.empty());
        Arrays.stream(ProviderPreset.values()).forEach(p -> items.add(Optional.of(p)));
        provider.setItems(FXCollections.observableArrayList(items));
        provider.setConverter(new StringConverter<>() {
            @Override
            public String toString(Optional<ProviderPreset> p) {
                return p == null || p.isEmpty() ? I18n.t("ai.prefs.none") : name(p.get());
            }

            @Override
            public Optional<ProviderPreset> fromString(String s) {
                return Optional.empty();
            }
        });
        provider.setValue(config.provider() == null ? Optional.empty() : Optional.of(config.presetOrDefault()));
        model.setEditable(true);
        model.setPrefWidth(300);
        model.setValue(config.model());
        listModels.setOnAction(e -> listModels());
        baseUrl.setText(config.baseUrl());
        apiVersion.setText(config.apiVersion());
        apiVersion.setPromptText(ProviderPreset.DEFAULT_AZURE_API_VERSION);
        key.setPromptText(I18n.t("ai.prefs.keyPrompt"));
        key.setPrefWidth(500);
        Button saveKey = new Button(I18n.t("ai.prefs.saveKey"));
        saveKey.setOnAction(e -> saveKey());
        Button clearKey = new Button(I18n.t("ai.prefs.clearKey"));
        clearKey.setOnAction(e -> clearKey());
        vision.setSelected(config.supportsVision());
        tools.setSelected(config.supportsTools());
        AiPrefs.Chat chat = AiPrefs.chat(app);
        saveChats.setSelected(chat.saveConversations());
        agentTools.setSelected(chat.agentTools());
        provider.valueProperty().addListener((o, a, b) -> providerChanged(a, b));

        grid.setHgap(10);
        grid.setVgap(8);
        grid.getStyleClass().addAll("form-grid", "prefs-page");
        ColumnConstraints labels = new ColumnConstraints();
        labels.setMinWidth(Region.USE_PREF_SIZE);
        grid.getColumnConstraints().add(labels);
        local = new LocalModelPane(app);
        Label modelLabel = new Label(I18n.t("ai.prefs.model"));
        HBox modelRow = new HBox(6, model, listModels);
        Label baseUrlLabel = new Label(I18n.t("ai.prefs.baseUrl"));
        Label keyLabel = new Label(I18n.t("ai.prefs.key"));
        // I pulsanti stanno sotto: accanto alla casella ne taglierebbero il suggerimento.
        VBox keyRow = new VBox(6, key, new HBox(6, saveKey, clearKey));
        HBox abilities = new HBox(12, vision, tools);
        remoteOnly.addAll(List.of(modelLabel, modelRow, modelsState, baseUrlLabel, baseUrl, keyLabel, keyRow, keyState,
                abilities, env));
        grid.addRow(0, new Label(I18n.t("ai.prefs.provider")), provider);
        grid.add(local.node(), 1, 1);
        grid.addRow(2, modelLabel, modelRow);
        grid.add(modelsState, 1, 3);
        grid.addRow(4, baseUrlLabel, baseUrl);
        grid.addRow(5, apiVersionLabel, apiVersion);
        grid.addRow(6, keyLabel, keyRow);
        grid.add(keyState, 1, 7);
        grid.add(abilities, 1, 8);
        env.setWrapText(true);
        env.setMaxWidth(460);
        env.getStyleClass().add("prefs-hint");
        grid.add(env, 1, 9);
        grid.add(saveChats, 1, 10);
        agentTools.setWrapText(true);
        agentTools.setMaxWidth(460);
        agentTools.setMinHeight(Region.USE_PREF_SIZE);
        grid.add(agentTools, 1, 11);
        Label hint = new Label(I18n.t("ai.prefs.hint"));
        hint.setWrapText(true);
        hint.setMaxWidth(460);
        hint.getStyleClass().add("prefs-hint");
        grid.add(hint, 1, 12);
        modelsState.getStyleClass().add("muted");
        root.setFitToWidth(true);
        providerChanged(null, provider.getValue());
    }

    /** Il nome di un preset da mostrare. */
    static String name(ProviderPreset p) {
        return p.displayName().isEmpty() ? I18n.t("ai.prefs.openaiCompatible") : p.displayName();
    }

    /** La pagina da mettere in una scheda. */
    public Node node() {
        return root;
    }

    /** Avvisa quando la scelta del provider ha aggiornato i campi della pagina. */
    public void onProviderChanged(Runnable action) {
        provider.valueProperty().addListener((o, a, b) -> action.run());
    }

    /**
     * Salva servizio, modello, indirizzo e scelte del pannello: valgono subito e
     * si scrivono in sottofondo. La chiave è già salvata.
     */
    public void save() {
        CompletableFuture<?> config = AiSettings.save(app, current());
        CompletableFuture<?> chat = AiPrefs.saveChat(app, new AiPrefs.Chat(saveChats.isSelected(),
                agentTools.isSelected()));
        CompletableFuture<Void> deleted = saveChats.isSelected() ? CompletableFuture.completedFuture(null)
                : AiConversations.of(app).deleteSaved();
        // Un errore solo, anche se non si scrive niente.
        Fx.on(CompletableFuture.allOf(config, chat, deleted), done -> { },
                e -> Fx.error(I18n.t("ai.prefs.title"), e));
    }

    private Optional<ProviderPreset> preset() {
        return provider.getValue() == null ? Optional.empty() : provider.getValue();
    }

    private AiConfig current() {
        Optional<ProviderPreset> p = preset();
        if (p.isEmpty()) {
            return AiConfig.none();
        }
        String m = model.getEditor() == null ? model.getValue() : model.getEditor().getText();
        ProviderPreset preset = p.get();
        Boolean v = vision.isSelected() == preset.vision() ? null : vision.isSelected();
        Boolean t = tools.isSelected() == preset.tools() ? null : tools.isSelected();
        return new AiConfig(preset.kind(), m == null ? "" : m.strip(), baseUrl.getText() == null ? ""
                : baseUrl.getText().strip(), preset.id(), apiVersion.getText() == null ? ""
                : apiVersion.getText().strip(), v, t).normalized();
    }

    private void providerChanged(Optional<ProviderPreset> before, Optional<ProviderPreset> now) {
        ProviderPreset p = now == null ? null : now.orElse(null);
        boolean changed = before != null && !before.equals(now);
        model.setItems(FXCollections.observableArrayList(p == ProviderPreset.ANTHROPIC ? AiConfig.ANTHROPIC_MODELS
                : List.of()));
        if (changed) {
            String m = p == null ? "" : p.defaultModel();
            model.setValue(m);
            model.getEditor().setText(m);
            baseUrl.setText(p == null ? "" : p.defaultBaseUrl());
            apiVersion.setText(p == ProviderPreset.AZURE_OPENAI ? ProviderPreset.DEFAULT_AZURE_API_VERSION : "");
            vision.setSelected(p != null && p.vision());
            tools.setSelected(p != null && p.tools());
        }
        model.setDisable(p == null);
        listModels.setDisable(p == null || !p.listsModels());
        baseUrl.setDisable(p == null);
        baseUrl.setPromptText(p == ProviderPreset.AZURE_OPENAI
                ? "https://<risorsa>.openai.azure.com/openai/deployments/<deployment>"
                : p == null ? "" : p.defaultBaseUrl());
        apiVersion.setVisible(p == ProviderPreset.AZURE_OPENAI);
        apiVersion.setManaged(apiVersion.isVisible());
        apiVersionLabel.setVisible(apiVersion.isVisible());
        apiVersionLabel.setManaged(apiVersion.isVisible());
        key.setDisable(p == null);
        vision.setDisable(p == null);
        tools.setDisable(p == null);
        modelsState.setText("");
        boolean onComputer = p == ProviderPreset.DEER_AI;
        for (Node n : remoteOnly) {
            n.setVisible(!onComputer);
            n.setManaged(!onComputer);
        }
        local.node().setVisible(onComputer);
        local.node().setManaged(onComputer);
        if (onComputer) {
            local.refresh();
        }
        refreshKeyState();
    }

    private void refreshKeyState() {
        ProviderPreset p = preset().orElse(null);
        AiEnvironment e = AiSettings.environment();
        StringBuilder envText = new StringBuilder();
        if (e.fromEnvironment(AiSettings.saved(app)) && p == null) {
            envText.append(I18n.t("ai.prefs.envProvider", AiSettings.describe(e.resolve(AiConfig.none()))));
        }
        int asked = ++keyAsked;
        keyState.setText("");
        if (p == null) {
            env.setText(envText.toString());
            return;
        }
        // L'archivio delle chiavi può essere un file, o un programma del sistema: si guarda in sottofondo.
        AppContext context = app;
        Fx.onWhileAlive(CompletableFuture.supplyAsync(() -> AiSettings.hasStoredKey(context, p), app.background()),
                this, (page, stored) -> {
                    if (page.keyAsked == asked) {
                        page.showKeyState(p, stored);
                    }
                }, (page, error) -> page.keyState.setText("✗ " + Fx.message(error)));
        envText.append(I18n.t("ai.prefs.envHint", p.keyVariable().isEmpty() ? AiEnvironment.API_KEY
                : p.keyVariable() + ", " + AiEnvironment.API_KEY));
        env.setText(envText.toString());
    }

    private void showKeyState(ProviderPreset p, boolean stored) {
        Optional<String> variable = AiSettings.environment().keyVariable(p);
        if (stored) {
            keyState.setText(I18n.t("ai.prefs.keyStored",
                    deer.client.app.CredentialStoreNames.of(app.credentials().store())));
        } else if (variable.isPresent()) {
            keyState.setText(I18n.t("ai.prefs.keyFromEnv", variable.get()));
        } else {
            keyState.setText(p.requiresKey() ? I18n.t("ai.prefs.keyMissing") : I18n.t("ai.prefs.keyNotNeeded"));
        }
    }

    private void listModels() {
        AiConfig cfg = current();
        modelsState.setText(I18n.t("ai.prefs.listingModels"));
        listModels.setDisable(true);
        Fx.on(AiCalls.models(app, cfg), list -> {
            listModels.setDisable(false);
            String typed = model.getEditor().getText();
            model.setItems(FXCollections.observableArrayList(list));
            model.getEditor().setText(typed);
            modelsState.setText(I18n.t("ai.prefs.modelsFound", list.size()));
        }, e -> {
            listModels.setDisable(false);
            modelsState.setText("✗ " + Fx.message(e));
        });
    }

    private void saveKey() {
        ProviderPreset p = preset().orElse(null);
        if (p == null || key.getText().isBlank()) {
            return;
        }
        char[] chars = key.getText().strip().toCharArray();
        key.clear();
        try (Secret secret = Secret.of(chars)) {
            keyChanged(AiSettings.setKey(app, p, secret));
        } finally {
            Arrays.fill(chars, '\0');
        }
    }

    /** Lo stato della chiave cambia subito; se poi l'archivio rifiuta la modifica torna quello vero. */
    private void keyChanged(CompletableFuture<?> written) {
        refreshKeyState();
        Fx.onWhileAlive(written, this, (page, done) -> { }, (page, error) -> page.refreshKeyState());
    }

    private void clearKey() {
        ProviderPreset p = preset().orElse(null);
        if (p == null) {
            return;
        }
        keyChanged(AiSettings.clearKey(app, p));
    }
}
