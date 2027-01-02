package deer.client.app.repo;

import deer.client.engine.ObjectState;
import deer.client.app.AppContext;
import deer.client.app.shell.FileDialogs;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.objects.SqlActionDialog;
import deer.client.app.shell.GitRepo;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.MetadataService;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javafx.beans.property.SimpleStringProperty;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.ToolBar;
import javafx.scene.layout.BorderPane;
import javafx.stage.DirectoryChooser;

/**
 * Uno schema collegato a una cartella del repository: lo stato di ogni
 * oggetto, le differenze e il passaggio della modifica in una direzione o
 * nell'altra. Il database si confronta con i file a ogni «Aggiorna», quindi
 * si vedono anche le modifiche fatte fuori dall'applicazione.
 */
public final class SchemaRepoWindow {
    private record Item(MetaNode node, String db, Path file, String text, String base, ObjectState state,
            String working) {}

    private record Loaded(Path folder, List<Item> items, List<String> skipped) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final String catalog;
    private final String schema;
    private final Consumer<String> openSql;
    private final RepoLinks links;
    private final TableView<Item> table = A11y.name(new TableView<>(), I18n.t("repo.objects"));
    private final RepoViews.Diff diff = new RepoViews.Diff();
    private final Label status = new Label();
    private Path folder;

    private SchemaRepoWindow(AppContext app, ConnectionProfile profile, String catalog, String schema,
            Consumer<String> openSql) {
        this.app = app;
        this.profile = profile;
        this.catalog = catalog;
        this.schema = schema;
        this.openSql = openSql;
        this.links = new RepoLinks(app.platform().directories().data());
    }

    public static void show(AppContext app, ConnectionProfile profile, String catalog, String schema,
            Consumer<String> openSql) {
        new SchemaRepoWindow(app, profile, catalog, schema, openSql).open();
    }

    private void open() {
        column("repo.column.kind", i -> i.node().kind().name());
        column("repo.column.name", i -> i.node().name());
        column("repo.column.state", i -> label(i.state()));
        column("repo.column.working", Item::working);
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null) {
                diff.show(I18n.t("repo.inDatabase"), ObjectState.normalize(b.db()), I18n.t("repo.inFile"),
                        ObjectState.normalize(b.text()));
            }
        });
        Button choose = button("repo.chooseFolder", this::chooseFolder);
        Button refresh = button("nav.refresh", this::refresh);
        Button toFile = button("repo.toFile", this::toFile);
        Button toDb = button("repo.toDatabase", this::toDatabase);
        Button merge = button("repo.mergeButton", this::merge);
        Button compare = button("repo.compareTwo", this::compareTwo);
        Button commit = button("git.commit", this::commit);
        ToolBar bar = new ToolBar(choose, refresh, toFile, toDb, merge, compare, commit);
        SplitPane split = new SplitPane(table, diff);
        split.setOrientation(javafx.geometry.Orientation.VERTICAL);
        String where = schema != null ? schema : catalog;
        RepoViews.window(I18n.t("repo.schemaTitle", where == null ? profile.name() : where),
                new BorderPane(split, bar, null, status, null), 1000, 700);
        refresh();
    }

    private Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private void column(String key, java.util.function.Function<Item, String> value) {
        TableColumn<Item, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(v -> new SimpleStringProperty(value.apply(v.getValue())));
        c.setPrefWidth(220);
        table.getColumns().add(c);
    }

    private static String label(ObjectState state) {
        return switch (state) {
            case SAME -> I18n.t("repo.state.same");
            case DB_CHANGED -> I18n.t("repo.state.db");
            case FILE_CHANGED -> I18n.t("repo.state.file");
            case BOTH_CHANGED -> I18n.t("repo.state.both");
            case ONLY_DB -> I18n.t("repo.state.onlyDb");
            case ONLY_FILE -> I18n.t("repo.state.onlyFile");
        };
    }

    private void chooseFolder() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle(I18n.t("repo.chooseFolder"));
        File dir = FileDialogs.directory(FileDialogs.Kind.OTHER, chooser, table.getScene().getWindow());
        if (dir != null) {
            background(() -> {
                links.link(profile, catalog, schema, dir.toPath());
                return dir;
            }, d -> refresh());
        }
    }

    private <T> void background(java.util.concurrent.Callable<T> work, Consumer<T> then) {
        Fx.on(RepoViews.background(app.background(), work), then, this::fail);
    }

    private void fail(Throwable e) {
        status.setText(Fx.message(e));
        Fx.error(I18n.t("repo.link"), e);
    }

    private void refresh() {
        status.setText(I18n.t("nav.loading"));
        var metadata = RepoViews.metadata(app, profile);
        var loaded = metadata.thenCompose(md -> {
            MetaNode parent = schema != null
                    ? new MetaNode(MetaKind.SCHEMA, schema, catalog, schema, null, null, "", false)
                    : new MetaNode(MetaKind.CATALOG, catalog, catalog, null, null, null, "", false);
            return md.children(parent).thenCompose(folders -> {
                var lists = folders.stream().filter(f -> ObjectFiles.KINDS.contains(f.folderOf()))
                        .map(md::children).toList();
                return java.util.concurrent.CompletableFuture
                        .allOf(lists.toArray(java.util.concurrent.CompletableFuture[]::new))
                        .thenApply(x -> lists.stream().flatMap(l -> l.join().stream()).toList());
            }).thenCompose(nodes -> read(md, nodes));
        });
        Fx.on(loaded, l -> {
            folder = l == null ? null : l.folder();
            table.getItems().setAll(l == null ? List.of() : l.items());
            status.setText(l == null ? I18n.t("repo.noFolder")
                    : l.skipped().isEmpty() ? l.folder().toString()
                            : I18n.t("repo.skipped", String.join(", ", l.skipped())));
        }, this::fail);
    }

    private java.util.concurrent.CompletableFuture<Loaded> read(MetadataService md, List<MetaNode> nodes) {
        return RepoViews.background(app.background(), () -> {
            Path dir = links.folder(profile, catalog, schema).orElse(null);
            if (dir == null) {
                return null;
            }
            Map<String, List<MetaNode>> byFile = new LinkedHashMap<>();
            for (MetaNode n : nodes) {
                byFile.computeIfAbsent(ObjectFiles.relativePath(n), k -> new ArrayList<>()).add(n);
            }
            List<String> skipped = new ArrayList<>();
            List<Item> items = new ArrayList<>();
            for (var e : byFile.entrySet()) {
                // Due oggetti con lo stesso file si sovrascriverebbero: non si toccano.
                // Le versioni sovraccaricate sono uno stesso nome: il loro testo le porta tutte, in un file solo.
                if (e.getValue().stream().map(MetaNode::name).distinct().count() > 1) {
                    skipped.add(e.getValue().getFirst().name());
                    continue;
                }
                MetaNode node = e.getValue().getFirst();
                try {
                    items.add(item(dir, node, md.definition(node).join().text()));
                } catch (java.util.concurrent.CompletionException x) {
                    skipped.add(node.name());
                }
            }
            for (MetaNode node : ObjectFiles.inFolder(dir, catalog, schema)) {
                if (!byFile.containsKey(ObjectFiles.relativePath(node))) {
                    items.add(item(dir, node, null));
                }
            }
            return new Loaded(dir, items, skipped);
        });
    }

    private Item item(Path dir, MetaNode node, String db) throws IOException {
        Path file = dir.resolve(ObjectFiles.relativePath(node));
        String text = ObjectFiles.read(file);
        String baseDb = links.baseDatabase(profile, file);
        String baseFile = links.baseFile(profile, file);
        ObjectState state = ObjectState.of(baseDb, baseFile, db, text);
        if (state == ObjectState.SAME) {
            links.setBase(profile, file, db, text);
        }
        String working = WorkingMarks.read(dir, node, java.time.Instant.now())
                .map(m -> I18n.t("repo.workingBy", m.who(), WorkingBanner.format(m.until()))).orElse("");
        return new Item(node, db, file, text, baseFile, state, working);
    }

    private List<Item> selected() {
        return List.copyOf(table.getSelectionModel().getSelectedItems());
    }

    /** Database → file: prima le differenze, poi la conferma. */
    private void toFile() {
        List<Item> items = selected().stream().filter(i -> i.db() != null && i.state() != ObjectState.SAME)
                .toList();
        if (items.isEmpty() || !Fx.confirm(I18n.t("repo.toFile"), I18n.t("repo.toFileConfirm",
                String.join(", ", items.stream().map(i -> i.node().name()).toList())))) {
            return;
        }
        background(() -> {
            for (Item i : items) {
                String text = ObjectState.normalize(i.db());
                ObjectFiles.write(i.file(), text);
                links.setBase(profile, i.file(), i.db(), text);
            }
            return items;
        }, done -> refresh());
    }

    /** File → database: l'SQL si mostra e parte solo con «Esegui», con le regole di ogni modifica. */
    private void toDatabase() {
        List<Item> items = selected();
        if (items.size() != 1 || items.getFirst().text() == null
                || items.getFirst().state() == ObjectState.SAME) {
            Fx.info(I18n.t("repo.toDatabase"), I18n.t("repo.chooseOne"));
            return;
        }
        if (deer.client.app.readonly.ReadOnlyNotice.blocked("ddl")) {
            return;
        }
        Item i = items.getFirst();
        if (i.db() != null && !ObjectFiles.REPLACEABLE.contains(i.node().kind())) {
            Fx.info(I18n.t("repo.toDatabase"), I18n.t("repo.alterByHand"));
            openSql.accept(i.text());
            return;
        }
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        String title = I18n.t("repo.toDatabase");
        String header = I18n.t("objects.saveSourceHeader", i.node().qualifiedName());
        Runnable done = () -> afterApply(i);
        if (i.db() != null && plugin.replacesSourceByDrop(i.node().kind())) {
            Fx.on(app.sessions().connect(profile).thenCompose(s -> s.sourceDefinition(i.node())), original -> {
                try {
                    var swap = plugin.sourceSwap(i.node(), i.text(), original).orElseThrow();
                    SqlActionDialog.show(app, profile, new SqlActionDialog.Request(title, header, null,
                            swap::script, List.of(), swap, false), openSql, done);
                } catch (IllegalArgumentException e) {
                    fail(e);
                }
            }, this::fail);
            return;
        }
        String sql;
        try {
            sql = i.db() == null ? i.text() : plugin.replaceSourceSql(i.node(), i.text());
        } catch (IllegalArgumentException e) {
            fail(e);
            return;
        }
        SqlActionDialog.show(app, profile, SqlActionDialog.Request.of(title, header, sql), openSql, done);
    }

    /** Il server può riscrivere il testo: le due basi sono ciò che c'è ora nel database e nel file. */
    private void afterApply(Item i) {
        var read = RepoViews.metadata(app, profile).thenCompose(md -> md.definition(i.node()));
        Fx.on(read.thenCompose(d -> RepoViews.background(app.background(), () -> {
            links.setBase(profile, i.file(), d.text(), i.text());
            return d;
        })), d -> refresh(), this::fail);
    }

    private void merge() {
        List<Item> items = selected();
        if (items.size() != 1 || items.getFirst().db() == null || items.getFirst().text() == null) {
            Fx.info(I18n.t("repo.mergeButton"), I18n.t("repo.chooseOne"));
            return;
        }
        Item i = items.getFirst();
        MergeWindow.show(i.node().name(), i.base(), ObjectState.normalize(i.text()),
                ObjectState.normalize(i.db()), I18n.t("repo.inFile"), I18n.t("repo.inDatabase"),
                result -> background(() -> {
                    ObjectFiles.write(i.file(), result);
                    // Il database ora è «visto»: resta da portare il file.
                    links.setBase(profile, i.file(), i.db(), i.db());
                    return result;
                }, r -> refresh()));
    }

    private void compareTwo() {
        List<Item> items = selected();
        if (items.size() != 2) {
            Fx.info(I18n.t("repo.compareTwo"), I18n.t("repo.chooseTwo"));
            return;
        }
        RepoViews.Diff view = new RepoViews.Diff();
        Item a = items.get(0);
        Item b = items.get(1);
        RepoViews.window(I18n.t("repo.compareTitle", a.node().name(), b.node().name()), new BorderPane(view), 1000,
                600);
        view.show(a.node().name(), ObjectState.normalize(a.db() != null ? a.db() : a.text()), b.node().name(),
                ObjectState.normalize(b.db() != null ? b.db() : b.text()));
    }

    private void commit() {
        List<Item> items = selected();
        if (items.size() != 1 || items.getFirst().text() == null) {
            Fx.info(I18n.t("git.commit"), I18n.t("repo.chooseOne"));
            return;
        }
        Path file = items.getFirst().file();
        background(() -> GitRepo.find(folder), repo -> repo.ifPresentOrElse(
                r -> RepoDialogs.commit(app, r, file),
                () -> Fx.error(I18n.t("git.commit"), I18n.t("git.notRepo"))));
    }
}
