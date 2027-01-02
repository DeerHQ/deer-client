package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileTurns;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il pannello degli script: i file {@code .sql} della cartella di progetto
 * ({@link AppContext#scriptsFolder()}), con le sottocartelle. Doppio clic o
 * Invio apre lo script nell'editor; da qui si crea, si rinomina e si elimina
 * (nel cestino del sistema, se c'è).
 */
public final class ScriptsPane extends BorderPane {
    private static final Logger LOG = LoggerFactory.getLogger(ScriptsPane.class);

    private final AppContext app;
    private final Consumer<Path> open;
    private final TreeView<ScriptFolder.Entry> tree = A11y.name(new TreeView<>(), I18n.t("access.scriptsTree"));
    private final ScriptTree scripts = new ScriptTree(new TreeAdapter());
    private final ScriptLoader loader;
    /** Al posto dell'albero quando la cartella non ha ancora script. */
    private final deer.client.app.ui.EmptyState empty;
    private final Label folderLabel = new Label();
    /** Lo stato Git della cartella, se è in un repository. */
    private final GitScripts git;
    /** Avvisato quando un file o una cartella cambia nome, o si elimina (nome nuovo {@code null}). */
    private BiConsumer<Path, Path> relocated = (from, to) -> { };
    /** Si sta cercando il nome libero da proporre. */
    private boolean suggesting;
    private java.util.function.Function<Path, List<String>> unsaved = root -> List.of();

    /**
     * @param app i servizi, per la cartella degli script
     * @param open apre un file nell'editor
     */
    public ScriptsPane(AppContext app, Consumer<Path> open) {
        this(app, open, ScriptFolder::scan);
    }

    /** Con un'altra lettura della cartella, per provarne una lenta. */
    ScriptsPane(AppContext app, Consumer<Path> open, ScriptLoader.Scanner scanner) {
        this.app = app;
        this.git = new GitScripts(app);
        this.loader = new ScriptLoader(app.background(), Fx::later, scanner);
        this.open = open;
        getStyleClass().add("scripts-pane");
        tree.setShowRoot(false);
        tree.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> scripts.selectionChanged());
        tree.setCellFactory(t -> new ScriptCell());
        tree.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                openSelected();
            }
        });
        tree.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                openSelected();
            } else if (e.getCode() == KeyCode.DELETE || e.getCode() == KeyCode.BACK_SPACE) {
                delete();
            } else if (e.getCode() == KeyCode.F2) {
                rename();
            }
        });
        tree.setContextMenu(contextMenu());
        A11y.contextMenuKey(tree);
        empty = new deer.client.app.ui.EmptyState(Icon.FOLDER, I18n.t("scripts.emptyTitle"),
                I18n.t("scripts.empty"))
                .action(I18n.t("scripts.new"), Icon.ADD, this::newScript)
                .action(I18n.t("scripts.reveal"), Icon.EXTERNAL, this::reveal).compact();
        Button newScript = Icons.only(new Button(), Icon.ADD, I18n.t("scripts.new"));
        newScript.setOnAction(e -> newScript());
        Button newFolder = Icons.only(new Button(), Icon.FOLDER, I18n.t("scripts.newFolder"));
        newFolder.setOnAction(e -> newFolder());
        Button refresh = Icons.only(new Button(), Icon.REFRESH, I18n.t("scripts.refresh"));
        refresh.setOnAction(e -> refresh());
        Button reveal = Icons.only(new Button(), Icon.EXTERNAL, I18n.t("scripts.reveal"));
        reveal.setOnAction(e -> reveal());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        folderLabel.getStyleClass().add("scripts-folder");
        folderLabel.setMinWidth(0);
        javafx.scene.control.MenuButton gitMenu = git.menu(app::scriptsFolder, this::refresh,
                () -> scripts.selected().filter(s -> !s.directory()).map(ScriptFolder.Entry::path),
                root -> unsaved.apply(root), dir -> {
                    app.updateSettings(app.settings().withScriptsFolder(dir.toString()));
                    refresh();
                });
        ToolBar bar = new ToolBar(folderLabel, spacer, newScript, newFolder, refresh, reveal, gitMenu,
                deer.client.app.help.Help.button(deer.client.app.help.HelpTopic.HISTORY));
        bar.getStyleClass().add("scripts-toolbar");
        setTop(bar);
        setCenter(tree);
        refresh();
    }

    /** @param files i nomi degli editor con testo non salvato in file sotto la cartella data */
    public void unsavedUnder(java.util.function.Function<Path, List<String>> files) {
        unsaved = files;
    }

    /**
     * @param listener riceve, sul thread JavaFX, il percorso di prima e quello nuovo, o {@code null} dopo
     *     un'eliminazione: chi ha aperto quei file li segue
     */
    public void onRelocated(BiConsumer<Path, Path> listener) {
        relocated = listener;
    }

    /**
     * Prima di spostare o togliere {@code p} si aspettano i salvataggi già chiesti lì sotto: finiti dopo,
     * non troverebbero più il file. Il lavoro restituito si chiama fuori dal thread JavaFX.
     */
    private Runnable pendingSaves(Path p) {
        Path source = p.toAbsolutePath().normalize();
        List<CompletableFuture<?>> saves = FileTurns.pendingSaves(app.writes()).entrySet().stream()
                .filter(e -> e.getKey().startsWith(source)).<CompletableFuture<?>>map(Map.Entry::getValue).toList();
        // Un salvataggio non riuscito lo dice già la sua scheda.
        return () -> saves.forEach(save -> save.exceptionally(e -> null).join());
    }

    /**
     * Rilegge la cartella in background, mantenendo la selezione e le cartelle
     * aperte. Torna subito: fino alla fine resta l'albero di prima. Con più
     * richieste vale l'ultima.
     */
    public void refresh() {
        Path root = app.scriptsFolder();
        if (tree.getRoot() == null) {
            showFolder(root);
        }
        loader.load(root, listing -> {
            showFolder(root);
            scripts.show(listing);
            setCenter(listing.children().isEmpty() ? empty : tree);
            git.refresh(root, tree::refresh);
        }, e -> {
            LOG.warn("Cartella degli script illeggibile: {}", e.getMessage());
            showFolder(root);
            Label error = new Label(I18n.t("scripts.unreadable", Fx.message(e)));
            error.setWrapText(true);
            error.getStyleClass().add("nav-message");
            setCenter(error);
        });
    }

    private void showFolder(Path root) {
        folderLabel.setText(root.getFileName() == null ? root.toString() : root.getFileName().toString());
        folderLabel.setTooltip(new Tooltip(root.toString()));
    }

    private Optional<Path> selected() {
        return scripts.selected().map(ScriptFolder.Entry::path);
    }

    private void openSelected() {
        scripts.selected().filter(s -> !s.directory()).map(ScriptFolder.Entry::path).ifPresent(open);
    }

    /** La cartella in cui creare: quella selezionata, quella del file selezionato o la radice. */
    private Path targetDir() {
        return scripts.selected().map(s -> s.directory() ? s.path() : s.path().getParent())
                .orElseGet(app::scriptsFolder);
    }

    /**
     * Un lavoro sui file fuori dal thread JavaFX; {@code then} riceve il
     * risultato sul thread JavaFX, un errore si mostra con quel titolo.
     */
    private <T> void files(String title, java.util.concurrent.Callable<T> work, Consumer<T> then) {
        Fx.on(ScriptFiles.submit(app.background(), work), then, e -> Fx.error(title, e));
    }

    /**
     * Un nome libero nella cartella, che si crea se manca: da proporre a chi
     * sceglie il nome. Un secondo clic durante l'attesa non apre due domande.
     */
    private void suggest(String title, Path dir, String base, String ext, Consumer<String> then) {
        if (suggesting) {
            return;
        }
        suggesting = true;
        Fx.on(ScriptFiles.submit(app.background(), () -> {
            Files.createDirectories(dir);
            return uniqueName(dir, base, ext);
        }), name -> {
            suggesting = false;
            then.accept(name);
        }, e -> {
            suggesting = false;
            Fx.error(title, e);
        });
    }

    private ContextMenu contextMenu() {
        MenuItem openItem = new MenuItem(I18n.t("scripts.open"));
        openItem.setOnAction(e -> openSelected());
        MenuItem newScript = new MenuItem(I18n.t("scripts.new"));
        newScript.setOnAction(e -> newScript());
        MenuItem newFolder = new MenuItem(I18n.t("scripts.newFolder"));
        newFolder.setOnAction(e -> newFolder());
        MenuItem rename = new MenuItem(I18n.t("scripts.rename"));
        rename.setOnAction(e -> rename());
        MenuItem delete = new MenuItem(I18n.t("scripts.delete"), Icons.get(Icon.TRASH));
        delete.setOnAction(e -> delete());
        MenuItem refresh = new MenuItem(I18n.t("scripts.refresh"));
        refresh.setOnAction(e -> refresh());
        MenuItem reveal = new MenuItem(I18n.t("scripts.reveal"));
        reveal.setOnAction(e -> reveal());
        return new ContextMenu(openItem, new SeparatorMenuItem(), newScript, newFolder, rename, delete,
                new SeparatorMenuItem(), refresh, reveal);
    }

    /** Chiede il nome e crea uno script vuoto nella cartella selezionata, poi lo apre. */
    public void newScript() {
        String title = I18n.t("scripts.new");
        Path dir = targetDir();
        suggest(title, dir, "script", ".sql", suggested -> ask(title, I18n.t("scripts.name"), suggested)
                .map(ScriptsPane::withSql)
                .ifPresent(name -> files(title, () -> Files.createFile(dir.resolve(name)), file -> {
                    scripts.created(file);
                    refresh();
                    open.accept(file);
                })));
    }

    private void newFolder() {
        String title = I18n.t("scripts.newFolder");
        Path dir = targetDir();
        suggest(title, dir, I18n.t("scripts.defaultFolder"), "",
                suggested -> ask(title, I18n.t("scripts.name"), suggested)
                        .ifPresent(name -> files(title, () -> Files.createDirectory(dir.resolve(name)), created -> {
                            scripts.created(created);
                            refresh();
                        })));
    }

    private void rename() {
        Optional<ScriptFolder.Entry> s = scripts.selected();
        if (s.isEmpty()) {
            return;
        }
        String title = I18n.t("scripts.rename");
        Path p = s.get().path();
        boolean dir = s.get().directory();
        ask(title, I18n.t("scripts.name"), p.getFileName().toString())
                .map(n -> dir ? n : withSql(n)).filter(n -> !n.equals(p.getFileName().toString()))
                .ifPresent(name -> {
                    Runnable saved = pendingSaves(p);
                    files(title, () -> {
                        saved.run();
                        return Files.move(p, p.resolveSibling(name));
                    }, target -> {
                        relocated.accept(p, target);
                        scripts.renamed(p, target);
                        refresh();
                    });
                });
    }

    private void delete() {
        Optional<Path> s = selected();
        if (s.isEmpty()) {
            return;
        }
        Path p = s.get();
        if (!Fx.confirm(I18n.t("scripts.delete"), I18n.t("scripts.deleteConfirm", p.getFileName()))) {
            return;
        }
        Runnable saved = pendingSaves(p);
        CompletableFuture<Boolean> trashed = CompletableFuture.supplyAsync(() -> {
            saved.run();
            return moveToTrash(p);
        }, app.background());
        Fx.on(trashed, ok -> {
            if (!ok) {
                if (!Fx.confirm(I18n.t("scripts.delete"), I18n.t("scripts.noTrash", p.getFileName()))) {
                    return;
                }
                files(I18n.t("scripts.delete"), () -> {
                    Files.delete(p);
                    return p;
                }, deleted -> {
                    relocated.accept(p, null);
                    refresh();
                });
                return;
            }
            relocated.accept(p, null);
            refresh();
        }, e -> Fx.error(I18n.t("scripts.delete"), e));
    }

    /** Sposta nel cestino del sistema; falso se il sistema non ha un cestino raggiungibile da Java. */
    private static boolean moveToTrash(Path p) {
        try {
            if (!java.awt.Desktop.isDesktopSupported()) {
                return false;
            }
            java.awt.Desktop d = java.awt.Desktop.getDesktop();
            return d.isSupported(java.awt.Desktop.Action.MOVE_TO_TRASH) && d.moveToTrash(p.toFile());
        } catch (RuntimeException | Error e) {
            LOG.info("Cestino non disponibile: {}", e.toString());
            return false;
        }
    }

    private void reveal() {
        Path f = app.scriptsFolder();
        files(I18n.t("scripts.reveal"), () -> {
            Files.createDirectories(f);
            app.platform().desktop().open(f);
            return f;
        }, opened -> { });
    }

    private static Optional<String> ask(String title, String label, String value) {
        TextInputDialog d = new TextInputDialog(value);
        d.initOwner(Fx.owner());
        d.setTitle(title);
        d.setHeaderText(title);
        d.setContentText(label);
        return d.showAndWait().map(String::strip).filter(n -> {
            if (!validName(n)) {
                Fx.error(title, I18n.t("scripts.badName", n));
                return false;
            }
            return true;
        });
    }

    /** Vero per un nome di file accettabile: non vuoto, senza separatori, senza «..». */
    public static boolean validName(String name) {
        return name != null && !name.isBlank() && !name.contains("/") && !name.contains("\\")
                && !name.equals(".") && !name.equals("..") && !name.startsWith(".");
    }

    /** Il nome con l'estensione {@code .sql}, aggiunta se manca. */
    public static String withSql(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".sql") ? name : name + ".sql";
    }

    /** Un nome libero in {@code dir}: {@code base.ext}, poi {@code base-2.ext} e così via. */
    public static String uniqueName(Path dir, String base, String ext) {
        String name = base + ext;
        for (int i = 2; Files.exists(dir.resolve(name)); i++) {
            name = base + "-" + i + ext;
        }
        return name;
    }

    private final class TreeAdapter implements ScriptTree.View {
        @Override
        public TreeItem<ScriptFolder.Entry> root() {
            return tree.getRoot();
        }

        @Override
        public TreeItem<ScriptFolder.Entry> selected() {
            return tree.getSelectionModel().getSelectedItem();
        }

        @Override
        public void show(TreeItem<ScriptFolder.Entry> root) {
            tree.setRoot(root);
        }

        @Override
        public void select(TreeItem<ScriptFolder.Entry> item) {
            tree.getSelectionModel().select(item);
            int row = tree.getRow(item);
            if (row >= 0) {
                tree.scrollTo(row);
            }
        }
    }

    private final class ScriptCell extends TreeCell<ScriptFolder.Entry> {
        {
            // La riga è fatta di icone ed etichette: il lettore di schermo ne legge i testi.
            deer.client.app.ui.A11y.readGraphic(this);
        }

        @Override
        protected void updateItem(ScriptFolder.Entry entry, boolean empty) {
            super.updateItem(entry, empty);
            if (empty || entry == null) {
                setText(null);
                setGraphic(null);
                return;
            }
            setText(entry.name());
            javafx.scene.Node icon = Icons.get(entry.directory() ? Icon.FOLDER : Icon.SQL_EDITOR);
            Label mark = git.mark(entry.path());
            setGraphic(mark == null ? icon : new HBox(4, icon, mark));
        }
    }
}
