package deer.client.app.project;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ProjectPackages;
import deer.client.engine.MetadataService;
import deer.client.engine.project.ProjectCheck;
import deer.client.engine.project.ProjectSync;
import deer.client.engine.project.SqlObjects;
import deer.client.engine.project.SqlProject;
import deer.client.sql.SqlFlavor;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * La finestra dei progetti di database: l'albero del progetto, il controllo dei
 * riferimenti, la costruzione, il confronto col database e i pacchetti.
 */
public final class DatabaseProjectWindow {
    private static final Set<MetaKind> KINDS = Set.of(MetaKind.TABLE, MetaKind.VIEW, MetaKind.MATERIALIZED_VIEW,
            MetaKind.PROCEDURE, MetaKind.FUNCTION, MetaKind.SEQUENCE, MetaKind.TRIGGER);

    /** Un nodo dell'albero: il file e la riga da aprire. */
    private record Node(String label, Path file, int line) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final ProjectPackages packages;
    private final BiConsumer<Path, Integer> open;
    private final Stage stage = new Stage();
    private final TreeView<Node> tree = new TreeView<>();
    private final ListView<ProjectCheck.Problem> problems = new ListView<>();
    private final ListView<ProjectSync.Difference> differences = new ListView<>();
    private final TextArea detail = new TextArea();
    private final Label status = new Label();
    private final ProjectTools tools;
    private final List<Button> needProject = new ArrayList<>();
    private SqlProject project;

    private DatabaseProjectWindow(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            ProjectPackages packages, BiConsumer<Path, Integer> open) {
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
        this.packages = packages;
        this.open = open;
        this.tools = new ProjectTools(app, detail);
    }

    /**
     * Apre la finestra.
     *
     * @param profile la connessione in uso, o {@code null}: il progetto si apre e si legge lo stesso
     * @param open apre un file nell'editor alla riga data
     */
    public static void show(AppContext app, ConnectionProfile profile, BiConsumer<Path, Integer> open) {
        DatabasePlugin plugin = null;
        if (profile != null) {
            try {
                plugin = app.connectionFactory().plugin(profile);
            } catch (DatabaseException e) {
                Fx.error(I18n.t("proj.title"), e);
                return;
            }
        }
        ProjectPackages packages = plugin != null ? plugin.projectPackages().orElse(null)
                : app.plugins().all().stream().flatMap(p -> p.projectPackages().stream()).findFirst().orElse(null);
        new DatabaseProjectWindow(app, profile, plugin, packages, open).build();
    }

    private SqlFlavor flavor() {
        if (plugin != null) {
            return plugin.flavor();
        }
        // Senza connessione, la sintassi del motore che ha i progetti.
        return app.plugins().all().stream().filter(p -> p.projectPackages().isPresent())
                .map(DatabasePlugin::flavor).findFirst().orElse(SqlFlavor.STANDARD);
    }

    private Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private void build() {
        Button openProject = button("proj.open", this::chooseProject);
        Button create = button("proj.create", this::create);
        Button check = button("proj.check", this::check);
        Button make = button("proj.build", this::buildProject);
        Button compare = button("proj.compare", this::compare);
        Button bring = button("proj.bring", this::bring);
        Button cancel = button("export.cancel", tools::cancel);
        needProject.addAll(List.of(check, make, compare, bring));
        needProject.forEach(b -> b.setDisable(true));
        create.setDisable(profile == null);
        tree.setAccessibleText(I18n.t("proj.tree"));
        tree.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                openSelected();
            }
        });
        tree.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                openSelected();
            }
        });
        problems.setAccessibleText(I18n.t("proj.problems"));
        problems.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(ProjectCheck.Problem p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null : text(p));
            }
        });
        Runnable jump = () -> {
            ProjectCheck.Problem p = problems.getSelectionModel().getSelectedItem();
            if (p != null) {
                open.accept(p.file(), p.line());
            }
        };
        problems.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                jump.run();
            }
        });
        problems.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                jump.run();
            }
        });
        differences.setAccessibleText(I18n.t("proj.differences"));
        differences.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        differences.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(ProjectSync.Difference d, boolean empty) {
                super.updateItem(d, empty);
                String key = empty || d == null ? null : "proj.state." + d.state().name();
                setText(key == null ? null : I18n.t(key) + "  " + d.name()
                        + (d.writable() ? "" : "  " + I18n.t("proj.manyObjects")));
            }
        });
        differences.getSelectionModel().selectedItemProperty().addListener((o, old, d) -> {
            if (d != null) {
                showDifference(d);
            }
        });
        detail.setEditable(false);
        detail.getStyleClass().add("tool-output");
        detail.setAccessibleText(I18n.t("proj.output"));
        Tab problemsTab = new Tab(I18n.t("proj.problems"), problems);
        Tab differencesTab = new Tab(I18n.t("proj.differences"), differences);
        TabPane lists = new TabPane(problemsTab, differencesTab);
        lists.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        SplitPane right = new SplitPane(lists, detail);
        right.setOrientation(Orientation.VERTICAL);
        SplitPane split = new SplitPane(tree, right);
        split.setDividerPositions(0.35);
        VBox projectPane = new VBox(8, new HBox(6, openProject, create, check, make, compare, bring, cancel), split,
                status);
        VBox.setVgrow(split, Priority.ALWAYS);
        projectPane.setPadding(new Insets(10));
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");
        PackagePane packagePane = new PackagePane(app, profile, plugin, packages);
        Tab projectTab = new Tab(I18n.t("proj.project"), projectPane);
        Tab packageTab = new Tab(I18n.t("proj.packages"), packagePane.node());
        TabPane root = new TabPane(projectTab, packageTab);
        root.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        root.getStyleClass().add("tool-window");
        Scene scene = new Scene(root, 900, 640);
        if (Fx.mainWindow() != null) {
            if (Fx.mainWindow().getScene() != null) {
                scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            }
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("proj.title"));
        stage.setOnHidden(e -> {
            tools.close();
            packagePane.close();
        });
        stage.show();
    }

    private String text(ProjectCheck.Problem p) {
        String key = "proj.problem." + p.kind().name();
        Path shown = project.root().relativize(p.file());
        return I18n.t(p.error() ? "proj.error" : "proj.warning") + "  " + shown + ":" + p.line() + "  "
                + I18n.t(key, p.subject());
    }

    private void openSelected() {
        TreeItem<Node> item = tree.getSelectionModel().getSelectedItem();
        if (item != null && item.getValue().file() != null) {
            open.accept(item.getValue().file(), item.getValue().line());
        }
    }

    private void chooseProject() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(I18n.t("proj.project"), "*.sqlproj"));
        File file = FileDialogs.open(FileDialogs.Kind.OTHER, chooser, stage);
        if (file != null) {
            load(file.toPath());
        }
    }

    private record Loaded(SqlProject project, Map<Path, List<SqlObjects.Name>> objects) {}

    private void load(Path file) {
        SqlFlavor flavor = flavor();
        status.setText(I18n.t("proj.working"));
        Fx.on(app.inBackground(() -> {
            SqlProject p = SqlProject.open(file);
            Map<Path, List<SqlObjects.Name>> objects = new LinkedHashMap<>();
            for (Path source : p.sources()) {
                objects.put(source, SqlObjects.read(Files.readString(source), flavor).declared());
            }
            return new Loaded(p, objects);
        }), loaded -> {
            project = loaded.project();
            TreeItem<Node> root = new TreeItem<>(new Node(project.name(), project.file(), 1));
            root.setExpanded(true);
            Map<Path, TreeItem<Node>> folders = new LinkedHashMap<>();
            loaded.objects().forEach((source, names) -> {
                Path relative = project.root().relativize(source);
                TreeItem<Node> parent = root;
                for (int i = 0; i < relative.getNameCount() - 1; i++) {
                    TreeItem<Node> above = parent;
                    String name = relative.getName(i).toString();
                    parent = folders.computeIfAbsent(relative.subpath(0, i + 1), k -> {
                        TreeItem<Node> folder = new TreeItem<>(new Node(name, null, 1));
                        above.getChildren().add(folder);
                        return folder;
                    });
                }
                TreeItem<Node> leaf = new TreeItem<>(new Node(relative.getFileName().toString(), source, 1));
                names.forEach(n -> leaf.getChildren().add(new TreeItem<>(new Node(n.shown(), source, n.line()))));
                parent.getChildren().add(leaf);
            });
            tree.setRoot(root);
            problems.getItems().clear();
            differences.getItems().clear();
            needProject.forEach(b -> b.setDisable(false));
            needProject.get(1).setDisable(packages == null);
            needProject.get(2).setDisable(profile == null);
            needProject.get(3).setDisable(profile == null);
            status.setText(I18n.t("proj.loaded", project.sources().size())
                    + (packages == null ? " " + I18n.t("proj.noPackages") : ""));
        }, e -> ProjectTools.failed(status::setText, e));
    }

    private void check() {
        SqlProject p = project;
        SqlFlavor flavor = flavor();
        status.setText(I18n.t("proj.working"));
        Fx.on(app.inBackground(() -> ProjectCheck.check(SqlProject.open(p.file()), flavor)), found -> {
            problems.getItems().setAll(found);
            status.setText(I18n.t("proj.checked", found.stream().filter(ProjectCheck.Problem::error).count(),
                    found.stream().filter(x -> !x.error()).count()));
        }, e -> ProjectTools.failed(status::setText, e));
    }

    private void buildProject() {
        if (!ProjectTools.confirmBuild(packages, project.file())) {
            return;
        }
        detail.clear();
        status.setText(I18n.t("proj.working"));
        Fx.on(tools.build(packages, project.file()), built -> status.setText(I18n.t("proj.built", built)),
                e -> ProjectTools.failed(status::setText, e));
    }

    /** Gli oggetti del database con il loro testo, letti dal navigator. */
    private CompletableFuture<List<ProjectSync.DbObject>> databaseObjects() {
        return app.sessions().connect(profile).thenCompose(session -> {
            try {
                MetadataService md = session.metadata();
                List<ProjectSync.DbObject> out = new ArrayList<>();
                return md.roots().thenCompose(roots -> walk(md, roots, 0, out)).thenApply(done -> out);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    /** Una lettura alla volta: le aggiunte all'elenco sono in fila. */
    private CompletableFuture<Void> walk(MetadataService md, List<MetaNode> nodes, int depth,
            List<ProjectSync.DbObject> out) {
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (MetaNode node : nodes) {
            if (KINDS.contains(node.kind())) {
                String schema = node.schema() == null ? "" : node.schema();
                String folder = node.kind().name().charAt(0) + node.kind().name().substring(1).toLowerCase(
                        java.util.Locale.ROOT) + "s";
                chain = chain.thenCompose(x -> md.source(node))
                        .thenAccept(ddl -> out.add(new ProjectSync.DbObject(schema, node.name(), folder, ddl)));
            } else if (depth < 4 && wanted(node)) {
                chain = chain.thenCompose(x -> md.children(node)).thenCompose(c -> walk(md, c, depth + 1, out));
            }
        }
        return chain;
    }

    private boolean wanted(MetaNode node) {
        return switch (node.kind()) {
            case CATALOG -> profile.database().isEmpty() || node.name().equalsIgnoreCase(profile.database());
            case SCHEMA -> !plugin.isSystemSchema(node.name());
            case FOLDER -> KINDS.contains(node.folderOf()) && node.table() == null;
            default -> false;
        };
    }

    private void create() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(I18n.t("proj.project"), "*.sqlproj"));
        chooser.setInitialFileName(profile.database().isEmpty() ? "database.sqlproj"
                : profile.database().replaceAll("[^A-Za-z0-9_-]+", "-") + ".sqlproj");
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
        if (file == null) {
            return;
        }
        Path target = file.toPath();
        String content = packages == null ? "<Project />\n" : packages.projectFile();
        status.setText(I18n.t("proj.working"));
        Fx.on(databaseObjects().thenCompose(objects -> app.inBackground(() -> {
            Path root = target.toAbsolutePath().getParent();
            // Un progetto nuovo non sovrascrive i file di nessuno.
            for (ProjectSync.DbObject o : objects) {
                Path source = ProjectSync.newFile(root, o);
                if (Files.exists(source)) {
                    throw new IOException(I18n.t("proj.exists", source));
                }
            }
            Files.writeString(target, content);
            for (ProjectSync.DbObject o : objects) {
                Path source = ProjectSync.newFile(root, o);
                Files.createDirectories(source.getParent());
                Files.writeString(source, o.ddl().stripTrailing() + "\n");
            }
            return target;
        })), this::load, e -> ProjectTools.failed(status::setText, e));
    }

    private void compare() {
        SqlProject p = project;
        SqlFlavor flavor = flavor();
        status.setText(I18n.t("proj.working"));
        Fx.on(databaseObjects().thenCompose(objects -> app.inBackground(
                () -> ProjectSync.compare(objects, SqlProject.open(p.file()), flavor))), found -> {
                    differences.getItems().setAll(found);
                    status.setText(found.isEmpty() ? I18n.t("proj.same") : I18n.t("proj.compared", found.size()));
                }, e -> ProjectTools.failed(status::setText, e));
    }

    private void showDifference(ProjectSync.Difference d) {
        Fx.on(app.inBackground(() -> {
            try {
                return d.file() == null ? "" : Files.readString(d.file());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), text -> detail.setText("-- " + I18n.t("proj.inDatabase") + "\n"
                + (d.database() == null ? "" : d.database().ddl()) + "\n\n-- " + I18n.t("proj.inProject") + "\n"
                + text), e -> ProjectTools.failed(status::setText, e));
    }

    private void bring() {
        List<ProjectSync.Difference> chosen = differences.getSelectionModel().getSelectedItems().stream()
                .filter(ProjectSync.Difference::writable).toList();
        if (chosen.isEmpty()) {
            status.setText(I18n.t("proj.chooseDifference"));
            return;
        }
        String files = String.join("\n", chosen.stream().map(d -> project.root().relativize(d.file() != null
                ? d.file() : ProjectSync.newFile(project.root(), d.database())).toString()).toList());
        if (!Fx.confirm(I18n.t("proj.title"), I18n.t("proj.bringConfirm", files))) {
            return;
        }
        SqlProject p = project;
        Fx.on(app.inBackground(() -> {
            for (ProjectSync.Difference d : chosen) {
                ProjectSync.apply(d, p);
            }
            return p.file();
        }), file -> {
            differences.getItems().removeAll(chosen);
            status.setText(I18n.t("proj.brought", chosen.size()));
        }, e -> ProjectTools.failed(status::setText, e));
    }
}
