package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;

import deer.client.ai.AiConfig;
import deer.client.ai.AiProviderKind;
import deer.client.ai.ChatConversation;
import deer.client.ai.ChatMessage;
import deer.client.ai.ContextItem;
import deer.client.ai.ProviderPreset;
import deer.client.app.ai.AiAssistantDialog;
import deer.client.app.ai.AiChatPanel;
import deer.client.app.ai.AiPreferencesPage;
import deer.client.app.ai.AiPrefs;
import deer.client.app.ai.AiPromptsPage;
import deer.client.app.ai.mcp.McpPreferencesPage;
import deer.client.app.ai.mcp.McpSettings;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import deer.client.platform.common.DirectoryResolver;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.CheckBox;
import javafx.scene.control.CheckBoxTreeItem;
import javafx.scene.control.TextArea;
import javafx.scene.control.TitledPane;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.stage.Stage;

/**
 * Il modo «assistente-lento»: quanto si ferma il thread JavaFX quando
 * sono lenti i file dell'assistente AI, della chat, delle note e del server
 * MCP. La lentezza la mette {@code scripts/slow-open.c} in {@code LD_PRELOAD};
 * senza, il modo dà i tempi di confronto. Passa da pannelli, finestre e pagine
 * come fa l'utente, così misura allo stesso modo il codice di prima.
 */
final class AssistenteLentoSmoke {
    static final String TABLE_NOTE = "Anagrafica dei clienti, senza i dismessi.";

    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final FakeAiProvider fake;
    private final Path config;
    private final ProvaFile prova = new ProvaFile("assistente-lento");

    AssistenteLentoSmoke(AppContext app, MainWindow window, ConnectionProfile profile, FakeAiProvider fake) {
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.fake = fake;
        this.config = app.platform().directories().config();
    }

    /** I file, prima che l'applicazione parta: l'avvio ne legge alcuni. Restituisce il servizio che risponde. */
    static FakeAiProvider prepare(String profileId) throws IOException {
        Path config = Files.createDirectories(DirectoryResolver.resolve().config());
        Path chats = Files.createDirectories(DirectoryResolver.resolve().data().resolve("ai-chats"));
        FakeAiProvider fake = new FakeAiProvider();
        new JsonFileStore<>(config.resolve("ai-assistant.json"), AiConfig.class).write(new AiConfig(
                AiProviderKind.OPENAI_COMPATIBLE, "fake-model", fake.baseUrl(), ProviderPreset.OLLAMA.id(), "", true,
                false));
        new JsonFileStore<>(config.resolve("ai-chat.json"), AiPrefs.Chat.class).write(new AiPrefs.Chat(true, false));
        new JsonFileStore<>(config.resolve("ai-prompts.json"), AiPrefs.Prompts.class).write(new AiPrefs.Prompts(
                AiPrefs.defaultPrompts()));
        new JsonFileStore<>(config.resolve("ai-mcp.json"), McpSettings.class).write(new McpSettings(false, 0,
                List.of()));
        Files.writeString(config.resolve("notes.json"), "{\"format\":1,\"connections\":{\"" + profileId
                + "\":[{\"schema\":\"\",\"table\":\"clienti\",\"column\":\"\",\"note\":\"" + TABLE_NOTE + "\"}]}}");
        Files.writeString(chats.resolve(profileId + ".json"), conversation().toJson());
        return fake;
    }

    static ChatConversation conversation() {
        ChatConversation c = new ChatConversation();
        c.addContext(new ContextItem(ContextItem.Kind.FILE, "regole.txt", "I clienti dismessi non si contano."));
        c.add(ChatMessage.user("Che tabelle ci sono?"));
        c.add(ChatMessage.assistant("Clienti e ordini."));
        return c;
    }

    void run(Consumer<Boolean> done) {
        prova.run(this::steps, ok -> {
            fake.close();
            done.accept(ok);
        });
    }

    private void steps() throws Exception {
        prova.slowdown(config.resolve("prova-ai-chat.json"));
        chat();
        assistant();
        preferences();
    }

    private void chat() throws Exception {
        prova.measure("pannello: apertura con una conversazione salvata", () -> {
            window.aiDock().show();
            window.aiDock().panel().selectConnection(profile);
        });
        AiChatPanel panel = fx(() -> window.aiDock().panel());
        prova.measure("pannello: anteprima aperta", () -> nodes(panel, TitledPane.class).getFirst().setExpanded(true));
        prova.measure("pannello: un carattere con l'anteprima aperta", () -> panel.input().setText("Q"));
        Path file = Files.writeString(config.resolveSibling("appunti.txt"), "Solo il 2026.");
        prova.measure("pannello: file di testo allegato", () -> panel.addFile(file));
        int before = fake.requests().size();
        prova.measure("pannello: messaggio e risposta", () -> {
            panel.input().setText("Quanti clienti ci sono?");
            panel.send();
        });
        prova.check(await(() -> fx(() -> !panel.busy()) && fake.requests().size() > before), "la risposta non arriva");
        prova.check(fake.last().contains("Solo il 2026.") && fake.last().contains("Clienti e ordini."),
                "la richiesta non ha il file o la conversazione salvata: " + fake.last());
        fx(() -> {
            window.aiDock().hidePanel();
            return null;
        });
    }

    private void assistant() throws Exception {
        prova.measure("assistente: apertura della finestra", () -> AiAssistantDialog.show(app, profile, target(),
                false));
        Stage dialog = awaitWindow(I18n.t("ai.title") + " · " + profile.name());
        TreeItem<?> table = table(dialog);
        prova.measure("assistente: tabella scelta", () -> ((CheckBoxTreeItem<?>) table).setSelected(true));
        prova.measure("assistente: un carattere con una tabella scelta",
                () -> input(dialog).setText("Quanti clienti ci sono?"));
        prova.check(await(() -> fx(() -> previewed(dialog).contains(TABLE_NOTE))), "l'anteprima non ha la nota: "
                + fx(() -> previewed(dialog)));
        fx(() -> {
            dialog.close();
            return null;
        });
    }

    private void preferences() throws Exception {
        CompletableFuture<AiPreferencesPage> opened = new CompletableFuture<>();
        prova.measure("preferenze AI: apertura", () -> {
            AiPreferencesPage page = new AiPreferencesPage(app);
            shown(page.node());
            opened.complete(page);
        });
        AiPreferencesPage page = opened.join();
        prova.measure("preferenze AI: OK", page::save);
        prova.measure("prompt salvati: apertura e OK", () -> new AiPromptsPage(app).save());
        prova.measure("server MCP: acceso", () -> mcp(true));
        Path endpoint = config.resolve("mcp-endpoint.json");
        prova.check(await(() -> Files.isRegularFile(endpoint) && Files.size(endpoint) > 0), "il server non si accende");
        prova.measure("server MCP: spento", () -> mcp(false));
        prova.check(await(() -> !Files.exists(endpoint)), "il file dell'endpoint resta");
        Path chats = app.platform().directories().data().resolve("ai-chats");
        prova.check(!empty(chats), "nessuna conversazione da cancellare");
        prova.measure("conversazioni: non più salvate", () -> {
            box(page.node(), "ai.prefs.saveChats").setSelected(false);
            page.save();
        });
        prova.check(await(() -> empty(chats)), "le conversazioni salvate restano");
    }

    private void mcp(boolean on) {
        McpPreferencesPage page = new McpPreferencesPage(app);
        box(page.node(), "mcp.prefs.enabled").setSelected(on);
        page.save();
    }

    // ------------------------------------------------------------------ finestre

    static boolean empty(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.findAny().isEmpty();
        }
    }

    static Stage shown(Node page) {
        Stage stage = new Stage();
        stage.setScene(new Scene((Parent) page, 720, 520));
        stage.show();
        return stage;
    }

    /** La casella con quel testo; una pagina non ancora mostrata è un riquadro che scorre. */
    static CheckBox box(Node page, String key) {
        Node content = page instanceof javafx.scene.control.ScrollPane scroll ? scroll.getContent() : page;
        return nodes(content, CheckBox.class).stream().filter(b -> I18n.t(key).equals(b.getText())).findFirst()
                .orElseThrow(() -> new IllegalStateException("manca la casella " + key));
    }

    static <T extends Node> List<T> nodes(Node root, Class<T> type) {
        return ProvaFile.nodes(root).filter(type::isInstance).map(type::cast).toList();
    }

    /** La tabella dei clienti nell'albero dell'assistente. */
    static TreeItem<?> table(Stage dialog) throws Exception {
        TreeView<?> tree = fx(() -> nodes(dialog.getScene().getRoot(), TreeView.class).getFirst());
        prova(await(() -> fx(() -> clienti(tree) != null)), "l'albero non ha la tabella dei clienti");
        return fx(() -> clienti(tree));
    }

    private static void prova(boolean ok, String problem) {
        if (!ok) {
            throw new IllegalStateException(problem);
        }
    }

    private static TreeItem<?> clienti(TreeView<?> tree) {
        for (TreeItem<?> item : tree.getRoot().getChildren()) {
            if ("clienti".equals(String.valueOf(item.getValue()))) {
                return item;
            }
        }
        return null;
    }

    static TextArea input(Stage dialog) {
        return nodes(dialog.getScene().getRoot(), TextArea.class).stream().filter(TextArea::isEditable).findFirst()
                .orElseThrow();
    }

    static String previewed(Stage dialog) {
        return nodes(dialog.getScene().getRoot(), TextArea.class).stream()
                .filter(a -> !a.isEditable() && I18n.t("access.aiPreview").equals(a.getAccessibleText())).findFirst()
                .orElseThrow().getText();
    }

    static AiAssistantDialog.Target target() {
        return new AiAssistantDialog.Target() {
            @Override
            public String selectionOrStatement() {
                return "";
            }

            @Override
            public void insertStatement(String query) {
                // La prova guarda la richiesta, non l'editor.
            }
        };
    }
}
