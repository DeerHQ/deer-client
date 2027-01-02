package deer.client.app.admin;

import javafx.scene.control.CheckBox;
import deer.client.app.FxPeriodic;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.tools.AdminGuard;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.core.ExplainedArgumentException;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ServerPanel;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.InstanceViews;
import deer.client.db.admin.ServerView;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ToolArea;
import deer.client.db.admin.ToolText;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import deer.client.engine.TextRows;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.TextArea;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * La finestra «Istanza»: repliche, redo, archivio, file di controllo, area di
 * recupero e database collegabili, quello che il plugin sa leggere. Le azioni
 * restano spente finché non si attivano nella connessione, in sola lettura e
 * quando la policy le vieta.
 */
public final class InstanceWindow {
    /** La proprietà del profilo che attiva le azioni amministrative per quella connessione. */
    public static final String ACTIONS_PROPERTY = "deer.adminActions";

    private static InstanceWindow last;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final AdminDialect admin;
    private final Consumer<String> openInEditor;
    private final TabPane tabs = new TabPane();
    private final List<ViewTab> views = new ArrayList<>();
    private final List<Runnable> closing = new ArrayList<>();
    private Stage stage;
    private ServerPanel panel;
    private ToolArea area;

    private InstanceWindow(AppContext app, ConnectionProfile profile, AdminDialect admin,
            Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.admin = admin;
        this.openInEditor = openInEditor;
    }

    /** Apre la finestra, o porta avanti quella già aperta per la connessione. */
    public static InstanceWindow show(AppContext app, ConnectionProfile profile, AdminDialect admin,
            Consumer<String> openInEditor) {
        return show(app, profile, admin, openInEditor, (ServerPanel) null);
    }

    /** Come sopra, per un pannello del plugin; {@code null} è l'istanza. */
    public static InstanceWindow show(AppContext app, ConnectionProfile profile, AdminDialect admin,
            Consumer<String> openInEditor, ServerPanel panel) {
        String key = panel == null ? "" : panel.id();
        InstanceWindow already = OpenWindows.find(InstanceWindow.class, profile, key).orElse(null);
        if (already != null) {
            return already;
        }
        InstanceWindow w = new InstanceWindow(app, profile, admin, openInEditor);
        w.panel = panel;
        w.build();
        OpenWindows.opened(w.stage, w, profile, key);
        last = w;
        return w;
    }

    /** La finestra di un'area di strumenti, una per area e connessione. */
    public static InstanceWindow show(AppContext app, ConnectionProfile profile, AdminDialect admin,
            Consumer<String> openInEditor, ToolArea area) {
        InstanceWindow already = OpenWindows.find(InstanceWindow.class, profile, area.id()).orElse(null);
        if (already != null) {
            return already;
        }
        InstanceWindow w = new InstanceWindow(app, profile, admin, openInEditor);
        w.area = area;
        w.build();
        HelpContext.tag(w.stage, HelpTopic.SERVER_TOOLS);
        OpenWindows.opened(w.stage, w, profile, area.id());
        last = w;
        return w;
    }

    /** L'ultima finestra aperta, per le prove. */
    public static InstanceWindow last() {
        return last;
    }

    public Stage stage() {
        return stage;
    }

    /** Porta davanti la scheda della vista. */
    public void select(String viewId) {
        for (int i = 0; i < views.size(); i++) {
            if (views.get(i).view.id().equals(viewId)) {
                tabs.getSelectionModel().select(i);
            }
        }
        stage.toFront();
    }

    /** Perché le azioni sono spente, o {@code null} se sono attive. */
    static String offReason(ConnectionProfile profile) {
        if (AdminGuard.policy().forbidAdminActions()) {
            return I18n.t("instance.off.policy");
        }
        if (profile.readOnly()) {
            return I18n.t("objects.readOnlyConnection");
        }
        return Boolean.parseBoolean(profile.properties().get(ACTIONS_PROPERTY)) ? null
                : I18n.t("instance.off.notEnabled");
    }

    private void build() {
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        for (ServerView v : panel == null ? area == null ? admin.instanceViews() : panel.views() : area.views()) {
            ViewTab vt = new ViewTab(v);
            views.add(vt);
            tabs.getTabs().add(new Tab(ExplanationTexts.text(v.title()), vt.root));
        }
        tabs.getSelectionModel().selectedItemProperty().addListener((o, a, t) -> loadTab(t));
        VBox root = new VBox(tabs);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        if (area != null && !area.plans().isEmpty()) {
            FlowPane plans = new FlowPane(8, 6);
            plans.setPadding(new Insets(8, 10, 0, 10));
            for (var plan : area.plans()) {
                Button b = new Button(ExplanationTexts.text(plan.title()) + "…");
                b.setOnAction(e -> ServerProcedureWindow.show(app, profile, plan, openInEditor));
                plans.getChildren().add(b);
            }
            root.getChildren().add(0, plans);
        }
        String title = panel != null ? I18n.t("panel.window.title", ExplanationTexts.text(panel.title()), profile.name())
                : area != null ? ExplanationTexts.text(area.title()) + " · " + profile.name()
                : I18n.t("instance.window.title", profile.name());
        stage = AdminWindows.open(title, root, 1080, 640);
        stage.addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN, e -> closing.forEach(Runnable::run));
        loadTab(tabs.getSelectionModel().getSelectedItem());
    }

    private void loadTab(Tab t) {
        if (t != null) {
            views.stream().filter(v -> v.root == t.getContent()).findFirst().ifPresent(ViewTab::load);
        }
    }

    /** Le righe della vista, rilette; per le prove. */
    public CompletableFuture<TextRows> loadView(String id) {
        return views.stream().filter(v -> v.view.id().equals(id)).findFirst().map(ViewTab::load)
                .orElse(CompletableFuture.failedFuture(new IllegalArgumentException(id)));
    }

    /** Il testo degli avvisi di una vista; per le prove. */
    public String warningsText(String id) {
        return views.stream().filter(v -> v.view.id().equals(id)).findFirst().map(v -> v.warnings.getText())
                .orElse("");
    }

    private static Map<String, String> row(TableView<List<String>> table, List<String> columns) {
        List<String> values = table.getSelectionModel().getSelectedItem();
        return values == null ? null : InstanceViews.row(columns, values);
    }

    /** Uno script da lanciare fuori: si compila, si legge con le sue conseguenze e solo dopo si apre. */
    private void script(InstanceAction action, GridPane form, Supplier<List<AdminStatement>> statements) {
        Label note = new Label(ExplanationTexts.text(action.note()));
        note.setWrapText(true);
        TextArea text = new TextArea();
        text.setEditable(false);
        text.setPrefRowCount(16);
        A11y.name(text, ExplanationTexts.text(action.label()));
        Label problem = new Label();
        problem.setWrapText(true);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(stage);
        dialog.setTitle(ExplanationTexts.text(action.label()));
        dialog.setResizable(true);
        ButtonType open = new ButtonType(I18n.t("object.openInEditor"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(open, ButtonType.CANCEL);
        VBox content = new VBox(8, note, form, text, problem);
        RmanScriptExtras rman = new RmanScriptExtras(app, profile);
        rman.install(dialog, content);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().setPrefWidth(720);
        Runnable compute = () -> {
            String out = "";
            String why = "";
            try {
                out = String.join("\n", statements.get().stream().map(AdminStatement::sql).toList());
            } catch (ExplainedArgumentException e) {
                why = ExplanationTexts.text(e.explanation());
            }
            text.setText(out);
            problem.setText(why);
            dialog.getDialogPane().lookupButton(open).setDisable(out.isEmpty());
            rman.update(dialog, out);
        };
        form.getChildren().stream().filter(n -> n instanceof TextInputControl)
                .forEach(n -> ((TextInputControl) n).textProperty().addListener((o, a, b) -> compute.run()));
        compute.run();
        dialog.setOnHidden(e -> {
            if (dialog.getResult() == open && openInEditor != null) {
                openInEditor.accept(text.getText() + "\n");
            }
            rman.closed(dialog, text.getText());
        });
        dialog.show();
    }

    private final class ViewTab {
        final ServerView view;
        final VBox root = new VBox(8);
        final TableView<List<String>> table = new TableView<>();
        final Label warnings = new Label();
        private final VBox chart = new VBox();
        final Label status = new Label();
        final Label why = new Label();
        private final TimelinePane timeline = new TimelinePane();
        private final List<Runnable> enablers = new ArrayList<>();
        private List<String> columns = List.of();

        ViewTab(ServerView view) {
            this.view = view;
            A11y.name(table, ExplanationTexts.text(view.title()));
            table.setPlaceholder(new Label(I18n.t("admin.view.empty")));
            Button refresh = new Button(I18n.t("tools.refresh"));
            refresh.setOnAction(e -> load());
            CheckBox auto = new CheckBox(I18n.t("instance.auto"));
            FxPeriodic timer = new FxPeriodic(java.time.Duration.ofSeconds(10), () -> {
                // Solo la scheda in vista, e solo a finestra aperta.
                if (stage != null && stage.isShowing() && root.getScene() != null) {
                    load();
                }
            });
            auto.selectedProperty().addListener((o, was, on) -> {
                if (on) {
                    timer.play();
                } else {
                    timer.stop();
                }
            });
            root.sceneProperty().addListener((o, was, scene) -> {
                if (scene == null) {
                    auto.setSelected(false);
                }
            });
            closing.add(() -> auto.setSelected(false));
            FlowPane bar = new FlowPane(8, 6, refresh, auto);
            String off = offReason(profile);
            if (view.id().equals("ft.tables") && admin.fileStore().isPresent()) {
                Button browse = new Button(I18n.t("filestore.browse"));
                enablers.add(() -> browse.setDisable(row(table, columns) == null));
                browse.setOnAction(e -> {
                    Map<String, String> row = row(table, columns);
                    FileStoreWindow.show(app, profile, admin.fileStore().get(), row.get("SCHEMA_NAME"),
                            row.get("TABLE_NAME"));
                });
                bar.getChildren().add(browse);
            }
            if (view.id().equals("code.assemblies") && admin.assemblyStore().isPresent()) {
                var store = admin.assemblyStore().get();
                Button register = new Button(I18n.t("assembly.register"));
                Button update = new Button(I18n.t("assembly.update"));
                Button export = new Button(I18n.t("assembly.export"));
                register.setDisable(off != null);
                enablers.add(() -> {
                    update.setDisable(off != null || row(table, columns) == null);
                    export.setDisable(row(table, columns) == null);
                });
                register.setOnAction(e -> AssemblyActions.register(app, profile, store, null, stage, openInEditor,
                        this::load));
                update.setOnAction(e -> AssemblyActions.register(app, profile, store,
                        row(table, columns).get("ASSEMBLY_NAME"), stage, openInEditor, this::load));
                export.setOnAction(e -> AssemblyActions.export(app, profile, store,
                        row(table, columns).get("ASSEMBLY_NAME"), stage));
                bar.getChildren().addAll(register, update, export);
            }
            if (view.id().equals("pbm.policies") && admin.policyStore().isPresent()) {
                Button evaluate = new Button(I18n.t("policy.evaluate"));
                evaluate.setOnAction(e -> PolicyWindow.show(app, profile, admin.policyStore().get()));
                bar.getChildren().add(evaluate);
            }
            List<InstanceAction> actions = admin.instanceActions(view.id());
            for (InstanceAction a : actions) {
                Button b = new Button(ExplanationTexts.text(a.label()));
                Runnable enable = () -> {
                    Map<String, String> row = row(table, columns);
                    b.setDisable(off != null && !a.script() || a.needsRow() && (row == null || a.refusal().apply(row).isPresent()));
                };
                enablers.add(enable);
                b.setOnAction(e -> run(a));
                bar.getChildren().add(b);
            }
            if (!admin.upgradeChecks(view.id()).isEmpty()) {
                bar.getChildren().addAll(UpgradeTools.buttons(app, profile, stage,
                        () -> table.getItems().stream().map(r -> List.copyOf(r)).toList()));
            }
            admin.programUpload().filter(u -> u.viewId().equals(view.id()))
                    .ifPresent(u -> bar.getChildren().add(ProgramUploadAction.button(app, profile, u, this::load)));
            table.getSelectionModel().selectedItemProperty().addListener((o, x, n) -> {
                enablers.forEach(Runnable::run);
                // Perché un'azione è spenta per la riga scelta, scritto e non solo in grigio.
                Map<String, String> row = row(table, columns);
                why.setText(off != null ? off : row == null ? "" : String.join("\n", actions.stream()
                        .filter(InstanceAction::needsRow)
                        .flatMap(a -> a.refusal().apply(row).stream().map(r -> ExplanationTexts.text(a.label()) + ": "
                                + ExplanationTexts.text(r))).toList()));
            });
            why.setText(off != null && !actions.isEmpty() ? off : "");
            why.setWrapText(true);
            why.getStyleClass().add("muted");
            warnings.setWrapText(true);
            warnings.setStyle("-fx-text-fill: -dc-red;");
            status.setWrapText(true);
            status.getStyleClass().add("muted");
            enablers.forEach(Runnable::run);
            root.getChildren().addAll(bar, warnings, timeline, chart, table, why, status);
            VBox.setVgrow(table, Priority.ALWAYS);
            root.setPadding(new Insets(10));
        }

        private CompletableFuture<TextRows> query(String sql) {
            return app.sessions().connect(profile).thenCompose(s -> {
                try {
                    return s.metadata().query(sql, 5000);
                } catch (deer.client.db.DatabaseException e) {
                    return CompletableFuture.failedFuture(e);
                }
            });
        }

        /** Una connessione nuova subito dopo: se non entra più, si propone il comando dalla connessione aperta. */
        private void probe(String title, String undo) {
            Fx.on(app.sessions().connectTask(profile), session -> {
                app.sessions().releaseTask(session);
                Fx.info(title, I18n.t("instance.probe.ok"));
            }, e -> {
                // Dalla connessione già aperta: una nuova, come quella delle azioni, non entrerebbe.
                if (Fx.confirm(title, I18n.t("instance.probe.failed", Fx.message(e)) + "\n\n" + undo)) {
                    Fx.on(app.sessions().connect(profile).thenCompose(session -> session.execute(undo,
                            deer.client.engine.ExecutionOptions.DEFAULT.confirm())), done -> {
                                Fx.info(title, I18n.t("instance.probe.rescued"));
                                load();
                            }, failure -> Fx.error(title, failure));
                }
            });
        }

        CompletableFuture<TextRows> load() {
            var checks = admin.upgradeChecks(view.id());
            CompletableFuture<TextRows> f = !checks.isEmpty() ? UpgradeTools.read(app, profile, checks)
                    : query(view.sql());
            String help = view.help().message().isEmpty() ? "" : "\n" + ExplanationTexts.text(view.help());
            Fx.on(f, rows -> {
                columns = rows.columns();
                List<Map<String, String>> maps = rows.rows().stream().map(r -> InstanceViews.row(columns, r)).toList();
                if (view.id().equals(InstanceViews.SWITCHES)) {
                    fillGrid(maps);
                } else {
                    AdminWindow.fill(table, rows);
                    AdviceChart.of(columns, rows.rows()).ifPresentOrElse(node -> chart.getChildren().setAll(node),
                            () -> chart.getChildren().clear());
                }
                timeline.show(maps);
                warnings.setText(String.join("\n", admin.instanceWarnings(view.id(), maps).stream()
                        .map((Explanation w) -> ExplanationTexts.text(w)).toList()));
                enablers.forEach(Runnable::run);
                status.setText(I18n.t("admin.view.count", table.getItems().size()) + help);
            }, e -> {
                // Senza righe nuove le vecchie non valgono più: le azioni non devono poggiarci.
                table.getItems().clear();
                chart.getChildren().clear();
                warnings.setText("");
                status.setText(Fx.message(e) + help);
            });
            return f;
        }

        private void fillGrid(List<Map<String, String>> rows) {
            table.getColumns().clear();
            List<String> titles = new ArrayList<>(List.of(I18n.t("instance.grid.day"), I18n.t("instance.grid.total")));
            for (int h = 0; h < 24; h++) {
                titles.add(String.format("%02d", h));
            }
            for (int i = 0; i < titles.size(); i++) {
                int index = i;
                TableColumn<List<String>, String> c = new TableColumn<>(titles.get(i));
                c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().get(index)));
                c.setPrefWidth(i == 0 ? 100 : i == 1 ? 60 : 34);
                table.getColumns().add(c);
            }
            table.getItems().setAll(InstanceViews.grid(rows));
        }

        private void run(InstanceAction action) {
            Map<String, String> row = action.needsRow() ? row(table, columns) : Map.of();
            if (row == null || offReason(profile) != null && !action.script()) {
                return;
            }
            GridPane form = new GridPane();
            form.setHgap(8);
            form.setVgap(6);
            List<TextInputControl> inputs = new ArrayList<>();
            for (InstanceAction.Field field : action.fields()) {
                TextInputControl input = field.secret() ? new PasswordField() : new TextField();
                String label = ExplanationTexts.text(field.label());
                A11y.name(input, label);
                form.addRow(inputs.size(), new Label(label), input);
                GridPane.setHgrow(input, Priority.ALWAYS);
                inputs.add(input);
            }
            TextField typed = new TextField();
            String expected = action.typeToConfirm() == null ? null : row.get(action.typeToConfirm());
            if (expected != null) {
                String label = I18n.t("instance.typeName", expected);
                A11y.name(typed, label);
                form.addRow(inputs.size(), new Label(label), typed);
            }
            List<javafx.beans.Observable> dependencies = new ArrayList<>();
            inputs.forEach(i -> dependencies.add(i.textProperty()));
            dependencies.add(typed.textProperty());
            String title = ExplanationTexts.text(action.label());
            if (action.id().startsWith("app.")) {
                String first = action.statements().apply(row, List.of()).getFirst().sql();
                if (action.id().equals("app.source")) {
                    UpgradeTools.source(app, profile, first, Integer.parseInt(row.get("LINE")), openInEditor, stage);
                } else if (action.id().equals("app.rest")) {
                    RestTryWindow.show(app, profile, first);
                } else {
                    ExportSave.choose(app, profile, stage, first);
                }
                return;
            }
            if (action.script()) {
                script(action, form, () -> action.statements().apply(row,
                        inputs.stream().map(TextInputControl::getText).toList()));
                return;
            }
            Consumer<String> confirm = header -> AdminRunDialog.show(app, profile,
                    new AdminRunDialog.Request(title, header, form, () -> {
                        if (expected != null && !expected.equals(typed.getText())) {
                            throw new IllegalArgumentException(I18n.t("instance.typeName", expected));
                        }
                        for (int i = 0; i < inputs.size(); i++) {
                            InstanceAction.Field field = action.fields().get(i);
                            if (!field.optional() && inputs.get(i).getText().isBlank()) {
                                throw new IllegalArgumentException(ExplanationTexts.text(ToolText.REQUIRED.text())
                                        + " " + ExplanationTexts.text(field.label()));
                            }
                        }
                        return action.statements().apply(row, inputs.stream().map(TextInputControl::getText).toList());
                    }, dependencies, new AdminRunDialog.Extras(() -> "", () -> true, null, false,
                            () -> probeRule(action, row, inputs.stream().map(TextInputControl::getText).toList()))),
                    openInEditor, () -> {
                        inputs.forEach(i -> {
                            if (i instanceof PasswordField) {
                                i.clear();
                            }
                        });
                        load();
                        if (action.probeUndo() != null) {
                            probe(title, action.probeUndo().apply(row,
                                    inputs.stream().map(TextInputControl::getText).toList()));
                        }
                    });
            withAffected(action, row, affected -> {
                String note = ExplanationTexts.text(action.note()) + affected;
                if (action.impact() == null) {
                    confirm.accept(note);
                    return;
                }
                // Ciò che l'azione tocca si dice prima: quante righe e quali.
                Fx.on(query(action.impact().apply(row)), rows -> confirm.accept(note + "\n"
                        + I18n.t("instance.affected", rows.rows().size()) + rows.rows().stream().limit(20)
                                .map(r -> "\n" + String.join(" · ", r.stream().map(String::valueOf).toList()))
                                .reduce("", String::concat)),
                        e -> confirm.accept(note + "\n" + Fx.message(e)));
            });
        }

        /** L'avviso «blocca tutti» di una regola sulle righe, vuoto per le altre azioni. */
        private CompletableFuture<String> probeRule(InstanceAction action, Map<String, String> row,
                List<String> values) {
            var probe = admin.ruleProbe(action.id(), row, values).orElse(null);
            if (probe == null) {
                return CompletableFuture.completedFuture("");
            }
            return app.sessions().connect(profile)
                    .thenComposeAsync(s -> s.readAside(c -> deer.client.engine.RuleProbeRun.blocksAll(c, probe, 15)))
                    .thenApply(blocks -> blocks ? I18n.t("rls.blocksAll") : "")
                    // Senza esito si dice, e la conferma resta all'utente.
                    .exceptionally(e -> I18n.t("rls.unchecked", Fx.message(e)));
        }

        /** Chiama {@code open} con l'elenco di ciò che si perde, letto prima; vuoto se l'azione non ne ha. */
        private void withAffected(InstanceAction action, Map<String, String> row, Consumer<String> open) {
            String sql = admin.affectedQuery(action.id(), row).orElse(null);
            if (sql == null) {
                open.accept("");
                return;
            }
            var read = app.sessions().connect(profile).thenComposeAsync(s -> {
                try {
                    return s.metadata().query(sql, 40);
                } catch (deer.client.db.DatabaseException e) {
                    return CompletableFuture.failedFuture(e);
                }
            });
            Fx.on(read, rows -> open.accept(rows.rows().isEmpty() ? "" : "\n" + String.join("\n",
                    rows.rows().stream().map(r -> String.valueOf(r.get(0))).toList())),
                    e -> open.accept("\n" + Fx.message(e)));
        }
    }
}
