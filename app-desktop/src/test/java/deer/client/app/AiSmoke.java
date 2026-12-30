package deer.client.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.ai.AiConfig;
import deer.client.ai.AiProviderKind;
import deer.client.ai.ChatMessage;
import deer.client.ai.ChatPart;
import deer.client.ai.ProviderPreset;
import deer.client.ai.PromptTemplate;
import deer.client.ai.mcp.McpHttpServer;
import deer.client.ai.mcp.McpServer;
import deer.client.app.ai.AiChatDock;
import deer.client.app.ai.AiChatPanel;
import deer.client.app.ai.AiDescribe;
import deer.client.app.ai.AiMeta;
import deer.client.app.ai.AiPreferencesPage;
import deer.client.app.ai.AiPrefs;
import deer.client.app.ai.AiPromptsPage;
import deer.client.app.ai.AiRequestDialog;
import deer.client.app.ai.AiSettings;
import deer.client.app.ai.AiSuggestion;
import deer.client.app.ai.QueryTrialWindow;
import deer.client.app.ai.QueryVariants;
import deer.client.app.ai.QueryVariantsWindow;
import deer.client.app.ai.mcp.McpPreferencesPage;
import deer.client.app.ai.mcp.McpService;
import deer.client.app.ai.mcp.McpSettings;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.navigator.NavValue;
import deer.client.app.navigator.NavigatorPane;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.history.QueryHistory;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TreeCell;
import javafx.scene.input.MouseButton;
import javafx.scene.robot.Robot;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «ai2» di {@link UiSmoke}: il pannello AI, {@code -- @ai}, «Correggi
 * con l'AI», «Descrivi con l'AI», i prompt salvati, le preferenze e il server
 * MCP, contro un servizio finto su 127.0.0.1 e la connessione SQLite di prova. Nessuna rete vera.
 */
final class AiSmoke {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final Path dir;
    private final List<String> problems = new ArrayList<>();
    private FakeAiProvider fake;
    private AiChatPanel panel;
    private SqlEditorTab editor;
    private McpHttpServer mcp;
    private final HttpClient http = HttpClient.newHttpClient();
    private String token;

    AiSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        Path p = Path.of(png).toAbsolutePath().getParent();
        this.dir = p == null ? Path.of(".").toAbsolutePath() : p;
    }

    void run() {
        try {
            fake = new FakeAiProvider();
            AiSettings.save(app, new AiConfig(AiProviderKind.OPENAI_COMPATIBLE, "fake-model", fake.baseUrl(),
                    ProviderPreset.OLLAMA.id(), "", true, true));
            AiPrefs.saveChat(app, new AiPrefs.Chat(true, true));
        } catch (Exception e) {
            problems.add("preparazione: " + e);
            end();
            return;
        }
        guard(this::chat);
    }

    // ------------------------------------------------------------------ passi

    private void chat() {
        AiChatDock dock = window.aiDock();
        dock.show();
        check(dock.isShowing(), "il pannello non si vede");
        panel = dock.panel();
        panel.selectConnection(profile);
        window.openEditor(profile, "", false);
        editor = currentEditor();
        DatabasePlugin plugin = AiMeta.plugin(app, profile).orElseThrow();
        MetaNode clienti = AiMeta.tableNode(plugin, null, "clienti");
        NavigatorPane navigator = UiSmoke.findNode(stage.getScene().getRoot(), NavigatorPane.class);
        navigator.reveal(profile, clienti);
        waitFor("clienti nel navigator", () -> cell(navigator, "clienti") != null, 15,
                () -> drag(cell(navigator, "clienti"), panel));
        waitFor("struttura di clienti nel contesto, trascinata dal navigator", () -> panel.conversation()
                .map(c -> c.context().size() == 1).orElse(false), 30, () -> {
            try {
                Path note = dir.resolve("ai2-note.sql");
                Files.writeString(note, "-- appunti\nSELECT 1;\n", StandardCharsets.UTF_8);
                Path img = dir.resolve("ai2-schema.png");
                Files.write(img, new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10});
                CompletableFuture<Boolean> text = panel.addFile(note);
                CompletableFuture<Boolean> image = panel.addFile(img);
                waitFor("file letti", () -> text.isDone() && image.isDone(), 15, () -> {
                    check(text.join(), "file di testo non aggiunto");
                    check(image.join(), "immagine non allegata");
                    question();
                });
            } catch (java.io.IOException e) {
                problems.add("file: " + e);
                end();
            }
        });
    }

    /** La riga del navigator con quel nome, se è scelta e si vede. */
    private static TreeCell<?> cell(NavigatorPane navigator, String name) {
        for (Node n : navigator.lookupAll(".tree-cell")) {
            if (n instanceof TreeCell<?> c && c.isSelected() && c.getItem() instanceof NavValue.Meta m
                    && m.node().name().equals(name)) {
                return c;
            }
        }
        return null;
    }

    /** Un trascinamento vero, con il mouse del sistema: gli eventi finti non hanno un contenuto. */
    private static void drag(Node from, Node to) {
        Robot robot = new Robot();
        Bounds a = from.localToScreen(from.getBoundsInLocal());
        Bounds b = to.localToScreen(to.getBoundsInLocal());
        double x = a.getMinX() + 60;
        double y = a.getCenterY();
        Timeline moves = new Timeline();
        int steps = 20;
        moves.getKeyFrames().add(new KeyFrame(Duration.millis(100), e -> robot.mouseMove(x, y)));
        moves.getKeyFrames().add(new KeyFrame(Duration.millis(200), e -> robot.mousePress(MouseButton.PRIMARY)));
        for (int i = 1; i <= steps; i++) {
            double part = (double) i / steps;
            moves.getKeyFrames().add(new KeyFrame(Duration.millis(200 + 60 * i), e -> robot.mouseMove(
                    x + (b.getCenterX() - x) * part, y + (b.getCenterY() - y) * part)));
        }
        moves.getKeyFrames().add(new KeyFrame(Duration.millis(400 + 60 * steps),
                e -> robot.mouseRelease(MouseButton.PRIMARY)));
        moves.play();
    }

    private void question() {
        check(panel.conversation().orElseThrow().context().size() == 2, "contesto: " + panel.conversation().orElseThrow().context().size());
        panel.input().setText("Quanti clienti ci sono?");
        String preview = panel.previewText();
        check(preview.contains("clienti") && preview.contains("nome") && preview.contains("ai2-note.sql"),
                "l'anteprima non mostra il contesto");
        check(!preview.contains("Grace"), "l'anteprima contiene righe senza consenso");
        int before = fake.requests().size();
        panel.send();
        waitFor("risposta in streaming", () -> !panel.busy() && fake.requests().size() > before, 20, () -> {
            String req = fake.last();
            check(req.contains("\"stream\":true"), "richiesta non in streaming");
            check(req.contains("data:image/png;base64"), "l'immagine non è partita");
            check(req.contains("\"tools\""), "strumenti non offerti");
            check(!req.contains("Grace"), "righe partite senza consenso");
            check(panel.conversation().orElseThrow().messages().size() == 2, "messaggi: "
                    + panel.conversation().orElseThrow().messages().size());
            check(!panel.insertButtons().isEmpty(), "manca «Inserisci nell'editor»");
            check(panel.messageButtons().stream().noneMatch(t -> t.equals(I18n.t("editor.runButton")) || t.equals("Execute")),
                    "c'è un pulsante Esegui");
            panel.insertButtons().getFirst().fire();
            check(editor.code().getText().contains(FakeAiProvider.SQL), "SQL non inserito nell'editor");
            // Una risposta già ricevuta continua a indicare il suo modello anche dopo il cambio.
            AiConfig original = AiSettings.load(app);
            int calls = fake.requests().size();
            try {
                editor.code().replaceText("");
                AiSettings.save(app, original.withModel("fake-vision"));
                panel.insertButtons().getFirst().fire();
                String inserted = editor.code().getText();
                check(inserted.contains(FakeAiProvider.SQL) && inserted.contains("fake-model")
                        && !inserted.contains("fake-vision"), "modello cambiato nella risposta precedente");
                check(editor.outputText().isBlank() && fake.requests().size() == calls, "inserimento con esecuzione o invio");
            } finally {
                AiSettings.save(app, original);
            }
            guard(this::tools);
        });
    }

    private void tools() {
        panel.input().setText("Usa gli STRUMENTI");
        int before = fake.requests().size();
        panel.send();
        waitFor("chiamate di strumenti", () -> !panel.busy() && fake.requests().size() > before, 20, () -> {
            check(panel.conversation().orElseThrow().pendingToolCalls().size() == 2, "strumenti in attesa: "
                    + panel.conversation().orElseThrow().pendingToolCalls().size());
            int asked = fake.requests().size();
            int allowed = panel.allowPendingTools();
            check(allowed == 2, "consensi dati: " + allowed);
            waitFor("risposta dopo gli strumenti", () -> fake.requests().size() > asked && !panel.busy()
                    && panel.conversation().orElseThrow().pendingToolCalls().isEmpty()
                    && panel.conversation().orElseThrow().messages().getLast().role() == ChatMessage.Role.ASSISTANT, 20, () -> {
                String req = fake.last();
                check(req.contains("\"role\":\"tool\""), "esiti degli strumenti non partiti");
                check(req.contains("Ada"), "le righe consentite non sono partite");
                guard(this::clearOtherConversation);
            });
        });
    }

    /** Aprire una nuova conversazione altrove lascia finire la risposta della connessione. */
    private void clearOtherConversation() {
        int before = fake.requests().size();
        panel.input().setText("Rispondi LENTO sulla connessione");
        panel.send();
        waitFor("risposta della connessione in corso", () -> fake.requests().size() > before, 20, () -> {
            panel.selectConnection(null);
            waitFor("conversazione senza connessione", () -> panel.conversation().isPresent(), 10, () -> {
                check(panel.busy(), "la risposta era già finita prima di «Nuova conversazione»");
                panel.lookupAll(".button").stream().filter(n -> n instanceof Button b
                        && I18n.t("ai.chat.clear").equals(b.getText())).map(Button.class::cast)
                        .findFirst().orElseThrow().fire();
                panel.selectConnection(profile);
                waitFor("risposta completa dopo il cambio di conversazione", () -> !panel.busy(), 30, () -> {
                    ChatMessage last = panel.conversation().orElseThrow().messages().getLast();
                    check(last.role() == ChatMessage.Role.ASSISTANT && last.parts().stream().anyMatch(
                            p -> p instanceof ChatPart.Text t && t.text().contains("parola59")),
                            "«Nuova conversazione» ha fermato la risposta di un'altra conversazione");
                    guard(this::stop);
                });
            });
        });
    }

    private void stop() {
        panel.input().setText("Rispondi LENTO");
        panel.send();
        later(0.8, () -> {
            check(panel.busy(), "la risposta lenta non è in corso");
            panel.stop();
            waitFor("stop", () -> !panel.busy(), 10, () -> {
                ChatMessage last = panel.conversation().orElseThrow().messages().getLast();
                boolean stopped = last.role() == ChatMessage.Role.ASSISTANT && last.parts().stream()
                        .anyMatch(p -> p instanceof ChatPart.Text t && t.text().contains("parola0"));
                check(stopped, "il testo parziale non è rimasto dopo lo stop");
                guard(this::inline);
            });
        });
    }

    private void inline() {
        editor.code().replaceText("-- @ai elenca i clienti per nome");
        editor.code().moveTo(editor.code().getLength());
        editor.ai().inline();
        waitFor("proposta @ai", () -> editor.ai().suggestion().map(AiSuggestion::isReady).orElse(false), 20, () -> {
            check(editor.ai().suggestion().get().shownLines().stream().anyMatch(l -> l.contains("FROM clienti")),
                    "la proposta non mostra l'SQL");
            editor.ai().suggestion().get().accept();
            String text = editor.code().getText();
            check(text.startsWith("-- @ai elenca") && text.contains(FakeAiProvider.SQL), "@ai non inserito: " + text);
            guard(this::fix);
        });
    }

    private void fix() {
        editor.code().replaceText("SELECT nme FROM clienti");
        editor.runText("SELECT nme FROM clienti");
        waitFor("errore e «Correggi con l'AI»", () -> editor.ai().fixAvailable(), 20, () -> {
            editor.ai().fixError();
            waitFor("finestra della correzione", () -> editor.ai().fixDialog().isPresent(), 10, () -> {
                AiRequestDialog d = editor.ai().fixDialog().get();
                check(d.previewText().contains("nme") && d.previewText().contains("clienti"),
                        "l'anteprima della correzione non ha istruzione e tabelle");
                check(fake.requests().size() > 0, "");
                int before = fake.requests().size();
                d.send();
                waitFor("risposta della correzione", () -> !d.busy() && fake.requests().size() > before
                        && !d.reply().isBlank(), 20, () -> {
                    d.runAction(0);
                    waitFor("diff della correzione", () -> editor.ai().suggestion().map(AiSuggestion::isReady)
                            .orElse(false), 10, () -> {
                        editor.ai().suggestion().get().accept();
                        check(editor.code().getText().contains("SELECT id, nome FROM clienti"),
                                "correzione non applicata: " + editor.code().getText());
                        guard(this::optimize);
                    });
                });
            });
        });
    }

    private void optimize() {
        String sql = "SELECT id, nome FROM clienti";
        editor.code().replaceText(sql);
        editor.code().moveTo(3);
        CompletableFuture<AiRequestDialog> opened = editor.optimizeWithAi().orElseThrow();
        waitFor("finestra «Ottimizza con l'AI»", opened::isDone, 15, () -> {
            AiRequestDialog d = opened.join();
            check(d.previewText().contains(sql) && d.previewText().contains("TABLE")
                    && d.previewText().contains("not available") && !d.previewText().contains("Grace"),
                    "l'anteprima di «Ottimizza» non ha query e struttura, o ha righe: " + d.previewText());
            int before = fake.requests().size();
            check(!d.busy(), "«Ottimizza» è partita da sola");
            d.send();
            waitFor("risposta di «Ottimizza»", () -> !d.busy() && fake.requests().size() > before
                    && !d.reply().isBlank(), 20, () -> {
                d.runAction(1);
                String all = window.currentEditor().map(t -> t.code().getText()).orElse("");
                check(all.contains(FakeAiProvider.SQL + ";") && all.contains("-- In ordine di nome."),
                        "le proposte non si aprono in un editor col motivo: " + all);
                d.runAction(0);
                waitFor("proposte verificate", () -> editor.ai().variants().map(QueryVariantsWindow::done)
                        .orElse(false), 20, () -> guard(() -> variants(sql)));
            });
        });
    }

    private void variants(String sql) {
        QueryVariantsWindow w = editor.ai().variants().orElseThrow();
        List<QueryVariants.Verdict> verdicts = w.shown().stream().map(QueryVariants.Checked::verdict).toList();
        check(verdicts.equals(List.of(QueryVariants.Verdict.UNKNOWN_COST, QueryVariants.Verdict.INDEX,
                QueryVariants.Verdict.DIFFERENT_COLUMNS, QueryVariants.Verdict.REJECTED)),
                "esiti delle proposte: " + w.shown());
        UiSmoke.snapshot(w.stage(), dir.resolve("ai2-proposte.png").toString());
        QueryTrialWindow t = w.openTrial();
        check(t.measures().size() == 3 && t.measures().stream().allMatch(java.util.Optional::isEmpty),
                "la prova dei tempi è partita da sola: " + t.measures());
        check(t.question().contains("6") && t.question().contains(profile.name()), "conferma: " + t.question());
        t.run();
        waitFor("tempi delle proposte", () -> !t.running(), 30, () -> {
            check(t.measures().get(1).orElseThrow().times().size() == 3 && t.measures().get(2).isEmpty(),
                    "tempi: " + t.measures());
            UiSmoke.snapshot(t.stage(), dir.resolve("ai2-tempi.png").toString());
            t.stage().close();
            guard(() -> showVariant(w, sql));
        });
    }

    private void showVariant(QueryVariantsWindow w, String sql) {
        w.showInEditor(0);
        waitFor("diff di «Ottimizza»", () -> editor.ai().suggestion().map(AiSuggestion::isReady).orElse(false), 10,
                () -> {
                    check(editor.code().getText().equals(sql), "la proposta è entrata senza essere accettata");
                    check(window.currentEditor().orElse(null) == editor, "la differenza è in un editor che non si vede");
                    editor.ai().suggestion().get().accept();
                    check(editor.code().getText().equals(FakeAiProvider.SQL),
                            "proposta non applicata: " + editor.code().getText());
                    guard(this::describe);
                });
    }

    private void describe() {
        DatabasePlugin plugin = AiMeta.plugin(app, profile).orElseThrow();
        MetaNode clienti = AiMeta.tableNode(plugin, null, "clienti");
        CompletableFuture<AiRequestDialog> opened = AiDescribe.show(app, profile, clienti);
        waitFor("finestra «Descrivi»", opened::isDone, 15, () -> {
            AiRequestDialog d = opened.join();
            check(d.previewText().contains("CREATE TABLE") && !d.previewText().contains("Grace"),
                    "l'anteprima di «Descrivi» non è il DDL");
            int before = fake.requests().size();
            d.send();
            waitFor("descrizione", () -> !d.busy() && fake.requests().size() > before, 20, () -> {
                check(!d.reply().isBlank(), "descrizione vuota");
                d.stage().close();
                guard(this::prompts);
            });
        });
    }

    private void prompts() {
        AiPromptsPage page = new AiPromptsPage(app);
        check(!page.prompts().isEmpty(), "nessun prompt di partenza");
        PromptTemplate t = new PromptTemplate("Prova", "Spiega {selection} in {dialect} su {table}");
        editor.code().replaceText("SELECT 42");
        editor.code().selectAll();
        panel.applyTemplate(t);
        String in = panel.input().getText();
        check(in.contains("SELECT 42") && !in.contains("{dialect}") && in.contains("clienti"),
                "prompt non riempito: " + in);
        panel.input().clear();
        AiPreferencesPage prefs = new AiPreferencesPage(app);
        check(prefs.node() != null, "");
        new McpPreferencesPage(app);
        guard(this::mcp);
    }

    private void mcp() {
        try {
            McpSettings.save(app, McpSettings.defaults().withAlwaysAllow(profile.id(), true));
            token = "smoke-" + Long.toHexString(System.nanoTime());
            try (Secret s = Secret.of(token)) {
                mcp = McpHttpServer.start(new McpServer(McpService.of(app), AppContext.version()), 0, s);
            }
        } catch (Exception e) {
            problems.add("MCP: " + e);
            end();
            return;
        }
        AtomicInteger id = new AtomicInteger();
        CompletableFuture<List<String>> calls = rpc(id, "initialize", "{\"protocolVersion\":\"2025-06-18\","
                + "\"capabilities\":{},\"clientInfo\":{\"name\":\"smoke\",\"version\":\"1\"}}", true)
                .thenCompose(init -> rpc(id, "tools/list", "{}", true).thenApply(l -> List.of(init, l)))
                .thenCompose(prev -> call(id, "list_connections", "{}").thenApply(r -> plus(prev, r)))
                .thenCompose(prev -> call(id, "run_query", "{\"connection\":\"" + profile.name()
                        + "\",\"sql\":\"SELECT nome FROM clienti ORDER BY id\"}").thenApply(r -> plus(prev, r)))
                .thenCompose(prev -> call(id, "run_query", "{\"connection\":\"" + profile.name()
                        + "\",\"sql\":\"DELETE FROM clienti\"}").thenApply(r -> plus(prev, r)))
                .thenCompose(prev -> rpc(id, "tools/list", "{}", false).thenApply(r -> plus(prev, r)))
                .thenCompose(prev -> call(id, "list_tables", "{\"connection\":\"" + profile.name() + "\"}")
                        .thenApply(r -> plus(prev, r)))
                .thenCompose(prev -> call(id, "describe_table", "{\"connection\":\"" + profile.name()
                        + "\",\"table\":\"totali\"}").thenApply(r -> plus(prev, r)))
                .thenCompose(prev -> call(id, "describe_table", "{\"connection\":\"" + profile.name()
                        + "\",\"table\":\"ordini\"}").thenApply(r -> plus(prev, r)));
        waitFor("MCP", calls::isDone, 30, () -> {
            List<String> r = calls.join();
            check(r.get(0).contains("protocolVersion"), "initialize: " + r.get(0));
            check(r.get(1).contains("run_query") && r.get(1).contains("describe_table"), "tools/list");
            check(r.get(2).contains(profile.name()), "list_connections: " + r.get(2));
            check(r.get(3).contains("Ada") && r.get(3).contains("\"isError\":false"), "run_query: " + r.get(3));
            check(r.get(4).contains("\"isError\":true") && r.get(4).contains("Rifiutata"), "DELETE: " + r.get(4));
            check(r.get(5).startsWith("401"), "senza token: " + r.get(5));
            check(r.get(6).contains("ordini") && r.get(6).contains("totali") && r.get(6).contains("VIEW"),
                    "list_tables senza la vista: " + r.get(6));
            check(r.get(7).contains("VIEW totali (") && r.get(7).contains("totale"), "vista descritta: " + r.get(7));
            check(r.get(8).contains("TABLE ordini ("), "tabella descritta: " + r.get(8));
            confirmFlow(id);
        });
    }

    /** Senza «consenti sempre» la query aspetta la conferma: qui la si rifiuta. */
    private void confirmFlow(AtomicInteger id) {
        McpSettings.save(app, McpSettings.defaults());
        CompletableFuture<String> asked = call(id, "run_query", "{\"connection\":\"" + profile.name()
                + "\",\"sql\":\"SELECT COUNT(*) FROM ordini\"}");
        waitFor("conferma MCP", () -> confirmPane() != null, 15, () -> {
            DialogPane pane = confirmPane();
            for (ButtonType b : pane.getButtonTypes()) {
                if (b.getButtonData() == ButtonBar.ButtonData.CANCEL_CLOSE) {
                    ((Button) pane.lookupButton(b)).fire();
                }
            }
            waitFor("rifiuto MCP", asked::isDone, 10, () -> {
                String r = asked.join();
                check(r.contains("\"isError\":true"), "query rifiutata ma eseguita: " + r);
                guard(this::mcpHistory);
            });
        });
    }

    /** Le sette chiamate degli strumenti, anche quelle rifiutate, restano nella cronologia. */
    private void mcpHistory() {
        var saved = app.historyOpened().thenApplyAsync(ready -> {
            QueryHistory history = app.history().orElseThrow();
            long until = System.nanoTime() + 5_000_000_000L;
            try {
                List<QueryHistory.Entry> entries = history.recent(7, "-- MCP");
                while (entries.size() < 7 && System.nanoTime() < until) {
                    Thread.sleep(50);
                    entries = history.recent(7, "-- MCP");
                }
                return entries;
            } catch (java.sql.SQLException | InterruptedException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, app.background());
        waitFor("cronologia MCP", saved::isDone, 10, () -> {
            var entries = saved.join();
            check(entries.size() == 7, "cronologia MCP: " + entries.size() + " voci su 7");
            check(entries.stream().anyMatch(e -> e.success() && e.sql().startsWith("-- MCP list_connections")
                    && e.connectionId() == null), "manca l'elenco delle connessioni");
            check(entries.stream().anyMatch(e -> e.success() && profile.id().equals(e.connectionId())
                    && e.sql().equals("-- MCP\nSELECT nome FROM clienti ORDER BY id")), "manca la lettura MCP");
            check(entries.stream().anyMatch(e -> !e.success() && profile.id().equals(e.connectionId())
                    && e.sql().equals("-- MCP\nSELECT COUNT(*) FROM ordini") && !e.message().isBlank()),
                    "manca il rifiuto MCP");
            guard(this::floating);
        });
    }

    private void floating() {
        AiChatDock dock = window.aiDock();
        dock.toggleFloating();
        check(dock.isFloating() && dock.isShowing(), "il pannello non va in una finestra sua");
        dock.toggleFloating();
        check(!dock.isFloating() && dock.isShowing(), "il pannello non torna nella finestra");
        UiSmoke.snapshot(stage, dir.resolve("ai2.png").toString());
        end();
    }

    // ------------------------------------------------------------------ attrezzi

    /** La finestra di conferma del server MCP, se è aperta. */
    private static DialogPane confirmPane() {
        for (Window w : Window.getWindows()) {
            if (w instanceof Stage st && st.isShowing() && I18n.t("mcp.confirm.title").equals(st.getTitle())
                    && st.getScene() != null && st.getScene().getRoot() instanceof DialogPane p) {
                return p;
            }
        }
        return null;
    }

    private CompletableFuture<String> call(AtomicInteger id, String tool, String args) {
        return rpc(id, "tools/call", "{\"name\":\"" + tool + "\",\"arguments\":" + args + "}", true);
    }

    private CompletableFuture<String> rpc(AtomicInteger id, String method, String params, boolean withToken) {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":" + id.incrementAndGet() + ",\"method\":\"" + method
                + "\",\"params\":" + params + "}";
        HttpRequest.Builder b = HttpRequest.newBuilder(mcp.endpoint()).header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (withToken) {
            b.header("Authorization", "Bearer " + token);
        }
        return http.sendAsync(b.build(), HttpResponse.BodyHandlers.ofString()).thenApply(r -> {
            if (r.statusCode() != 200) {
                return r.statusCode() + " " + r.body();
            }
            try {
                JsonNode n = JSON.readTree(r.body());
                return n.has("result") ? n.get("result").toString() : n.toString();
            } catch (java.io.IOException e) {
                return r.body();
            }
        });
    }

    private static List<String> plus(List<String> list, String s) {
        List<String> out = new ArrayList<>(list);
        out.add(s);
        return out;
    }

    private SqlEditorTab currentEditor() {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            TabPane p = (TabPane) n;
            Tab t = p.getSelectionModel().getSelectedItem();
            if (t instanceof SqlEditorTab e) {
                return e;
            }
        }
        throw new IllegalStateException("nessun editor");
    }

    private void check(boolean ok, String problem) {
        if (!ok && !problem.isEmpty()) {
            problems.add(problem);
        }
    }

    private void guard(Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            problems.add("eccezione: " + e);
            end();
        }
    }

    private void waitFor(String what, BooleanSupplier until, double seconds, Runnable then) {
        long deadline = System.nanoTime() + (long) (seconds * 1e9);
        poll(what, until, deadline, then);
    }

    private void poll(String what, BooleanSupplier until, long deadline, Runnable then) {
        boolean ok;
        try {
            ok = until.getAsBoolean();
        } catch (RuntimeException e) {
            problems.add(what + ": " + e);
            end();
            return;
        }
        if (ok) {
            guard(then);
        } else if (System.nanoTime() > deadline) {
            problems.add("tempo scaduto: " + what);
            end();
        } else {
            later(0.1, () -> poll(what, until, deadline, then));
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private boolean ended;

    private void end() {
        if (ended) {
            return;
        }
        ended = true;
        if (mcp != null) {
            mcp.close();
        }
        if (fake != null) {
            fake.close();
        }
        System.out.println("SMOKE ai2: richieste al servizio finto=" + (fake == null ? 0 : fake.requests().size())
                + " problemi=" + problems);
        UiSmoke.finishSmoke(app, window, problems.isEmpty());
    }
}
