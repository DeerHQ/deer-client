package deer.client.app.ai;

import deer.client.ai.AiConfig;
import deer.client.ai.AiException;
import deer.client.ai.AiPrompt;
import deer.client.ai.AiProvider;
import deer.client.ai.AiProviders;
import deer.client.ai.PromptBuilder;
import deer.client.ai.ReplyParser;
import deer.client.ai.SchemaContext;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.notes.ObjectNotes;
import deer.client.app.ui.A11y;
import deer.client.app.ui.WholeButtons;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.MetadataService;
import deer.client.platform.CredentialException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.CheckBoxTreeItem;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.RadioButton;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.control.cell.CheckBoxTreeCell;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * L'assistente AI dell'editor SQL: genera una query da una richiesta in
 * linguaggio naturale, o spiega una query. Le regole (ADR 0009):
 *
 * <ul>
 *   <li>la query generata va nell'editor al cursore, segnata da un commento, e
 *       <strong>non si esegue mai da sola</strong>;</li>
 *   <li>l'utente sceglie quali tabelle descrivere e vede il testo esatto che
 *       parte;</li>
 *   <li>righe di dati solo con la casella apposita, spenta all'apertura e
 *       dopo ogni invio;</li>
 *   <li>la chiave sta nell'archivio del sistema e viaggia solo in
 *       un'intestazione HTTPS; le chiamate girano in background, hanno un
 *       tempo massimo e si annullano.</li>
 * </ul>
 */
public final class AiAssistantDialog {
    /** Le righe di esempio lette per tabella, col consenso. */
    private static final int SAMPLE_ROWS = PromptBuilder.MAX_SAMPLE_ROWS;
    /** Dopo quanto le note già lette si rileggono. */
    private static final Duration NOTES_AGE = Duration.ofSeconds(2);

    /** L'editor da cui si apre l'assistente. */
    public interface Target {
        /** La selezione o, senza selezione, l'istruzione sotto il cursore; vuota se non c'è. */
        String selectionOrStatement();

        /** Mette la query nell'editor come istruzione a sé, senza eseguirla. */
        void insertStatement(String query);
    }

    /** Una voce dell'albero: uno schema (o catalogo) da leggere, o una tabella letta. */
    private sealed interface Entry {}

    private record Group(String label, String catalog, String schema) implements Entry {
        @Override
        public String toString() {
            return label;
        }
    }

    private record Table(TableInfo info) implements Entry {
        @Override
        public String toString() {
            return info.table().name();
        }
    }

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final Target target;
    private final Stage stage = new Stage();
    private final RadioButton generateMode = new RadioButton(I18n.t("ai.generate"));
    private final RadioButton explainMode = new RadioButton(I18n.t("ai.explain"));
    private final TextArea input = A11y.name(new TextArea(), I18n.t("access.aiInput"));
    private final CheckBoxTreeItem<Entry> root = new CheckBoxTreeItem<>();
    private final TreeView<Entry> tree = A11y.name(new TreeView<>(root), I18n.t("access.aiSchemaTree"));
    private final CheckBox includeRows = new CheckBox(I18n.t("ai.includeRows"));
    private final TextArea preview = A11y.name(new TextArea(), I18n.t("access.aiPreview"));
    private final TextArea answer = A11y.name(new TextArea(), I18n.t("access.aiAnswer"));
    private final Label config = new Label();
    private final Label status = new Label();
    private final ProgressIndicator progress = new ProgressIndicator();
    private final Button send = new Button();
    private final Button cancel = new Button(I18n.t("ai.cancel"));
    private final Map<String, SchemaContext.Rows> samples = new LinkedHashMap<>();
    private final AtomicReference<CompletableFuture<String>> running = new AtomicReference<>();
    private final java.util.Set<TreeItem<Entry>> loaded = new java.util.HashSet<>();
    private int samplesLoading;
    /** Le note della connessione, lette in sottofondo; {@code null} finché non ci sono. */
    private ObjectNotes.Snapshot notes;
    private boolean readingNotes;
    private long notesRead;
    private AiPrompt prompt;
    private String requestText = "";
    private String sqlText = "";

    private AiAssistantDialog(AppContext app, ConnectionProfile profile, Target target) {
        this.app = app;
        this.profile = profile;
        this.plugin = profile == null ? null : app.plugins().byId(profile.driverId()).orElse(null);
        this.target = target;
    }

    /**
     * Apre l'assistente per un editor.
     *
     * @param profile la connessione dell'editor, o {@code null}: senza, non si mandano metadati
     * @param explain vero per aprirlo sulla spiegazione della query corrente
     */
    public static void show(AppContext app, ConnectionProfile profile, Target target, boolean explain) {
        if (deer.client.app.tools.AdminGuard.refuseAi()) {
            return;
        }
        AiAssistantDialog d = new AiAssistantDialog(app, profile, target);
        d.build(explain);
        d.loadRoots();
        d.readNotes();
        d.check();
    }

    private void build(boolean explain) {
        ToggleGroup modes = new ToggleGroup();
        generateMode.setToggleGroup(modes);
        explainMode.setToggleGroup(modes);
        (explain ? explainMode : generateMode).setSelected(true);
        sqlText = target.selectionOrStatement();
        input.setText(explain ? sqlText : requestText);
        input.setWrapText(true);
        input.setPrefRowCount(4);
        input.getStyleClass().add("mono");
        // Ognuna delle due azioni ha il suo testo: la richiesta o la query da spiegare.
        modes.selectedToggleProperty().addListener((o, a, b) -> {
            if (a == generateMode) {
                requestText = input.getText();
            } else if (a == explainMode) {
                sqlText = input.getText();
            }
            input.setText(b == generateMode ? requestText : sqlText);
            input.setPromptText(b == generateMode ? I18n.t("ai.requestPrompt") : I18n.t("ai.sqlPrompt"));
        });
        input.setPromptText(explain ? I18n.t("ai.sqlPrompt") : I18n.t("ai.requestPrompt"));
        modes.selectedToggleProperty().addListener((o, a, b) -> refresh());
        input.textProperty().addListener((o, a, b) -> refresh());

        tree.setShowRoot(false);
        // La casella di ogni riga porta il nome dell'oggetto, e Spazio la inverte sulla riga scelta.
        tree.setCellFactory(t -> {
            CheckBoxTreeCell<Entry> cell = new CheckBoxTreeCell<>();
            return A11y.checkCell(cell, cell::getText);
        });
        tree.addEventHandler(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.SPACE
                    && tree.getSelectionModel().getSelectedItem() instanceof CheckBoxTreeItem<Entry> item) {
                item.setSelected(!item.isSelected());
                e.consume();
            }
        });
        tree.setPrefWidth(240);
        root.setExpanded(true);
        Button none = new Button(I18n.t("ai.selectNone"));
        none.setOnAction(e -> uncheck(root));
        Label tablesTitle = new Label(I18n.t("ai.tables"));
        tablesTitle.setWrapText(true);
        VBox left = new VBox(6, tablesTitle, tree, none);
        VBox.setVgrow(tree, Priority.ALWAYS);
        left.setPadding(new Insets(0, 4, 0, 0));

        includeRows.setSelected(false);
        includeRows.setWrapText(true);
        includeRows.selectedProperty().addListener((o, a, b) -> {
            var hidden = deer.client.app.admin.ProtectedRead.refusal(profile);
            if (b && hidden.isPresent()) {
                includeRows.setSelected(false);
                deer.client.app.Fx.error(includeRows.getText(), hidden.get());
                return;
            }
            if (b) {
                loadSamples();
            }
            refresh();
        });
        preview.setEditable(false);
        preview.setWrapText(true);
        preview.getStyleClass().addAll("output", "mono");
        Label previewTitle = new Label(I18n.t("ai.preview"));
        progress.setVisible(false);
        progress.setPrefSize(18, 18);
        send.getStyleClass().add("accent");
        send.setOnAction(e -> send());
        cancel.setDisable(true);
        cancel.setOnAction(e -> cancelRequest());
        status.setWrapText(true);
        status.managedProperty().bind(status.textProperty().isNotEmpty());
        progress.managedProperty().bind(progress.visibleProperty());
        var actions = WholeButtons.row(progress, cancel, send);
        actions.setAlignment(Pos.CENTER_RIGHT);
        VBox center = new VBox(6, new HBox(12, generateMode, explainMode), input, includeRows, previewTitle,
                preview, status, actions);
        VBox.setVgrow(preview, Priority.ALWAYS);
        center.setPadding(new Insets(0, 4, 0, 4));

        answer.setEditable(false);
        answer.setWrapText(true);
        answer.setPromptText(I18n.t("ai.answerPrompt"));
        VBox right = new VBox(6, new Label(I18n.t("ai.answer")), answer);
        VBox.setVgrow(answer, Priority.ALWAYS);
        right.setPadding(new Insets(0, 0, 0, 4));

        SplitPane split = new SplitPane(left, center, right);
        split.setDividerPositions(0.24, 0.66);
        config.setWrapText(true);
        config.getStyleClass().add("muted");
        BorderPane content = new BorderPane(split);
        content.setTop(config);
        BorderPane.setMargin(config, new Insets(0, 0, 8, 0));
        content.setPadding(new Insets(10));
        content.getStyleClass().add("tool-window");

        Scene scene = new Scene(content, 1080, 620);
        if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("ai.title") + (profile == null ? "" : " · " + profile.name()));
        HelpContext.tag(stage, HelpTopic.AI_GENERATE);
        stage.setOnHidden(e -> cancelRequest());
        stage.show();
        checkConfig();
        refresh();
    }

    // ------------------------------------------------------------ configurazione

    /** Dice chiaramente se manca il provider o la chiave. */
    private boolean checkConfig() {
        if (deer.client.app.tools.AdminGuard.aiForbidden()) {
            config.setText(I18n.t("admin.aiForbidden"));
            return false;
        }
        AiConfig cfg = AiSettings.load(app);
        Optional<String> problem = AiSettings.problem(app);
        if (problem.isPresent()) {
            config.setText(problem.get());
            return false;
        }
        String where = profile == null ? I18n.t("ai.noConnection") : I18n.t("ai.connection", profile.name());
        config.setText(I18n.t("ai.configured", describe(cfg)) + " · " + where);
        return true;
    }

    /** Guarda in sottofondo se la chiave o il modello ci sono, e se la risposta cambia la mostra. */
    private void check() {
        Fx.onWhileAlive(AiSettings.check(app), this, (dialog, changed) -> {
            if (changed) {
                dialog.checkConfig();
            }
        }, (dialog, e) -> dialog.status.setText("✗ " + Fx.message(e)));
    }

    private static String describe(AiConfig cfg) {
        return AiSettings.describe(cfg);
    }

    // ------------------------------------------------------------------ tabelle

    private Optional<MetadataService> metadataNow(deer.client.engine.DatabaseSession s) {
        try {
            MetadataService md = s.metadata();
            md.setShowSystemObjects(app.settings().showSystemObjects());
            return Optional.of(md);
        } catch (DatabaseException e) {
            return Optional.empty();
        }
    }

    private CompletableFuture<MetadataService> metadata() {
        if (profile == null) {
            return CompletableFuture.failedFuture(new DatabaseException(I18n.t("ai.noConnection")));
        }
        return app.sessions().connect(profile).thenCompose(s -> metadataNow(s)
                .map(CompletableFuture::completedFuture)
                .orElseGet(() -> CompletableFuture.failedFuture(new DatabaseException(I18n.t("ai.noConnection")))));
    }

    private void loadRoots() {
        if (profile == null || plugin == null) {
            return;
        }
        Fx.on(metadata().thenCompose(md -> app.sessions().metadataCache(profile.id()).roots(md)), nodes -> {
            List<Group> groups = new ArrayList<>();
            for (MetaNode n : nodes) {
                if (n.kind() == MetaKind.SCHEMA && !plugin.isSystemSchema(n.name())) {
                    groups.add(new Group(n.name(), null, n.name()));
                }
            }
            if (groups.isEmpty() && plugin.usesCatalogs()) {
                for (MetaNode n : nodes) {
                    if (n.kind() == MetaKind.CATALOG && !plugin.isSystemSchema(n.name())) {
                        groups.add(new Group(n.name(), n.name(), null));
                    }
                }
            }
            if (groups.isEmpty()) {
                // Un database senza schemi: le tabelle direttamente sotto la radice.
                loadGroup(root, new Group("", null, null));
                return;
            }
            for (Group g : groups) {
                CheckBoxTreeItem<Entry> item = new CheckBoxTreeItem<>(g);
                item.getChildren().add(new CheckBoxTreeItem<>());
                item.expandedProperty().addListener((o, a, b) -> {
                    if (b) {
                        loadGroup(item, g);
                    }
                });
                item.selectedProperty().addListener((o, a, b) -> {
                    if (b) {
                        loadGroup(item, g);
                    }
                });
                root.getChildren().add(item);
            }
        }, e -> status.setText("✗ " + Fx.message(e)));
    }

    /** Legge le tabelle di uno schema la prima volta che serve. */
    private void loadGroup(CheckBoxTreeItem<Entry> item, Group g) {
        if (!loaded.add(item)) {
            return;
        }
        Fx.on(metadata().thenCompose(md -> md.schemaModel(g.catalog(), g.schema())), infos -> {
            List<TreeItem<Entry>> tables = new ArrayList<>();
            for (TableInfo info : infos) {
                CheckBoxTreeItem<Entry> t = new CheckBoxTreeItem<>(new Table(info));
                t.setSelected(item != root && item.isSelected());
                t.selectedProperty().addListener((o, a, b) -> {
                    if (b && includeRows.isSelected()) {
                        loadSamples();
                    }
                    refresh();
                });
                tables.add(t);
            }
            item.getChildren().setAll(tables);
            refresh();
        }, e -> {
            loaded.remove(item);
            status.setText("✗ " + Fx.message(e));
        });
    }

    private static void uncheck(TreeItem<Entry> item) {
        if (item instanceof CheckBoxTreeItem<Entry> c) {
            c.setSelected(false);
            c.setIndeterminate(false);
        }
        item.getChildren().forEach(AiAssistantDialog::uncheck);
    }

    /** Le tabelle spuntate, nell'ordine dell'albero. */
    private List<TableInfo> selectedTables() {
        List<TableInfo> out = new ArrayList<>();
        collect(root, out);
        return out;
    }

    private static void collect(TreeItem<Entry> item, List<TableInfo> out) {
        if (item.getValue() instanceof Table t && item instanceof CheckBoxTreeItem<Entry> c && c.isSelected()) {
            out.add(t.info());
        }
        item.getChildren().forEach(child -> collect(child, out));
    }

    /** Legge, col consenso, alcune righe delle tabelle spuntate che non ha ancora. */
    private void loadSamples() {
        for (TableInfo info : selectedTables()) {
            String key = SchemaContexts.table(info).qualifiedName();
            if (samples.containsKey(key) || info.table().kind() != MetaKind.TABLE
                    && info.table().kind() != MetaKind.VIEW) {
                continue;
            }
            samples.put(key, new SchemaContext.Rows(List.of(), List.of()));
            samplesLoading++;
            if (deer.client.app.admin.ProtectedRead.active(profile)) {
                continue;
            }
            String sql = plugin.previewQuery(info.table(), SAMPLE_ROWS);
            Fx.on(metadata().thenCompose(md -> md.query(sql, SAMPLE_ROWS)), rows -> {
                samplesLoading--;
                samples.put(key, SchemaContexts.rows(deer.client.app.privacy.Masking.textRows(profile,
                        info.table().name(), rows)));
                refresh();
            }, e -> {
                samplesLoading--;
                samples.remove(key);
                status.setText("✗ " + Fx.message(e));
                refresh();
            });
        }
        refresh();
    }

    // ------------------------------------------------------------- anteprima

    /**
     * Rilegge le note in sottofondo, se non lo si è appena fatto: possono
     * cambiare mentre la finestra è aperta. Se sono altre, l'anteprima si rifà.
     */
    private void readNotes() {
        if (readingNotes || notes != null && System.nanoTime() - notesRead < NOTES_AGE.toNanos()) {
            return;
        }
        readingNotes = true;
        Fx.onWhileAlive(SchemaContexts.notes(app, profile), this, AiAssistantDialog::notesArrived, (dialog, e) -> {
            dialog.status.setText("✗ " + Fx.message(e));
            dialog.notesArrived(ObjectNotes.Snapshot.NONE);
        });
    }

    private void notesArrived(ObjectNotes.Snapshot now) {
        ObjectNotes.Snapshot before = notes;
        notes = now;
        notesRead = System.nanoTime();
        readingNotes = false;
        if (before == null || !before.same(now)) {
            refresh();
        }
    }

    /** Ricostruisce il prompt e l'anteprima: quello che si vede è quello che parte. */
    private void refresh() {
        List<TableInfo> chosen = selectedTables();
        if (!chosen.isEmpty()) {
            readNotes();
        }
        // Senza le note il contesto non è quello che l'utente si aspetta: finché mancano non si manda.
        boolean waiting = !chosen.isEmpty() && notes == null;
        ObjectNotes.Snapshot known = notes == null ? ObjectNotes.Snapshot.NONE : notes;
        List<SchemaContext.Table> tables = chosen.stream().map(i -> SchemaContexts.table(profile, i, known)).toList();
        String dialect = plugin == null ? "SQL" : PluginNames.dialect(plugin);
        boolean rows = includeRows.isSelected();
        SchemaContext context = new SchemaContext(dialect, tables, rows ? Map.copyOf(samples) : Map.of(), rows);
        PromptBuilder builder = AiCalls.builder();
        String text = input.getText() == null ? "" : input.getText();
        prompt = generateMode.isSelected() ? builder.generate(context, text) : builder.explain(context, text);
        preview.setText(PreviewLines.wrapped(prompt.preview()));
        send.setText(generateMode.isSelected() ? I18n.t("ai.generate") : I18n.t("ai.explain"));
        boolean busy = running.get() != null;
        send.setDisable(busy || text.isBlank() || samplesLoading > 0 || waiting);
        if (!busy && samplesLoading > 0) {
            status.setText(I18n.t("ai.loadingRows"));
        } else if (!busy && waiting) {
            status.setText(I18n.t("ai.loadingNotes"));
        } else if (List.of(I18n.t("ai.loadingRows"), I18n.t("ai.loadingNotes")).contains(status.getText())) {
            status.setText("");
        }
    }

    // ------------------------------------------------------------------ invio

    private void send() {
        if (running.get() != null || prompt == null) {
            return;
        }
        if (!checkConfig()) {
            Fx.error(I18n.t("ai.title"), config.getText());
            return;
        }
        AiConfig cfg = AiSettings.load(app);
        AiPrompt sent = prompt;
        boolean generating = generateMode.isSelected();
        AtomicReference<CompletableFuture<String>> inner = new AtomicReference<>();
        AtomicReference<String> source = new AtomicReference<>(describe(cfg));
        // La chiave si legge fuori dal thread dell'interfaccia e si chiude appena la richiesta finisce.
        CompletableFuture<String> request = CompletableFuture.supplyAsync(() -> {
            try {
                return AiSettings.key(app, cfg);
            } catch (CredentialException e) {
                throw new CompletionException(new AiException(I18n.t("ai.keyUnreadable")));
            }
        }, app.background()).thenComposeAsync(key -> {
            // Creare il provider può accendere il modello sul computer: mai sul thread JavaFX.
            AiProvider provider;
            try {
                provider = AiProviders.create(cfg, key.orElse(null));
            } catch (AiException e) {
                key.ifPresent(Secret::close);
                return CompletableFuture.failedFuture(e);
            }
            source.set(provider.describe());
            CompletableFuture<String> f = provider.send(sent);
            inner.set(f);
            return f.whenComplete((r, e) -> key.ifPresent(Secret::close));
        }, app.background());
        CompletableFuture<String> tracked = new CompletableFuture<>();
        request.whenComplete((r, e) -> {
            if (e != null) {
                tracked.completeExceptionally(e);
            } else {
                tracked.complete(r);
            }
        });
        tracked.whenComplete((r, e) -> {
            if (tracked.isCancelled()) {
                request.cancel(true);
                CompletableFuture<String> f = inner.get();
                if (f != null) {
                    f.cancel(true);
                }
            }
        });
        running.set(tracked);
        app.tasks().track(I18n.t("ai.task"), tracked);
        // Il consenso alle righe vale per una richiesta sola.
        includeRows.setSelected(false);
        samples.clear();
        progress.setVisible(true);
        cancel.setDisable(false);
        status.setText(I18n.t("ai.sending"));
        refresh();
        Fx.on(tracked, reply -> {
            finished();
            if (generating) {
                String sql = ReplyParser.extractSql(reply);
                if (sql.isBlank()) {
                    status.setText("✗ " + I18n.t("ai.emptyReply"));
                    return;
                }
                target.insertStatement(GeneratedSql.mark(sql, source.get()));
                answer.setText(sql);
                status.setText("✓ " + I18n.t("ai.inserted"));
            } else {
                answer.setText(ReplyParser.explanation(reply));
                status.setText("✓ " + I18n.t("ai.explained"));
            }
        }, e -> {
            finished();
            status.setText(e instanceof CancellationException ? I18n.t("ai.cancelled") : "✗ " + Fx.message(e));
        });
    }

    private void finished() {
        running.set(null);
        progress.setVisible(false);
        cancel.setDisable(true);
        refresh();
    }

    private void cancelRequest() {
        CompletableFuture<String> f = running.get();
        if (f != null) {
            f.cancel(true);
        }
    }
}
