package deer.client.app.ai;

import deer.client.ai.AiPrompt;
import deer.client.ai.ContextItem;
import deer.client.ai.InlineRequest;
import deer.client.ai.ReplyParser;
import deer.client.ai.SchemaContext;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.sql.SqlAnalyzer;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.TableReference;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.fxmisc.richtext.CodeArea;

/**
 * L'assistente dentro un editor SQL: la richiesta scritta come commento
 * {@code -- @ai <richiesta>} che diventa una proposta sotto il commento, e la
 * barra «Correggi con l'AI» quando un'istruzione fallisce, che propone la
 * correzione come differenza. Ogni proposta si accetta o si rifiuta; nulla
 * si esegue da solo.
 */
public final class EditorAi {
    /** Le tabelle al massimo descritte nella richiesta di correzione. */
    static final int MAX_FIX_TABLES = 8;

    private final AppContext app;
    private final SqlEditorTab tab;
    private final HBox bar = new HBox();
    private final Label barText = new Label();
    private final Button fix = new Button(I18n.t("ai.fix.button"));
    /** Al posto di {@link #fix} quando l'errore non è dell'SQL: manca un'impostazione. */
    private final Button setup = new Button(I18n.t("simulation.settings"));
    private AiSuggestion suggestion;
    private Failure failure;
    private AiRequestDialog fixDialog;
    private AiRequestDialog optimizeDialog;
    private QueryVariantsWindow variants;
    /** La barra «Chiedi all'AI»: una domanda, Invio, la query nell'editor. */
    private final VBox askBar = new VBox();
    private final TextField askField = new TextField();
    private final Button askSend = new Button();
    private final Label askStatus = new Label();
    private CompletableFuture<?> asking;
    /** Il database su cui risponde l'AI: è la connessione dell'editor, mostrata qui. */
    private final javafx.scene.control.ComboBox<ConnectionProfile> askDb = new javafx.scene.control.ComboBox<>();
    private boolean askDbBound;
    private final Button askFix = new Button();

    /** Le tabelle descritte da sole al modello quando lo schema è piccolo. */
    static final int ASK_ALL_TABLES = 20;
    /** Le tabelle al massimo scelte per nome quando lo schema è grande. */
    static final int ASK_MATCHED_TABLES = 10;

    /** Un'istruzione fallita: testo, posizione nell'editor ed errore. */
    private record Failure(String sql, int start, int end, String message) {}

    public EditorAi(AppContext app, SqlEditorTab tab) {
        this.app = app;
        this.tab = tab;
        fix.getStyleClass().add("accent");
        fix.setOnAction(e -> fixError());
        Button close = new Button("×");
        close.setAccessibleText(I18n.t("ai.close"));
        close.setOnAction(e -> clear());
        setup.getStyleClass().add("accent");
        // In un editor stretto si accorcia il messaggio: i pulsanti restano interi.
        for (Button b : List.of(fix, setup, close)) {
            b.setMinWidth(Region.USE_PREF_SIZE);
        }
        barText.setMaxWidth(Double.MAX_VALUE);
        barText.setMinWidth(0);
        HBox.setHgrow(barText, Priority.ALWAYS);
        bar.getChildren().addAll(barText, fix, setup, close);
        bar.getStyleClass().add("ai-fix-bar");
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setVisible(false);
        bar.setManaged(false);

        askField.setPromptText(I18n.t("ai.ask.prompt"));
        askField.setOnAction(e -> askNow());
        HBox.setHgrow(askField, Priority.ALWAYS);
        askSend.setText(I18n.t("ai.ask.send"));
        askSend.getStyleClass().add("accent");
        askSend.setDefaultButton(false);
        askSend.setOnAction(e -> {
            if (asking != null) {
                asking.cancel(true);
            } else {
                askNow();
            }
        });
        askFix.setText(I18n.t("ai.ask.fix"));
        askFix.setTooltip(new javafx.scene.control.Tooltip(I18n.t("ai.ask.fixHelp")));
        askFix.setOnAction(e -> fixQuery());
        Button more = new Button(I18n.t("ai.ask.more"));
        more.setTooltip(new javafx.scene.control.Tooltip(I18n.t("ai.ask.moreHelp")));
        more.setOnAction(e -> tab.openAiAssistant());
        Button askClose = new Button("×");
        askClose.setAccessibleText(I18n.t("ai.close"));
        askClose.setOnAction(e -> hideAsk());
        askStatus.getStyleClass().add("ai-ask-status");
        askStatus.setWrapText(true);
        askStatus.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        askStatus.setMinWidth(0);
        askStatus.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(askStatus, Priority.ALWAYS);
        askField.setMinWidth(260);
        Label dbLabel = new Label(I18n.t("ai.ask.database"));
        dbLabel.setLabelFor(askDb);
        dbLabel.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        askDb.setPromptText(I18n.t("ai.ask.chooseDatabase"));
        askDb.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(ConnectionProfile p) {
                return p == null ? "" : p.name();
            }

            @Override
            public ConnectionProfile fromString(String s) {
                return null;
            }
        });
        askDb.setPrefWidth(190);
        askDb.valueProperty().addListener((o, a, b) -> {
            if (b != null && asking == null) {
                AiCalls.problem(app).ifPresentOrElse(askStatus::setText, () -> askStatus.setText(""));
            }
        });
        // Due righe: il database con lo stato, poi la domanda. Su una sola, con i testi tradotti,
        // la casella non aveva posto per il suo suggerimento.
        HBox databaseRow = new HBox(dbLabel, askDb, askStatus, more, askClose);
        HBox questionRow = new HBox(askField, askSend, askFix);
        for (HBox row : List.of(databaseRow, questionRow)) {
            row.getStyleClass().add("ai-ask-row");
            row.setAlignment(Pos.CENTER_LEFT);
        }
        askBar.getChildren().addAll(databaseRow, questionRow);
        for (javafx.scene.control.Control c : List.of(askSend, askFix, more, askClose, askDb)) {
            c.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        }
        askBar.getStyleClass().add("ai-ask-bar");
        askBar.setVisible(false);
        askBar.setManaged(false);
        askField.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE) {
                hideAsk();
            }
        });
    }

    /** La barra «Chiedi all'AI», da mettere sopra l'editor. */
    public Node askBar() {
        return askBar;
    }

    /** Apre (o chiude) la barra della domanda, col cursore nella casella. */
    public void ask() {
        if (askBar.isVisible() && asking == null) {
            hideAsk();
            return;
        }
        if (!askDbBound) {
            askDbBound = true;
            askDb.itemsProperty().bind(tab.connectionChoices());
            askDb.valueProperty().bindBidirectional(tab.connectionProperty());
        }
        askBar.setVisible(true);
        askBar.setManaged(true);
        AiCalls.problem(app).ifPresentOrElse(askStatus::setText, () -> askStatus.setText(""));
        // Se la chiave o il modello mancano si sa solo guardando nell'archivio e sul disco.
        Fx.onWhileAlive(AiSettings.check(app), this, (ai, changed) -> {
            if (changed && ai.asking == null) {
                AiCalls.problem(ai.app).ifPresentOrElse(ai.askStatus::setText, () -> ai.askStatus.setText(""));
            }
        }, (ai, e) -> ai.askStatus.setText("✗ " + Fx.message(e)));
        // Un editor nuovo senza database prende l'unico possibile; altrimenti si sceglie qui.
        if (tab.adoptOnlyConnection()) {
            askField.requestFocus();
        } else {
            askStatus.setText(I18n.t("ai.ask.noConnection"));
            askDb.requestFocus();
            Platform.runLater(askDb::show);
        }
    }

    private void hideAsk() {
        if (asking != null) {
            asking.cancel(true);
        }
        askBar.setVisible(false);
        askBar.setManaged(false);
        code().requestFocus();
    }

    /** Vero se la barra della domanda è aperta. */
    public boolean askShowing() {
        return askBar.isVisible();
    }

    /** Scrive la domanda e la invia, per le prove. */
    public CompletableFuture<String> ask(String request) {
        ask();
        askField.setText(request);
        return askNow();
    }

    /**
     * Prepara la domanda con le tabelle scelte automaticamente. Dopo la
     * conferma, il modello riceve il testo mostrato nell'anteprima e la
     * query torna nell'editor senza essere eseguita.
     */
    private CompletableFuture<String> askNow() {
        String request = askField.getText() == null ? "" : askField.getText().strip();
        if (FIX_WORDS.contains(request.toLowerCase(java.util.Locale.ROOT).replaceAll("[.!?]+$", ""))) {
            askField.clear();
            return fixQuery();
        }
        CompletableFuture<String> done = new CompletableFuture<>();
        if (request.isEmpty() || asking != null) {
            done.cancel(false);
            return done;
        }
        Optional<String> problem = AiCalls.problem(app);
        if (problem.isPresent()) {
            askStatus.setText(problem.get());
            done.completeExceptionally(new IllegalStateException(problem.get()));
            return done;
        }
        if (!tab.adoptOnlyConnection()) {
            // Senza database il modello non ha tabelle: risponderebbe a vuoto.
            askStatus.setText(I18n.t("ai.ask.noConnection"));
            askDb.requestFocus();
            askDb.show();
            done.completeExceptionally(new IllegalStateException(I18n.t("ai.ask.noConnection")));
            return done;
        }
        ConnectionProfile profile = tab.profile().orElse(null);
        String dialect = dialect();
        askStatus.setText(I18n.t("ai.ask.preparing"));
        busy(true);
        CompletableFuture<List<TableInfo>> tables = profile == null
                ? CompletableFuture.completedFuture(List.of())
                : AiMeta.metadata(app, profile).thenCompose(this::scope)
                        .exceptionally(e -> List.of());
        CompletableFuture<AiPrompt> prepared = tables
                .thenCompose(infos -> SchemaContexts.tables(app, profile, choose(infos, request)))
                .thenApply(chosen -> AiCalls.builder().generate(
                        new SchemaContext(dialect, chosen, Map.of(), false), request));
        CompletableFuture<String> call = new CompletableFuture<>();
        asking = call;
        Fx.on(Platform::runLater, prepared, prompt -> {
            if (call.isDone()) {
                return;
            }
            if (askBar.getScene() == null || !confirmAsk(askBar.getScene().getWindow(), prompt)) {
                call.cancel(false);
                return;
            }
            askStatus.setText(I18n.t("ai.ask.thinking"));
            CompletableFuture<String> sent = AiCalls.send(app, prompt, null);
            call.whenComplete((reply, failure) -> {
                if (call.isCancelled()) {
                    sent.cancel(true);
                }
            });
            Fx.on(sent, call::complete, call::completeExceptionally);
        }, call::completeExceptionally);
        String source = AiSettings.describe(AiSettings.load(app));
        Fx.on(call, reply -> {
            askDone();
            String sql = ReplyParser.extractSql(reply);
            if (sql.isBlank() || onlyComments(sql)) {
                // Il modello non ha una query da dare: lo dice nella barra, l'editor resta com'è.
                String why = sql.lines().map(l -> l.replaceFirst("^\\s*--\\s?", "").strip())
                        .filter(l -> !l.isEmpty()).reduce((a, b) -> a + " " + b).orElse("");
                askStatus.setText(why.isEmpty() ? I18n.t("ai.emptyReply") : "✗ " + why);
                done.complete("");
                return;
            }
            insertQuery(GeneratedSql.mark(sql, source));
            askStatus.setText(I18n.t("ai.ask.done"));
            askField.clear();
            done.complete(sql);
        }, e -> {
            askDone();
            askStatus.setText(e instanceof CancellationException ? "" : "✗ " + Fx.message(e));
            done.completeExceptionally(e);
        });
        return done;
    }

    private static boolean confirmAsk(Window owner, AiPrompt prompt) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(I18n.t("ai.preview"));
        dialog.setHeaderText(I18n.t("ai.ask.previewHelp"));
        dialog.setResizable(true);
        TextArea preview = A11y.name(new TextArea(PreviewLines.wrapped(prompt.preview())), I18n.t("access.aiPreview"));
        preview.setEditable(false);
        preview.setWrapText(true);
        preview.setPrefColumnCount(72);
        preview.setPrefRowCount(16);
        dialog.getDialogPane().setContent(preview);
        ButtonType send = new ButtonType(I18n.t("ai.send"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(send, ButtonType.CANCEL);
        ((Button) dialog.getDialogPane().lookupButton(send)).setDefaultButton(false);
        ((Button) dialog.getDialogPane().lookupButton(ButtonType.CANCEL)).setDefaultButton(true);
        return dialog.showAndWait().filter(send::equals).isPresent();
    }

    /** Le parole che, scritte da sole nella barra, valgono «Correggi». */
    static final java.util.Set<String> FIX_WORDS = java.util.Set.of("correggi", "correggila", "sistema",
            "sistemala", "fix", "fix it", "korrigieren", "corriger", "corrige", "corregir", "corrigir");

    /**
     * «Correggi»: verifica la query sotto il cursore col piano (senza
     * eseguirla); se il database la rifiuta, il modello la corregge con
     * l'errore e la struttura delle tabelle che nomina, la correzione si
     * riverifica e prende il posto della query (si torna indietro con
     * Annulla). Non si esegue nulla.
     */
    public CompletableFuture<String> fixQuery() {
        CompletableFuture<String> done = new CompletableFuture<>();
        if (asking != null) {
            done.cancel(false);
            return done;
        }
        if (!askBar.isVisible()) {
            ask();
        }
        if (!tab.adoptOnlyConnection()) {
            askStatus.setText(I18n.t("ai.ask.noConnection"));
            askDb.requestFocus();
            askDb.show();
            done.completeExceptionally(new IllegalStateException(I18n.t("ai.ask.noConnection")));
            return done;
        }
        Optional<deer.client.sql.SqlStatement> found = tab.selectedStatement();
        if (found.isEmpty() || found.get().text().isBlank()) {
            askStatus.setText(I18n.t("ai.ask.fixNothing"));
            done.complete("");
            return done;
        }
        deer.client.sql.SqlStatement st = found.get();
        String original = st.text();
        askStatus.setText(I18n.t("ai.ask.checking"));
        busy(true);
        CompletableFuture<String> flow = tab.validate(original).thenCompose(error -> {
            if (error.isEmpty()) {
                return CompletableFuture.completedFuture((String) null);
            }
            Optional<String> problem = AiCalls.problem(app);
            if (problem.isPresent()) {
                throw new IllegalStateException(problem.get());
            }
            Fx.later(() -> askStatus.setText(I18n.t("ai.ask.fixing", error.get())));
            return schemaFor(original).thenCompose(ctx -> AiCalls.send(app,
                    AiCalls.builder().fixError(ctx, original, error.get()), chunk -> { }));
        });
        asking = flow;
        Fx.on(flow, reply -> {
            if (reply == null) {
                askDone();
                askStatus.setText(I18n.t("ai.ask.valid"));
                done.complete(original);
                return;
            }
            String fixed = sameEnding(original, ReplyParser.extractSql(reply));
            if (fixed.isBlank() || onlyComments(fixed)) {
                askDone();
                askStatus.setText(I18n.t("ai.emptyReply"));
                done.complete("");
                return;
            }
            Fx.on(tab.validate(fixed), still -> {
                askDone();
                int end = Math.min(st.end(), code().getLength());
                if (st.start() <= end && code().getText(st.start(), end).equals(original)) {
                    code().replaceText(st.start(), end, fixed);
                    code().selectRange(st.start(), st.start() + fixed.length());
                } else {
                    insertQuery(fixed);
                }
                askStatus.setText(still.map(m -> I18n.t("ai.ask.fixedInvalid", m))
                        .orElse(I18n.t("ai.ask.fixed")));
                done.complete(fixed);
            }, e -> {
                askDone();
                askStatus.setText("✗ " + Fx.message(e));
                done.completeExceptionally(e);
            });
        }, e -> {
            askDone();
            askStatus.setText(e instanceof CancellationException ? "" : "✗ " + Fx.message(e));
            done.completeExceptionally(e);
        });
        return done;
    }

    /** La struttura delle tabelle che l'istruzione nomina, al massimo {@link #MAX_FIX_TABLES}. */
    private CompletableFuture<SchemaContext> schemaFor(String sql) {
        ConnectionProfile profile = tab.profile().orElse(null);
        SqlFlavor flavor = plugin().map(DatabasePlugin::flavor).orElse(SqlFlavor.STANDARD);
        Map<String, TableReference> refs = new LinkedHashMap<>();
        try {
            for (TableReference t : SqlAnalyzer.forFlavor(flavor).analyze(sql, 0).tables()) {
                if (t.kind() == TableReference.Kind.TABLE && !t.name().isBlank() && refs.size() < MAX_FIX_TABLES) {
                    refs.putIfAbsent((t.schema() == null ? "" : t.schema() + ".") + t.name(), t);
                }
            }
        } catch (RuntimeException e) {
            // Un'istruzione che non si analizza: la correzione parte senza tabelle.
        }
        String defaultSchema = tab.activeSchema().orElse(null);
        String dialect = dialect();
        List<CompletableFuture<Optional<TableInfo>>> loads = new ArrayList<>();
        if (profile != null) {
            for (TableReference t : refs.values()) {
                loads.add(AiMeta.tableInfo(app, profile, t.schema() == null ? defaultSchema : t.schema(), t.name())
                        .handle((info, e) -> e == null ? Optional.of(info) : Optional.<TableInfo>empty()));
            }
        }
        CompletableFuture<List<TableInfo>> named = CompletableFuture.allOf(loads.toArray(new CompletableFuture<?>[0]))
                .thenApply(v -> loads.stream().map(CompletableFuture::join).flatMap(Optional::stream).toList());
        // Un nome sbagliato non si trova: allora si descrivono le tabelle dello schema, come per «Chiedi».
        return named.thenCompose(found -> found.size() == refs.size() || profile == null
                ? CompletableFuture.completedFuture(found)
                : AiMeta.metadata(app, profile).thenCompose(this::scope)
                        .thenApply(all -> choose(all, sql)).exceptionally(e -> found))
                .thenCompose(infos -> SchemaContexts.tables(app, profile, infos))
                .thenApply(tables -> new SchemaContext(dialect, tables, Map.of(), false));
    }

    private void busy(boolean on) {
        askSend.setText(I18n.t(on ? "ai.ask.stop" : "ai.ask.send"));
        askField.setDisable(on);
        askFix.setDisable(on);
    }

    /**
     * La correzione finisce come l'originale: se il punto e virgola sta fuori
     * dall'istruzione sostituita, non se ne aggiunge un secondo.
     */
    static String sameEnding(String original, String fixed) {
        String f = fixed.strip();
        if (!original.strip().endsWith(";")) {
            while (f.endsWith(";")) {
                f = f.substring(0, f.length() - 1).stripTrailing();
            }
        }
        return f;
    }

    /** Vero se il testo ha solo commenti e righe vuote, nessuna istruzione. */
    static boolean onlyComments(String sql) {
        return sql.lines().map(String::strip).allMatch(l -> l.isEmpty() || l.startsWith("--"));
    }

    private void askDone() {
        asking = null;
        busy(false);
        askField.requestFocus();
    }

    /** La query nell'editor: al posto del testo se è vuoto, altrimenti su righe sue al cursore. */
    private void insertQuery(String body) {
        CodeArea c = code();
        if (c.getText().isBlank()) {
            c.replaceText(body);
            c.selectRange(0, body.length());
            return;
        }
        GeneratedSql.insert(c, c.getCaretPosition(), body, flavor());
    }

    /** Le tabelle dello schema attivo, o del solo schema utente se non ce n'è uno attivo. */
    private CompletableFuture<List<TableInfo>> scope(deer.client.engine.MetadataService md) {
        DatabasePlugin plugin = plugin().orElse(null);
        boolean catalogOnly = plugin != null && !plugin.usesSchemas() && plugin.usesCatalogs();
        Optional<String> active = tab.activeSchema();
        if (active.isPresent()) {
            String s = active.get();
            return md.schemaModel(catalogOnly ? s : null, catalogOnly ? null : s);
        }
        return md.roots().thenCompose(nodes -> {
            List<MetaNode> groups = new ArrayList<>();
            for (MetaNode n : nodes) {
                boolean system = plugin != null && plugin.isSystemSchema(n.name());
                if (!system && (n.kind() == MetaKind.SCHEMA || catalogOnly && n.kind() == MetaKind.CATALOG)) {
                    groups.add(n);
                }
            }
            if (groups.isEmpty()) {
                return md.schemaModel(null, null);
            }
            MetaNode g = groups.stream().filter(n -> List.of("public", "dbo", "main").contains(n.name()))
                    .findFirst().orElse(groups.getFirst());
            return schemaOf(md, g, catalogOnly);
        });
    }

    private static CompletableFuture<List<TableInfo>> schemaOf(deer.client.engine.MetadataService md, MetaNode g,
            boolean catalogOnly) {
        return md.schemaModel(catalogOnly ? g.name() : null, catalogOnly ? null : g.name());
    }

    /**
     * Le tabelle da descrivere: tutte se sono poche, altrimenti quelle il cui
     * nome compare nella domanda (anche al singolare), o le prime.
     */
    static List<TableInfo> choose(List<TableInfo> all, String request) {
        if (all.size() <= ASK_ALL_TABLES) {
            return all;
        }
        String q = request.toLowerCase(java.util.Locale.ROOT);
        List<TableInfo> matched = new ArrayList<>();
        for (TableInfo t : all) {
            String name = t.table().name().toLowerCase(java.util.Locale.ROOT);
            String stem = name.length() > 4 ? name.substring(0, name.length() - 1) : name;
            if ((q.contains(name) || q.contains(stem)) && matched.size() < ASK_MATCHED_TABLES) {
                matched.add(t);
            }
        }
        return matched.isEmpty() ? all.subList(0, ASK_ALL_TABLES) : matched;
    }

    /** La barra «Correggi con l'AI», da mettere sopra l'editor. */
    public Node bar() {
        return bar;
    }

    private CodeArea code() {
        return tab.code();
    }

    private deer.client.sql.SqlFlavor flavor() {
        return plugin().map(DatabasePlugin::flavor).orElse(deer.client.sql.SqlFlavor.STANDARD);
    }

    private Optional<DatabasePlugin> plugin() {
        return AiMeta.plugin(app, tab.profile().orElse(null));
    }

    private String dialect() {
        return AiMeta.dialect(app, tab.profile().orElse(null));
    }

    // ------------------------------------------------------------------ @ai

    /**
     * Genera la query della riga {@code -- @ai} vicino al cursore e la propone
     * sotto quella riga. Partono la richiesta, il nome del dialetto e il
     * contesto scelto nel pannello AI per questa connessione.
     */
    public void inline() {
        String text = code().getText();
        Optional<InlineRequest> found = InlineRequest.find(text, code().getCaretPosition());
        if (found.isEmpty()) {
            Fx.info(I18n.t("ai.inline.title"), I18n.t("ai.inline.howto"));
            return;
        }
        Optional<String> problem = AiCalls.problem(app);
        if (problem.isPresent()) {
            Fx.error(I18n.t("ai.inline.title"), problem.get());
            return;
        }
        InlineRequest r = found.get();
        dismiss();
        AiSuggestion s = new AiSuggestion(code(), I18n.t("ai.inline.heading", r.request()), "");
        suggestion = s;
        s.show(Math.max(0, r.insertAt() - 1));
        s.setStatus(I18n.t("ai.chat.opening"));
        AtomicBoolean cancelled = new AtomicBoolean();
        s.setOnCancel(() -> cancelled.set(true));
        String dialect = dialect();
        // Il contesto sta con la conversazione, che la prima volta si legge dal disco. Una modifica
        // al testo nel frattempo ritira la proposta, quindi il posto della query resta quello.
        Fx.on(AiConversations.of(app).open(tab.profile().map(ConnectionProfile::id).orElse(null)), conversation -> {
            if (!cancelled.get()) {
                inline(r, s, dialect, conversation.context());
            }
        }, e -> s.failed(Fx.message(e)));
    }

    private void inline(InlineRequest r, AiSuggestion s, String dialect, List<ContextItem> context) {
        String ctx = context.isEmpty() ? "" : "SQL dialect: " + dialect + "\n\n" + ContextItem.render(context);
        AiPrompt prompt = AiCalls.builder().inline(dialect, ctx, r.request());
        s.sending(prompt.preview());
        StringBuilder partial = new StringBuilder();
        CompletableFuture<String> call = AiCalls.send(app, prompt, chunk -> {
            partial.append(chunk);
            s.streaming(partial.toString());
        });
        s.setOnCancel(() -> call.cancel(true));
        String source = AiSettings.describe(AiSettings.load(app));
        Fx.on(call, reply -> {
            String sql = ReplyParser.extractSql(reply);
            if (sql.isBlank()) {
                s.failed(I18n.t("ai.emptyReply"));
                return;
            }
            String body = GeneratedSql.mark(sql, source);
            s.ready("", body, () -> {
                // Il testo non è cambiato: la proposta si ritira a ogni modifica.
                GeneratedSql.insert(code(), r.insertAt(), body, flavor());
            });
        }, e -> {
            if (!(e instanceof CancellationException)) {
                s.failed(Fx.message(e));
            }
        });
    }

    // ------------------------------------------------------------- correzione

    /** Un'istruzione è fallita: la barra propone la correzione. */
    public void statementFailed(String sql, int start, int end, String message, String forAssistant) {
        // Nella barra il messaggio è intero; all'assistente va senza i valori scritti nel dialogo dei parametri.
        failure = new Failure(sql, start, end, forAssistant);
        showBar(message, fix);
    }

    /**
     * L'istruzione non è partita perché manca un'impostazione: la barra non
     * propone di correggerla, porta dove si sceglie.
     */
    public void setupNeeded(String message, Runnable settings) {
        failure = null;
        setup.setOnAction(e -> settings.run());
        showBar(message, setup);
    }

    private void showBar(String message, Button action) {
        barText.setText("✗ " + message.lines().findFirst().orElse(""));
        for (Button b : List.of(fix, setup)) {
            b.setVisible(b == action);
            b.setManaged(b == action);
        }
        bar.setVisible(true);
        bar.setManaged(true);
    }

    /** L'errore non vale più (il testo è cambiato o una nuova esecuzione è partita). */
    public void clear() {
        failure = null;
        bar.setVisible(false);
        bar.setManaged(false);
    }

    /** Vero se la barra «Correggi con l'AI» è visibile. */
    public boolean fixAvailable() {
        return failure != null && bar.isVisible();
    }

    /**
     * Apre la richiesta di correzione: l'istruzione, l'errore e la struttura
     * delle tabelle che l'istruzione nomina. Prima di partire si vede il testo
     * esatto; la correzione torna come proposta nell'editor.
     */
    public void fixError() {
        Failure f = failure;
        if (f == null) {
            return;
        }
        ConnectionProfile profile = tab.profile().orElse(null);
        SqlFlavor flavor = plugin().map(DatabasePlugin::flavor).orElse(SqlFlavor.STANDARD);
        Map<String, TableReference> refs = new LinkedHashMap<>();
        try {
            for (TableReference t : SqlAnalyzer.forFlavor(flavor).analyze(f.sql(), 0).tables()) {
                if (t.kind() == TableReference.Kind.TABLE && !t.name().isBlank() && refs.size() < MAX_FIX_TABLES) {
                    refs.putIfAbsent((t.schema() == null ? "" : t.schema() + ".") + t.name(), t);
                }
            }
        } catch (RuntimeException e) {
            // Un'istruzione che non si analizza: la correzione parte senza tabelle.
        }
        String defaultSchema = tab.activeSchema().orElse(null);
        List<CompletableFuture<Optional<TableInfo>>> loads = new ArrayList<>();
        if (profile != null) {
            for (TableReference t : refs.values()) {
                loads.add(AiMeta.tableInfo(app, profile, t.schema() == null ? defaultSchema : t.schema(), t.name())
                        .handle((info, e) -> e == null ? Optional.of(info) : Optional.<TableInfo>empty()));
            }
        }
        CompletableFuture<List<TableInfo>> found = CompletableFuture.allOf(loads.toArray(new CompletableFuture<?>[0]))
                .thenApply(v -> loads.stream().map(CompletableFuture::join).flatMap(Optional::stream).toList());
        Fx.on(found.thenCompose(infos -> SchemaContexts.tables(app, profile, infos)), tables -> {
            SchemaContext ctx = new SchemaContext(dialect(), tables, Map.of(), false);
            AiPrompt prompt = AiCalls.builder().fixError(ctx, f.sql(), f.message());
            fixDialog = AiRequestDialog.show(app, I18n.t("ai.fix.title"), I18n.t("ai.fix.header"), prompt,
                    List.of(new AiRequestDialog.Action(I18n.t("ai.fix.show"), reply -> propose(f, reply),
                            true)));
        }, e -> Fx.error(I18n.t("ai.fix.title"), e));
    }

    /**
     * «Ottimizza con l'AI»: legge il piano dell'istruzione senza eseguirla e
     * apre la richiesta con istruzione, piano, struttura, righe e indici delle
     * tabelle. Prima di partire si vede il testo esatto. Se il piano non si
     * può leggere la richiesta parte senza, e la finestra lo dice.
     *
     * @param st l'istruzione nell'editor
     * @param filled la stessa istruzione con i parametri riempiti, per chiederne il piano
     * @return finisce quando la finestra è aperta
     */
    public CompletableFuture<AiRequestDialog> optimize(deer.client.sql.SqlStatement st,
            SqlEditorTab.Filled filled) {
        String sql = st.text();
        CompletableFuture<SchemaContext> schema = schemaFor(sql);
        CompletableFuture<AiRequestDialog> opened = new CompletableFuture<>();
        Fx.on(facts(filled.sql()).handle((f, e) -> e == null ? f : new PlanRead(Optional.empty(), Fx.message(e)))
                .thenCombine(schema, (read, ctx) -> Map.entry(read, ctx)), both -> {
            PlanRead read = both.getKey();
            AiPrompt prompt = AiCalls.builder().optimize(both.getValue(), sql,
                    read.facts().map(f -> filled.sql().equals(sql) ? PlanFacts.plan(f.plan())
                            : PlanFacts.planWithoutValues(f.plan())).orElse(""),
                    read.facts().map(PlanFacts::tables).orElse(""));
            List<String> header = new ArrayList<>(List.of(I18n.t("ai.optimize.header")));
            if (read.facts().isEmpty()) {
                header.add(read.problem().isBlank() ? I18n.t("ai.optimize.noPlan")
                        : I18n.t("ai.optimize.planFailed", read.problem()));
            }
            if (AiSettings.load(app).presetOrDefault() == deer.client.ai.ProviderPreset.DEER_AI
                    && !deer.client.ai.local.LocalModel.DEER_AI_SQL_1.knows(dialect())) {
                header.add(I18n.t("ai.optimize.unknownDialect", dialect()));
            }
            optimizeDialog = AiRequestDialog.show(app, I18n.t("ai.optimize.title"), String.join("\n", header), prompt,
                    List.of(new AiRequestDialog.Action(I18n.t("ai.optimize.verify"),
                                    reply -> verify(st, filled, both.getValue(), reply), false),
                            new AiRequestDialog.Action(I18n.t("ai.optimize.openAll"), this::openProposals, false)));
            opened.complete(optimizeDialog);
        }, e -> {
            Fx.error(I18n.t("ai.optimize.title"), e);
            opened.completeExceptionally(e);
        });
        return opened;
    }

    /** Il piano letto, o perché manca; {@code problem} vuoto se questo database non lo dà. */
    private record PlanRead(Optional<deer.client.db.advisor.QueryFacts> facts, String problem) {}

    /** Il comando che porta un'altra connessione nello schema dell'editor; {@code null} se non ne ha scelto uno. */
    private String schemaSql(DatabasePlugin plugin) {
        return tab.activeSchema().flatMap(plugin::setSchemaSql).orElse(null);
    }

    private CompletableFuture<PlanRead> facts(String sql) {
        DatabasePlugin plugin = plugin().orElse(null);
        ConnectionProfile profile = tab.profile().orElse(null);
        if (plugin == null || profile == null || plugin.admin().queryPlans().isEmpty()) {
            return CompletableFuture.completedFuture(new PlanRead(Optional.empty(), ""));
        }
        String schemaSql = schemaSql(plugin);
        return app.sessions().connect(profile).thenCompose(s -> deer.client.engine.QueryCheck.aside(s, schemaSql,
                c -> deer.client.db.advisor.QueryFacts.read(c, plugin, sql, false)))
                .thenApply(f -> new PlanRead(Optional.of(f), ""));
    }

    /** Chiede al database il piano di ogni proposta, senza eseguirla, e le mostra accanto all'originale. */
    private void verify(deer.client.sql.SqlStatement st, SqlEditorTab.Filled filled, SchemaContext context,
            String reply) {
        List<deer.client.ai.Proposal> all = ReplyParser.proposals(reply);
        ConnectionProfile profile = tab.profile().orElse(null);
        DatabasePlugin plugin = plugin().orElse(null);
        if (all.isEmpty() || profile == null || plugin == null) {
            Fx.info(I18n.t("ai.optimize.title"), I18n.t("ai.optimize.nothing"));
            return;
        }
        variants = QueryVariantsWindow.show(app, new QueryVariantsWindow.Query(profile, plugin, st.text(),
                filled.sql(), filled.fill(), schemaSql(plugin), context), all,
                (window, sql) -> showRewrite(st, window, sql), tab::openSql);
    }

    /** Una versione riscritta come differenza sull'istruzione: entra solo se l'utente la accetta. */
    private void showRewrite(deer.client.sql.SqlStatement st, QueryVariantsWindow window, String sql) {
        window.stage().close();
        optimizeDialog.stage().close();
        // «Apri tutte le proposte» può aver portato davanti un altro editor.
        if (tab.getTabPane() != null) {
            tab.getTabPane().getSelectionModel().select(tab);
        }
        show(new Failure(st.text(), st.start(), st.end(), ""), sameEnding(st.text(), sql),
                I18n.t("ai.optimize.heading"));
        if (code().getScene() != null && code().getScene().getWindow() instanceof javafx.stage.Stage main) {
            main.toFront();
            main.requestFocus();
        }
        code().requestFocus();
    }

    /** Tutte le proposte in un editor nuovo, ognuna col suo motivo come commento. Non si eseguono. */
    private void openProposals(String reply) {
        List<deer.client.ai.Proposal> all = ReplyParser.proposals(reply);
        if (all.isEmpty()) {
            Fx.info(I18n.t("ai.optimize.title"), I18n.t("ai.optimize.nothing"));
            return;
        }
        StringBuilder script = new StringBuilder();
        for (deer.client.ai.Proposal p : all) {
            StringBuilder reason = new StringBuilder();
            p.reason().lines().filter(l -> !l.isBlank()).forEach(l -> reason.append("-- ").append(l).append('\n'));
            script.append(reason).append(GeneratedSql.mark(p.sql(), AiSettings.describe(AiSettings.load(app))))
                    .append(p.sql().endsWith(";") || p.sql().endsWith("/") ? "\n\n" : ";\n\n");
        }
        tab.openSql(script.toString());
    }

    /** L'ultima finestra delle proposte verificate, per le prove. */
    public Optional<QueryVariantsWindow> variants() {
        return Optional.ofNullable(variants);
    }

    /** L'ultima finestra di «Ottimizza con l'AI», per le prove. */
    public Optional<AiRequestDialog> optimizeDialog() {
        return Optional.ofNullable(optimizeDialog);
    }

    /** Mostra la correzione come differenza sull'istruzione fallita. */
    private void propose(Failure f, String reply) {
        String fixed = ReplyParser.extractSql(reply);
        if (fixed.isBlank()) {
            Fx.error(I18n.t("ai.fix.title"), I18n.t("ai.emptyReply"));
            return;
        }
        show(f, fixed, I18n.t("ai.fix.heading"));
    }

    /** Una proposta al posto di un'istruzione: entra nel testo solo se l'utente la accetta. */
    private void show(Failure f, String fixed, String heading) {
        dismiss();
        AiSuggestion s = new AiSuggestion(code(), heading, "");
        suggestion = s;
        s.show(f.start());
        s.ready(f.sql(), fixed, () -> {
            int end = Math.min(f.end(), code().getLength());
            if (f.start() <= end && code().getText(f.start(), end).equals(f.sql())) {
                replaceCorrection(f.start(), end, fixed);
            } else {
                // Il testo è cambiato: la correzione entra al cursore, segnata.
                code().insertText(code().getCaretPosition(), "\n" + fixed + "\n");
            }
        });
    }

    private void replaceCorrection(int start, int end, String fixed) {
        String script = code().getText();
        int separator = end;
        while (separator < script.length() && Character.isWhitespace(script.charAt(separator))) {
            separator++;
        }
        // Il divisore lascia il terminatore fuori dall'intervallo dell'istruzione.
        if (separator < script.length() && script.charAt(separator) == ';' && fixed.endsWith(";")
                && new SqlLexer(flavor()).tokenize(fixed).getLast().type() == TokenType.SEMICOLON) {
            code().replaceText(start, separator + 1, fixed + script.substring(end, separator));
        } else {
            code().replaceText(start, end, fixed);
        }
    }

    /** Chiude la proposta aperta, se c'è. */
    public void dismiss() {
        if (suggestion != null && suggestion.isShowing()) {
            suggestion.reject();
        }
    }

    /** La proposta aperta o l'ultima, per le prove. */
    public Optional<AiSuggestion> suggestion() {
        return Optional.ofNullable(suggestion);
    }

    /** L'ultima finestra della correzione, per le prove. */
    public Optional<AiRequestDialog> fixDialog() {
        return Optional.ofNullable(fixDialog);
    }
}
