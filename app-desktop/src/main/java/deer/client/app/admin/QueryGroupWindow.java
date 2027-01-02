package deer.client.app.admin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.PlanStore;
import deer.client.db.admin.ServerPlan;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import deer.client.engine.QueryExtractor;
import deer.client.engine.SlowQueryAnalysis;
import deer.client.engine.SlowQueryAnalysis.Slow;
import deer.client.history.QueryHistory;
import deer.client.sql.SqlScriptSplitter;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/** Raccoglie un gruppo di query da più fonti e lo passa all'analisi degli indici. Non esegue niente. */
public final class QueryGroupWindow {
    private static final int HISTORY_LIMIT = 500;
    private static final long FILE_LIMIT = 5_000_000;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final Set<Slow> group = new LinkedHashSet<>();
    private final ListView<Slow> list = A11y.name(new ListView<>(), I18n.t("admin.group.title"));
    private final Label status = new Label();
    private final Button analyze = new Button(I18n.t("admin.slow.analyzeAll"));
    private final Stage stage;

    private QueryGroupWindow(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
        list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        list.setCellFactory(l -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(Slow q, boolean empty) {
                super.updateItem(q, empty);
                setText(empty || q == null ? "" : SlowQueriesPane.preview(q.sql()));
            }
        });
        Button files = button("admin.group.files", this::addFiles);
        Button objects = button("admin.group.objects", this::addObjects);
        Button history = button("admin.group.history", this::addHistory);
        history.setDisable(app.history().isEmpty());
        FlowPane sources = new FlowPane(8, 8, files, objects, history);
        plugin.admin().planStore().ifPresent(store -> sources.getChildren()
                .add(button("admin.group.plans", () -> addPlans(store))));
        Button remove = button("admin.group.remove", () -> {
            group.removeAll(List.copyOf(list.getSelectionModel().getSelectedItems()));
            refresh();
        });
        analyze.getStyleClass().add("accent");
        analyze.setOnAction(e -> SlowAnalysisWindow.show(app, profile, plugin, List.copyOf(group), openInEditor));
        status.setWrapText(true);
        VBox root = new VBox(8, sources, list, status, new HBox(8, analyze, remove));
        root.setPadding(new Insets(10));
        VBox.setVgrow(list, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("admin.group.title"), root, 760, 520);
        refresh();
    }

    public static QueryGroupWindow show(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Consumer<String> openInEditor) {
        return new QueryGroupWindow(app, profile, plugin, openInEditor);
    }

    public Stage stage() {
        return stage;
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private void refresh() {
        list.getItems().setAll(group);
        analyze.setDisable(group.isEmpty());
        status.setText(I18n.t("admin.group.count", group.size(), SlowQueryAnalysis.MAX_QUERIES));
    }

    private void load(CompletableFuture<List<Slow>> work) {
        status.setText(I18n.t("advisor.running"));
        Fx.on(work, found -> {
            group.addAll(found);
            refresh();
        }, e -> status.setText(I18n.t("advisor.failed", Fx.message(e))));
    }

    private static Slow query(String sql, String schema) {
        return new Slow(sql.strip(), schema == null ? "" : schema, 0, 0);
    }

    private void addFiles() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("SQL", "*.sql"));
        List<File> chosen = FileDialogs.openMany(FileDialogs.Kind.SCRIPT, chooser, stage);
        if (chosen == null || chosen.isEmpty()) {
            return;
        }
        String title = I18n.t("admin.group.files");
        load(app.fileWork().run(title, chosen.getFirst().toPath(), null, () -> {
            List<Slow> out = new ArrayList<>();
            for (File f : chosen) {
                if (f.length() > FILE_LIMIT) {
                    throw new IOException(I18n.t("admin.group.tooBig", f.getName()));
                }
                new SqlScriptSplitter(plugin.flavor()).split(Files.readString(f.toPath(), StandardCharsets.UTF_8))
                        .forEach(s -> out.add(query(s.text(), "")));
            }
            return out;
        }));
    }

    /** Le viste e le routine visibili nel navigator, una lettura alla volta, fino al massimo analizzabile. */
    private void addObjects() {
        load(app.sessions().connect(profile).thenCompose(this::readObjects));
    }

    private CompletableFuture<List<Slow>> readObjects(DatabaseSession session) {
        Set<MetaKind> kinds = Set.of(MetaKind.VIEW, MetaKind.PROCEDURE, MetaKind.FUNCTION, MetaKind.TRIGGER);
        try {
            return session.metadata().sourceObjects(kinds).thenCompose(nodes -> {
                CompletableFuture<List<Slow>> all = CompletableFuture.completedFuture(new ArrayList<>());
                for (MetaNode node : nodes) {
                    all = all.thenCompose(found -> found.size() >= SlowQueryAnalysis.MAX_QUERIES
                            ? CompletableFuture.completedFuture(found) : read(session, node, found));
                }
                return all;
            });
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private CompletableFuture<List<Slow>> read(DatabaseSession session, MetaNode node, List<Slow> found) {
        try {
            return session.metadata().readableSource(node).thenApplyAsync(source -> {
                source.ifPresent(text -> queries(node, text).forEach(q -> found.add(query(q, node.schema()))));
                return found;
            });
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private List<String> queries(MetaNode node, String source) {
        if (node.kind() == MetaKind.VIEW) {
            String q = QueryExtractor.viewQuery(source, plugin.flavor());
            return q.isEmpty() ? List.of() : List.of(q);
        }
        return QueryExtractor.statements(source, plugin.flavor());
    }

    private void addHistory() {
        QueryHistory history = app.history().orElseThrow();
        String id = profile.id().toString();
        load(CompletableFuture.supplyAsync(() -> {
            try {
                return history.recent(HISTORY_LIMIT, "").stream()
                        .filter(e -> e.success() && id.equals(e.connectionId()))
                        .map(e -> query(e.sql(), "")).distinct().toList();
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }));
    }

    private void addPlans(PlanStore store) {
        load(app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().query(store.plansSql(""), 500);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }).thenApply(rows -> rows.rows().stream().map(ServerPlan::of)
                .filter(p -> p.query() != null && !p.query().isBlank()).map(p -> query(p.query(), ""))
                .distinct().toList()));
    }
}
