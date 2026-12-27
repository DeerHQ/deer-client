package deer.client.app;

import static deer.client.app.AssistenteLentoSmoke.box;
import static deer.client.app.AssistenteLentoSmoke.empty;
import static deer.client.app.AssistenteLentoSmoke.input;
import static deer.client.app.AssistenteLentoSmoke.nodes;
import static deer.client.app.AssistenteLentoSmoke.previewed;
import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.pipe;

import deer.client.ai.AiConfig;
import deer.client.ai.ChatConversation;
import deer.client.app.ai.AiAssistantDialog;
import deer.client.app.ai.AiChatPanel;
import deer.client.app.ai.AiPreferencesPage;
import deer.client.app.ai.AiPrefs;
import deer.client.app.ai.AiPromptsPage;
import deer.client.app.ai.AiSettings;
import deer.client.app.ai.AiSuggestion;
import deer.client.app.ai.mcp.McpPreferencesPage;
import deer.client.app.ai.mcp.McpService;
import deer.client.app.ai.mcp.McpSettings;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.notes.ObjectNotes;
import deer.client.app.save.FileFermo;
import deer.client.app.save.FileTurns;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import deer.client.core.Secret;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBoxTreeItem;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TreeItem;
import javafx.stage.Stage;

/**
 * Il modo «assistente-fermo»: conversazioni, allegati, note,
 * preferenze e server MCP con i loro file fermi. Il thread JavaFX risponde,
 * niente parte prima che si veda tutto ciò che parte, i messaggi restano
 * nell'ordine e «non salvare le conversazioni» vince su una scrittura in coda.
 */
final class AssistenteFermoSmoke {
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final FakeAiProvider fake;
    private final Path config;
    private final Path chats;
    private final Path chat;
    private final ProvaFile prova = new ProvaFile("assistente-fermo");

    AssistenteFermoSmoke(AppContext app, MainWindow window, ConnectionProfile profile, FakeAiProvider fake) {
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.fake = fake;
        this.config = app.platform().directories().config();
        this.chats = app.platform().directories().data().resolve("ai-chats");
        this.chat = chats.resolve(profile.id() + ".json");
    }

    void run(Consumer<Boolean> done) {
        prova.run(() -> {
            AiChatPanel panel = opened();
            attachments(panel);
            messages(panel);
            assistant();
            preferences();
            server();
        }, ok -> {
            fake.close();
            done.accept(ok);
        });
    }

    // ------------------------------------------------------------------ chat

    /** La conversazione salvata non risponde: si vede l'attesa, non si manda; «@ai» aspetta il suo contesto. */
    private AiChatPanel opened() throws Exception {
        String saved = Files.readString(chat);
        SqlEditorTab editor = fx(() -> {
            window.openEditor(profile, "-- @ai elenca i clienti", false);
            SqlEditorTab tab = window.currentEditor().orElseThrow();
            tab.code().moveTo(tab.code().getLength());
            return tab;
        });
        prova.stuck(pipe(chat), saved, "apertura del pannello e «@ai»", () -> {
            window.aiDock().show();
            window.aiDock().panel().selectConnection(profile);
            window.aiDock().panel().input().setText("Presto");
            window.aiDock().panel().send();
            editor.ai().inline();
        }, () -> {
            AiChatPanel opening = fx(() -> window.aiDock().panel());
            prova.check(fx(() -> opening.conversation().isEmpty() && send(opening).isDisabled()
                    && label(opening, I18n.t("ai.chat.opening"))), "prima della conversazione si può già mandare");
            prova.check(fake.requests().isEmpty(), "una richiesta è partita senza la conversazione: "
                    + fake.requests());
        });
        AiChatPanel panel = fx(() -> window.aiDock().panel());
        prova.check(await(() -> fx(() -> panel.conversation().isPresent() && !send(panel).isDisabled())),
                "la conversazione non arriva");
        prova.check(fx(() -> panel.conversation().orElseThrow().messages().size() == 2
                && label(panel, "Che tabelle ci sono?")), "la conversazione salvata non si vede");
        prova.check(await(() -> fx(() -> editor.ai().suggestion().map(AiSuggestion::isReady).orElse(false))),
                "«@ai» non finisce");
        prova.check(fake.requests().size() == 1 && fake.last().contains("I clienti dismessi non si contano."),
                "«@ai» è partita senza il contesto della conversazione: " + fake.requests());
        fx(() -> {
            editor.ai().dismiss();
            panel.input().clear();
            return null;
        });
        ProvaFile.replacePipe(chat, saved);
        return panel;
    }

    /** Un allegato fermo tiene il messaggio e il posto; tolto, gli altri vanno avanti. */
    private void attachments(AiChatPanel panel) throws Exception {
        Path stuck = pipe(config.resolveSibling("fermo.txt"));
        Path ready = Files.writeString(config.resolveSibling("pronto.txt"), "Solo il 2026.");
        CompletableFuture<List<CompletableFuture<Boolean>>> asked = new CompletableFuture<>();
        prova.responsive("allegato",
                () -> asked.complete(List.of(panel.addFile(stuck), panel.addFile(ready))),
                () -> Files.writeString(stuck, "in ritardo"));
        List<CompletableFuture<Boolean>> files = asked.get(60, TimeUnit.SECONDS);
        prova.check(fx(() -> send(panel).isDisabled() && panel.conversation().orElseThrow().context().size() == 1
                && label(panel, I18n.t("ai.chat.readingFile", "fermo.txt"))), "un allegato fermo non si vede o non tiene");
        fx(() -> {
            nodes(panel, Button.class).stream().filter(b -> I18n.t("ai.chat.removeContext", "fermo.txt")
                    .equals(b.getAccessibleText())).findFirst().orElseThrow().fire();
            return null;
        });
        prova.check(await(() -> files.stream().allMatch(CompletableFuture::isDone)) && !files.get(0).join()
                && files.get(1).join(), "tolto l'allegato fermo, l'altro non entra");
        prova.check(fx(() -> !send(panel).isDisabled() && panel.previewText().contains("Solo il 2026.")),
                "tolto l'allegato fermo non si manda");
        // Chi leggeva la pipe la lascia, e ciò che arriva dopo non rientra.
        Thread late = Thread.ofPlatform().daemon().start(() -> {
            try {
                Files.writeString(stuck, "tardi");
            } catch (java.io.IOException e) {
                prova.check(false, "l'allegato fermo non si scrive: " + e);
            }
        });
        prova.check(late.join(java.time.Duration.ofSeconds(30)), "nessuno legge più l'allegato fermo");
        ProvaFile.sleep(0.5);
        prova.check(fx(() -> panel.conversation().orElseThrow().context().size() == 2), "un allegato tolto rientra");
        // Una cartella trascinata nella chat non è un errore da mostrare.
        CompletableFuture<Boolean> folder = fx(() -> panel.addFile(config));
        prova.check(await(folder::isDone) && !folder.join() && fx(() -> nodes(panel, Label.class).stream()
                .noneMatch(l -> l.getText() != null && l.getText().startsWith("✗"))), "una cartella mostra un errore");
    }

    /** Il file non si scrive: i messaggi vanno avanti e arrivano nell'ordine; poi non si salva più niente. */
    private void messages(AiChatPanel panel) throws Exception {
        try (FileFermo _ = new FileFermo(app.writes(), chat)) {
            for (String text : List.of("Prima domanda", "Seconda domanda")) {
                int before = fake.requests().size();
                prova.responsive("messaggio", () -> {
                    panel.input().setText(text);
                    panel.send();
                });
                prova.check(await(() -> fx(() -> !panel.busy()) && fake.requests().size() > before),
                        "la risposta non arriva con il file fermo");
            }
        }
        prova.check(app.writes().drain(java.time.Duration.ofSeconds(30)), "le scritture non finiscono");
        String shown = fx(() -> panel.conversation().orElseThrow().toJson());
        prova.check(shown.equals(ChatConversation.fromJson(Files.readString(chat)).toJson())
                && shown.indexOf("Prima domanda") < shown.indexOf("Seconda domanda"),
                "il file non ha la conversazione mostrata: " + Files.readString(chat));

        try (FileFermo _ = new FileFermo(app.writes(), chat)) {
            int before = fake.requests().size();
            fx(() -> {
                panel.input().setText("Terza domanda");
                panel.send();
                return null;
            });
            prova.check(await(() -> fx(() -> !panel.busy()) && fake.requests().size() > before), "manca la risposta");
            AiPreferencesPage page = page();
            prova.responsive("conversazioni: non più salvate", () -> saving(page, false));
        }
        prova.check(app.writes().drain(java.time.Duration.ofSeconds(30)) && empty(chats),
                "una scrittura in coda rimette la conversazione cancellata");
        prova.check(fx(() -> panel.conversation().orElseThrow().messages().size() > 4),
                "la conversazione è sparita anche dalla finestra");
        AiPreferencesPage page = page();
        fx(() -> {
            saving(page, true);
            return null;
        });
    }

    /** La pagina delle preferenze, disegnata: prima, la casella del modello non ha ancora il suo testo. */
    private AiPreferencesPage page() throws Exception {
        AiPreferencesPage page = fx(() -> new AiPreferencesPage(app));
        fx(() -> AssistenteLentoSmoke.shown(page.node()));
        fx(() -> null);
        return page;
    }

    private static void saving(AiPreferencesPage page, boolean on) {
        box(page.node(), "ai.prefs.saveChats").setSelected(on);
        page.save();
    }

    // ------------------------------------------------------------------ note

    /** Le note non rispondono: la finestra non si ferma, e senza note la richiesta non parte. */
    private void assistant() throws Exception {
        CompletableFuture<Void> held = new CompletableFuture<>();
        Thread.ofPlatform().daemon().start(() -> {
            // Chi legge un disco fermo tiene anche il lucchetto delle note.
            synchronized (ObjectNotes.class) {
                held.join();
            }
        });
        Stage dialog;
        try {
            prova.responsive("finestra dell'assistente con le note", () -> AiAssistantDialog.show(app, profile,
                    AssistenteLentoSmoke.target(), false), () -> held.complete(null));
            dialog = awaitWindow(I18n.t("ai.title") + " · " + profile.name());
            TreeItem<?> table = AssistenteLentoSmoke.table(dialog);
            prova.responsive("tabella scelta e richiesta scritta con le note", () -> {
                ((CheckBoxTreeItem<?>) table).setSelected(true);
                input(dialog).setText("Quanti clienti ci sono?");
            }, () -> held.complete(null));
            prova.check(fx(() -> send(dialog.getScene().getRoot()).isDisabled()
                    && label(dialog.getScene().getRoot(), I18n.t("ai.loadingNotes"))),
                    "senza le note la richiesta può partire");
        } finally {
            held.complete(null);
        }
        prova.check(await(() -> fx(() -> !send(dialog.getScene().getRoot()).isDisabled())), "le note non arrivano");
        String preview = fx(() -> previewed(dialog));
        prova.check(preview.contains(AssistenteLentoSmoke.TABLE_NOTE), "l'anteprima non ha la nota: " + preview);
        int before = fake.requests().size();
        fx(() -> {
            send(dialog.getScene().getRoot()).fire();
            return null;
        });
        prova.check(await(() -> fake.requests().size() > before) && fake.last()
                .contains(AssistenteLentoSmoke.TABLE_NOTE), "la nota mostrata non è partita: " + fake.last());
        fx(() -> {
            dialog.close();
            return null;
        });
    }

    // ------------------------------------------------------------------ preferenze e server

    /** Le scelte valgono subito, anche se i loro file non si scrivono. */
    private void preferences() throws Exception {
        List<String> names = List.of("ai-assistant.json", "ai-chat.json", "ai-prompts.json");
        FileFermo[] stuck = new FileFermo[names.size()];
        try {
            for (int i = 0; i < stuck.length; i++) {
                stuck[i] = new FileFermo(app.writes(), config.resolve(names.get(i)));
            }
            AiPreferencesPage page = page();
            prova.responsive("preferenze AI e prompt: OK", () -> {
                box(page.node(), "ai.prefs.tools").setSelected(true);
                box(page.node(), "ai.prefs.agentTools").setSelected(true);
                page.save();
                new AiPromptsPage(app).save();
            });
            prova.check(AiSettings.load(app).supportsTools() && AiPrefs.chat(app).agentTools(),
                    "le scelte non valgono finché il file non è scritto");
        } finally {
            for (FileFermo file : stuck) {
                if (file != null) {
                    file.close();
                }
            }
        }
        prova.check(app.writes().drain(java.time.Duration.ofSeconds(30)), "le scritture non finiscono");
        prova.check(new JsonFileStore<>(config.resolve("ai-assistant.json"), AiConfig.class).read().orElseThrow()
                .supportsTools() && new JsonFileStore<>(config.resolve("ai-chat.json"), AiPrefs.Chat.class).read()
                .orElseThrow().agentTools(), "le scelte non sono nei file");
    }

    /** Accendere e spegnere il server mentre il file dell'endpoint è fermo: vale l'ultima scelta. */
    private void server() throws Exception {
        Path endpoint = config.resolve(McpService.ENDPOINT_FILE);
        try (FileFermo _ = new FileFermo(app.writes(), endpoint)) {
            prova.responsive("server MCP: acceso", () -> mcp(true));
            prova.check(McpSettings.load(app).enabled() && McpService.of(app).endpoint().isEmpty(),
                    "la scelta non vale, o il server è acceso senza il suo file");
        }
        prova.check(await(() -> McpService.of(app).endpoint().isPresent()), "il server non si accende: "
                + McpService.of(app).lastError());
        prova.check(Files.readString(endpoint).contains(Integer.toString(McpService.of(app).endpoint().orElseThrow()
                .getPort())), "il file non ha la porta: " + Files.readString(endpoint));
        try (FileFermo _ = new FileFermo(app.writes(), endpoint)) {
            prova.responsive("server MCP: spento, acceso e spento", () -> {
                mcp(false);
                mcp(true);
                mcp(false);
            });
        }
        prova.check(await(() -> McpService.of(app).settled().isDone()) && McpService.of(app).endpoint().isEmpty()
                && !Files.exists(endpoint), "spento per ultimo, il server o il suo file restano");
        renewed(endpoint);
    }

    /** Il token rinnovato mentre il server si accende: quello di prima, già letto, non vale più. */
    private void renewed(Path endpoint) throws Exception {
        String before;
        try (Secret token = McpService.of(app).token()) {
            before = token.reveal();
        }
        CompletableFuture<Void> go = new CompletableFuture<>();
        try {
            try (FileFermo _ = new FileFermo(app.writes(), endpoint)) {
                fx(() -> {
                    mcp(true);
                    return null;
                });
                // In coda dopo la chiusura e prima dell'accensione, che intanto legge il token.
                FileTurns.submit(app.writes(), endpoint, go::join);
            }
            ProvaFile.sleep(0.5);
            prova.responsive("server MCP: token rinnovato", () -> {
                ScrollPane page = (ScrollPane) new McpPreferencesPage(app).node();
                nodes(page.getContent(), Button.class).stream().filter(b -> I18n.t("mcp.prefs.newToken")
                        .equals(b.getText())).findFirst().orElseThrow().fire();
            }, () -> go.complete(null));
        } finally {
            go.complete(null);
        }
        prova.check(await(() -> McpService.of(app).settled().isDone() && McpService.of(app).endpoint().isPresent()),
                "dopo il rinnovo il server non si accende: " + McpService.of(app).lastError());
        try (Secret token = McpService.of(app).token()) {
            prova.check(!before.equals(token.reveal()) && status(before) == 401 && status(token.reveal()) == 200,
                    "il token di prima vale ancora: " + status(before) + ", quello nuovo: " + status(token.reveal()));
        }
        fx(() -> {
            mcp(false);
            return null;
        });
        prova.check(await(() -> McpService.of(app).settled().isDone()), "il server non si spegne");
    }

    /** Che cosa risponde il server a chi porta quel token. */
    private int status(String token) throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(McpService.of(app).endpoint().orElseThrow())
                    .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
                    .header("Authorization", "Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
                    .build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }

    private void mcp(boolean on) {
        McpPreferencesPage page = new McpPreferencesPage(app);
        box(page.node(), "mcp.prefs.enabled").setSelected(on);
        page.save();
    }

    // ------------------------------------------------------------------ nodi

    /** «Invia» del pannello, o «Genera» della finestra: il pulsante in evidenza. */
    private static Button send(javafx.scene.Node root) {
        List<Button> accent = nodes(root, Button.class).stream().filter(b -> b.getStyleClass().contains("accent")
                && !b.getStyleClass().contains("ai-insert")).toList();
        return accent.getLast();
    }

    private static boolean label(javafx.scene.Node root, String text) {
        return nodes(root, Label.class).stream().anyMatch(l -> text.equals(l.getText()));
    }
}
