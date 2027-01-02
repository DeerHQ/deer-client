package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.PlanStore;
import deer.client.db.admin.ServerPlan;
import deer.client.engine.TextRows;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * I piani conservati dal server ({@link PlanStore}): piani noti e fissati con
 * la loro nota, suggerimenti, guide di piano, raccomandazioni e correzione
 * automatica. Aprire la scheda legge soltanto; ogni modifica passa da
 * {@link AdminRunDialog}.
 */
public final class ServerPlansPane extends VBox {
    /** Un piano con la sua nota, se ne ha una. */
    private record Row(ServerPlan plan, PlanNotes.Note note) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final PlanStore store;
    private final Consumer<String> openInEditor;
    private final PlanNotes notes;
    private final TabPane tabs = new TabPane();
    private final TableView<Row> plans = A11y.name(new TableView<>(), I18n.t("plans.tab.plans"));
    private final TextField search = A11y.name(new TextField(), I18n.t("plans.search"));
    private final CheckBox forcedOnly = new CheckBox(I18n.t("plans.forcedOnly"));
    private final TableView<List<String>> hints = table("plans.tab.hints");
    private final TableView<List<String>> guides = table("plans.tab.guides");
    private final TableView<List<String>> advice = table("plans.tab.advice");
    private final Label status = new Label();
    private final Label automatic = new Label();
    private final BaselineTabs baselines;

    public ServerPlansPane(AppContext app, ConnectionProfile profile, PlanStore store, Consumer<String> openInEditor) {
        super(8);
        this.app = app;
        this.profile = profile;
        this.store = store;
        this.openInEditor = openInEditor;
        this.notes = new PlanNotes(app.platform().directories().data());
        this.baselines = store.baselines()
                .map(b -> new BaselineTabs(app, profile, b, openInEditor, status)).orElse(null);
        setPadding(new Insets(10));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        if (baselines == null) {
            tabs.getTabs().addAll(plansTab(), hintsTab(), guidesTab(), adviceTab());
        } else {
            tabs.getTabs().addAll(plansTab(), baselines.cursorsTab(), baselines.outlinesTab(),
                    baselines.advisorsTab());
        }
        tabs.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> load());
        status.setWrapText(true);
        status.getStyleClass().add("muted");
        Label help = new Label(ExplanationTexts.text(store.help()));
        help.setWrapText(true);
        help.getStyleClass().add("muted");
        getChildren().addAll(tabs, status, help);
        VBox.setVgrow(tabs, Priority.ALWAYS);
    }

    // ------------------------------------------------------------------ piani

    private Tab plansTab() {
        search.setPromptText(I18n.t("plans.search"));
        search.setOnAction(e -> load());
        forcedOnly.setOnAction(e -> load());
        column("plans.queryId", 70, r -> r.plan().queryId());
        column("plans.planId", 70, r -> r.plan().planId());
        column("plans.state", 150, r -> state(r.plan()));
        column("plans.lastRun", 160, r -> r.plan().lastRun());
        column("plans.executions", 90, r -> r.plan().executions());
        column("plans.duration", 100, r -> r.plan().durationMs());
        column("plans.cpu", 100, r -> r.plan().cpuMs());
        column("plans.reads", 100, r -> r.plan().reads());
        column("plans.note", 220, r -> noteText(r.note()));
        column("plans.query", 360, r -> SlowQueriesPane.preview(r.plan().query()));
        plans.setPlaceholder(new Label(I18n.t("plans.empty")));

        Button force = writing("plans.force", () -> selected(plans, r -> force(r.plan())));
        Button unforce = writing("plans.unforce", () -> selected(plans, r -> unforce(r.plan())));
        Button verify = button("plans.verify", () -> selected(plans, r -> verify(r.plan())));
        Button note = button("plans.note.edit", () -> selected(plans, r -> editNote(r.plan(), r.note())));
        Button hint = writing("plans.hint.set", () -> selected(plans, r -> setHint(r.plan().queryId())));
        Button open = button("object.openInEditor", () -> selected(plans, r -> openInEditor.accept(
                r.plan().query() + "\n")));
        FlowPane bar = new FlowPane(8, 8, button("tools.refresh", this::load), search, forcedOnly, force, unforce,
                verify, note, open);
        if (baselines == null) {
            bar.getChildren().add(hint);
        } else {
            bar.getChildren().addAll(baselines.planButtons(action -> selected(plans,
                    r -> action.accept(List.of(r.plan().queryId(), r.plan().planId()))), this::load));
        }
        return tab("plans.tab.plans", bar, plans);
    }

    private static String state(ServerPlan p) {
        if (!p.failure().isEmpty()) {
            return I18n.t("plans.state.failing", p.failure());
        }
        return p.forced() ? I18n.t("plans.state.forced", p.origin()) : "";
    }

    private static String noteText(PlanNotes.Note note) {
        if (note == null) {
            return "";
        }
        String date = note.review() == null ? "" : note.review().toString();
        return (note.due(LocalDate.now()) ? I18n.t("plans.note.due", date) : date) + " "
                + note.reason().replaceAll("\\s+", " ");
    }

    private void force(ServerPlan p) {
        run("plans.run.force", store.force(p.queryId(), p.planId()), () -> {
            load();
            editNote(p, null);
        });
    }

    private void unforce(ServerPlan p) {
        run("plans.run.unforce", store.unforce(p.queryId(), p.planId()), () -> Fx.on(
                CompletableFuture.runAsync(() -> notes.remove(profile.id(), p.queryId(), p.planId())), done -> load(),
                error -> status.setText(Fx.message(error))));
    }

    /** Rilegge i piani della query e dice quale ha usato l'ultima volta. */
    private void verify(ServerPlan p) {
        Fx.on(query(store.plansOfSql(p.queryId())), rows -> {
            List<ServerPlan> all = rows.rows().stream().map(ServerPlan::of).toList();
            ServerPlan now = all.stream().filter(x -> x.planId().equals(p.planId())).findFirst().orElse(p);
            String used = ServerPlan.lastExecuted(all, p.queryId())
                    .map(x -> I18n.t("plans.verify.used", x.planId(), x.lastRun()))
                    .orElse(I18n.t("plans.verify.never"));
            String state = state(now);
            status.setText(I18n.t("plans.verify.result", now.queryId(), now.planId(),
                    state.isEmpty() ? I18n.t("plans.state.free") : state) + " " + used);
        }, e -> status.setText(Fx.message(e)));
    }

    private void editNote(ServerPlan p, PlanNotes.Note note) {
        PlanNotes.Note start = note != null ? note : PlanNoteDialog.blank(profile.id(), p.queryId(), p.planId(),
                I18n.t("plans.note.measured", p.executions(), p.durationMs(), p.cpuMs(), p.reads()), p.query());
        PlanNoteDialog.show(notes, start, this::load);
    }

    // ------------------------------------------------------------------ suggerimenti, guide, raccomandazioni

    private Tab hintsTab() {
        textColumns(hints, "plans.queryId", "plans.hint", "plans.error", "plans.query");
        Button clear = writing("plans.hint.clear", () -> selected(hints,
                r -> run("plans.run.hintClear", store.clearHint(r.getFirst()), this::load)));
        return tab("plans.tab.hints", new FlowPane(8, 8, button("tools.refresh", this::load), clear), hints);
    }

    private void setHint(String queryId) {
        TextField hint = A11y.name(new TextField(), I18n.t("plans.hint"));
        hint.setPromptText("OPTION (MAXDOP 1)");
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("plans.run.hint"), I18n.t("plans.hint"),
                hint, () -> store.setHint(queryId, hint.getText()), List.of(hint.textProperty())), openInEditor,
                this::load);
    }

    private Tab guidesTab() {
        textColumns(guides, "plans.guide.name", "plans.guide.disabled", "plans.guide.scope", "plans.hint",
                "plans.query");
        Button add = writing("plans.guide.new", this::newGuide);
        Button enable = writing("plans.guide.enable", () -> control("ENABLE", "plans.run.guideEnable"));
        Button disable = writing("plans.guide.disable", () -> control("DISABLE", "plans.run.guideDisable"));
        Button drop = writing("plans.guide.drop", () -> control("DROP", "plans.run.guideDrop"));
        return tab("plans.tab.guides", new FlowPane(8, 8, button("tools.refresh", this::load), add, enable, disable,
                drop), guides);
    }

    private void control(String operation, String title) {
        selected(guides, r -> run(title, store.controlGuide(operation, r.getFirst()), this::load));
    }

    private void newGuide() {
        TextField name = A11y.name(new TextField(), I18n.t("plans.guide.name"));
        name.setPromptText(I18n.t("plans.guide.name"));
        TextArea statement = A11y.name(new TextArea(), I18n.t("plans.query"));
        statement.setPromptText(I18n.t("plans.guide.statement"));
        statement.setPrefRowCount(4);
        TextField hint = A11y.name(new TextField(), I18n.t("plans.hint"));
        hint.setPromptText("OPTION (MAXDOP 1)");
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("plans.run.guideNew"),
                I18n.t("plans.guide.statement"), new VBox(6, name, statement, hint),
                () -> store.createGuide(name.getText(), statement.getText(), hint.getText()),
                List.of(name.textProperty(), statement.textProperty(), hint.textProperty())), openInEditor,
                this::load);
    }

    private Tab adviceTab() {
        textColumns(advice, "plans.guide.name", "plans.advice.reason", "plans.state", "plans.advice.score",
                "plans.advice.script");
        Button script = button("object.openInEditor", () -> selected(advice, r -> {
            if (r.size() > 4 && r.get(4) != null) {
                openInEditor.accept(r.get(4) + "\n");
            }
        }));
        Button on = writing("plans.auto.on", () -> automatic(true));
        Button off = writing("plans.auto.off", () -> automatic(false));
        automatic.setWrapText(true);
        VBox box = new VBox(8, new FlowPane(8, 8, button("tools.refresh", this::load), script, on, off), automatic);
        return tab("plans.tab.advice", box, advice);
    }

    private void automatic(boolean on) {
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(
                I18n.t("plans.run.auto"), ExplanationTexts.text(store.autoCorrectionHelp()), null,
                () -> store.autoCorrection(on), List.of()), openInEditor, this::load);
    }

    // ------------------------------------------------------------------ lettura

    /** Rilegge la scheda aperta. Non modifica nulla. */
    public void load() {
        status.setText(I18n.t("admin.grants.loading"));
        int tab = tabs.getSelectionModel().getSelectedIndex();
        if (baselines != null && tab > 0) {
            // I profili si leggono solo col loro pulsante, dopo la dichiarazione della licenza.
            status.setText("");
            if (tab == 1) {
                baselines.loadCursors();
            } else if (tab == 2) {
                baselines.loadOutlines();
            }
            return;
        }
        switch (tab) {
            case 1 -> fill(store.hintsSql(), hints);
            case 2 -> fill(store.guidesSql(), guides);
            case 3 -> {
                fill(store.recommendationsSql(), advice);
                Fx.on(query(store.autoCorrectionSql()), rows -> automatic.setText(rows.rows().isEmpty() ? ""
                        : I18n.t("plans.auto.state", String.join(" · ", rows.rows().getFirst().stream()
                                .map(v -> v == null ? "" : v).toList()))),
                        e -> automatic.setText(Fx.message(e)));
            }
            default -> loadPlans();
        }
    }

    private void loadPlans() {
        String sql = forcedOnly.isSelected() ? store.forcedSql() : store.plansSql(search.getText());
        CompletableFuture<List<Row>> rows = query(store.precheckSql()).thenCompose(check -> {
            if (!check.rows().isEmpty() && !check.rows().getFirst().getFirst().isEmpty()) {
                return CompletableFuture.completedFuture(null);
            }
            return query(sql).thenApplyAsync(found -> {
                Map<String, PlanNotes.Note> written = notes.all().stream()
                        .filter(n -> n.connectionId().equals(profile.id()))
                        .collect(Collectors.toMap(n -> n.queryId() + "/" + n.planId(), Function.identity(),
                                (a, b) -> b));
                List<Row> out = new ArrayList<>();
                for (List<String> row : found.rows()) {
                    ServerPlan p = ServerPlan.of(row);
                    out.add(new Row(p, written.get(p.queryId() + "/" + p.planId())));
                }
                return out;
            });
        });
        Fx.on(rows, list -> {
            if (list == null) {
                plans.getItems().clear();
                status.setText(I18n.t("plans.off"));
                return;
            }
            plans.getItems().setAll(list);
            long failing = list.stream().filter(r -> !r.plan().failure().isEmpty()).count();
            status.setText(I18n.t("plans.count", list.size(), failing));
        }, e -> {
            plans.getItems().clear();
            status.setText(Fx.message(e));
        });
    }

    private void fill(String sql, TableView<List<String>> target) {
        Fx.on(query(sql), rows -> {
            target.getItems().setAll(rows.rows());
            status.setText(I18n.t("admin.view.count", rows.rows().size()));
        }, e -> {
            target.getItems().clear();
            status.setText(Fx.message(e));
        });
    }

    private CompletableFuture<TextRows> query(String sql) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().query(sql, 500);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private void run(String titleKey, List<AdminStatement> statements, Runnable done) {
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t(titleKey), "", null, () -> statements,
                List.of()), openInEditor, done);
    }

    // ------------------------------------------------------------------ pezzi

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    /** Un pulsante che modifica: spento in sola lettura. */
    private Button writing(String key, Runnable action) {
        Button b = button(key, action);
        b.setDisable(profile.readOnly());
        return b;
    }

    private static Tab tab(String key, Node bar, TableView<?> table) {
        VBox box = new VBox(8, bar, table);
        box.setPadding(new Insets(8, 0, 0, 0));
        VBox.setVgrow(table, Priority.ALWAYS);
        return new Tab(I18n.t(key), box);
    }

    private static TableView<List<String>> table(String nameKey) {
        TableView<List<String>> t = A11y.name(new TableView<>(), I18n.t(nameKey));
        t.setPlaceholder(new Label(I18n.t("admin.view.empty")));
        return t;
    }

    private static <T> void selected(TableView<T> table, Consumer<T> action) {
        T row = table.getSelectionModel().getSelectedItem();
        if (row != null) {
            action.accept(row);
        }
    }

    private void column(String key, double width, Function<Row, String> value) {
        TableColumn<Row, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        // In evidenza i piani che il server non riesce più ad applicare e le note scadute.
        c.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                setText(empty ? null : text);
                Row row = empty || getTableRow() == null ? null : getTableRow().getItem();
                boolean alert = row != null && (key.equals("plans.state") && !row.plan().failure().isEmpty()
                        || key.equals("plans.note") && row.note() != null && row.note().due(LocalDate.now()));
                setStyle(alert ? "-fx-text-fill: -dc-red;" : "");
            }
        });
        plans.getColumns().add(c);
    }

    private static void textColumns(TableView<List<String>> table, String... keys) {
        for (int i = 0; i < keys.length; i++) {
            int index = i;
            TableColumn<List<String>, String> c = new TableColumn<>(I18n.t(keys[i]));
            c.setCellValueFactory(cd -> {
                String v = index < cd.getValue().size() ? cd.getValue().get(index) : null;
                return new ReadOnlyStringWrapper(v == null ? "" : SlowQueriesPane.preview(v));
            });
            c.setPrefWidth(keys[i].equals("plans.query") || keys[i].equals("plans.advice.script") ? 380 : 160);
            table.getColumns().add(c);
        }
    }
}
