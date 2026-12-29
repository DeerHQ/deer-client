package deer.client.app;

import deer.client.app.editor.FavoritesUi;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.navigator.NavValue;
import deer.client.core.ConnectionProfile;
import deer.client.platform.common.DirectoryResolver;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.DialogPane;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.input.ContextMenuEvent;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Il modo «file-lenti-preferiti»: quanto si ferma il thread JavaFX con
 * preferiti, modelli SQL, segnalibri, filtri e attività salvate su file lenti.
 * La lentezza la mette {@code scripts/slow-open.c} in {@code LD_PRELOAD};
 * senza, il modo dà i tempi di confronto. Le azioni passano dai menu e dalle
 * finestre vere.
 */
final class FileLentiPreferitiSmoke {
    private static final String FAVORITES = "favorites.json";
    private static final String TEMPLATES = "sql-templates.json";
    private static final String NAVIGATOR = "navigator.json";
    private static final String TASKS = "tasks.json";
    private static final String TABLE = "ordini";
    private static final String SAVED = "Salvata dalla misura";
    private static final String TASK = "Attivita di prova";
    private static final String NEW_TASK = "Esportata dalla misura";

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final Consumer<Boolean> done;
    private final List<String> failures = new ArrayList<>();
    /** I dialoghi già visti: si aspetta sempre quello nuovo. Si usa dal thread JavaFX. */
    private final Set<Window> seen = new HashSet<>();
    private Parent root;

    FileLentiPreferitiSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile,
            Consumer<Boolean> done) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.done = done;
    }

    /**
     * I file, prima che nasca l'{@code AppContext}: ciò che legge all'avvio,
     * come i modelli SQL, deve trovarli già lì.
     */
    static void prepare() throws IOException {
        Path config = DirectoryResolver.resolve().config();
        Files.createDirectories(config);
        favorites(config, "Prima preferita");
        Files.writeString(config.resolve(TEMPLATES), "{\"format\":1,\"templates\":[{\"name\":\"provat\","
                + "\"description\":\"di prova\",\"text\":\"SELECT 1\"}]}");
        Files.writeString(config.resolve(NAVIGATOR), "{\"bookmarks\":[],\"filters\":{}}");
        Files.writeString(config.resolve(TASKS), "{\"format\":1,\"tasks\":[{\"name\":\"" + TASK
                + "\",\"kind\":\"EXPORT\",\"sourceProfileId\":\"smoke-sqlite\",\"tables\":[{\"name\":\"" + TABLE
                + "\"}],\"format\":\"CSV\",\"folder\":\"/tmp\",\"targetProfileId\":\"\",\"targetCatalog\":\"\","
                + "\"targetSchema\":\"\",\"createMissing\":false,\"batchSize\":500}]}");
    }

    private static void favorites(Path config, String name) throws IOException {
        Files.writeString(config.resolve(FAVORITES), "{\"format\":1,\"favorites\":[{\"id\":\"f1\",\"name\":\""
                + name + "\",\"description\":\"\",\"sql\":\"SELECT 1\",\"connectionId\":null}]}");
    }

    void run() {
        Thread.ofPlatform().daemon().name("file-lenti-preferiti").start(() -> {
            try {
                steps();
            } catch (Exception e) {
                e.printStackTrace();
                failures.add(e.toString());
            }
            System.out.println("SMOKE file-lenti-preferiti: problemi=" + failures);
            Platform.runLater(() -> done.accept(failures.isEmpty()));
        });
    }

    private void steps() throws Exception {
        slowdown();
        Path config = app.platform().directories().config();
        root = fx(() -> stage.getScene().getRoot());
        CompletableFuture<Void> expanded = new CompletableFuture<>();
        Platform.runLater(() -> UiSmoke.expand(root, List.of("Prove", profile.name(), I18n.t("nav.folder.tables"),
                TABLE), 0, null, () -> expanded.complete(null)));
        expanded.get(60, TimeUnit.SECONDS);
        sleep(4);
        favoriteQueries(config);
        templates(config);
        bookmarksAndFilter(config);
        savedTasks(config);
    }

    private void favoriteQueries(Path config) throws Exception {
        // Il file cambia da fuori e le preferite lette si dimenticano, come dopo un «git pull».
        favorites(config, "Seconda preferita");
        Menu menu = fx(() -> menuBar().getMenus().stream()
                .filter(m -> plain(m).equals(I18n.t("favorites.menu"))).findFirst().orElseThrow());
        fx(() -> {
            FavoritesUi.reload(app);
            return null;
        });
        measure("preferiti: menu, prima apertura", menu::show, 6);
        check(await(() -> fx(() -> item(menu.getItems(), "Seconda preferita") != null)),
                "il menu non mostra la preferita del file");
        fx(() -> {
            menu.hide();
            return null;
        });

        Platform.runLater(() -> window.openEditor(profile, "SELECT * FROM " + TABLE, true));
        sleep(6);
        MenuItem save = fx(() -> item(((SqlEditorTab) window.editorTabs().getSelectionModel().getSelectedItem())
                .code().getContextMenu().getItems(), I18n.t("writing.menu.saveFavorite")));
        Platform.runLater(save::fire);
        DialogPane form = dialog(p -> p.getStyleClass().contains("favorite-dialog"));
        Button ok = fx(() -> {
            ((TextField) form.lookup(".text-field")).setText(SAVED);
            return (Button) form.lookupButton(ButtonType.OK);
        });
        measure("preferiti: salva come preferita", ok::fire, 6);
        check(await(() -> Files.readString(config.resolve(FAVORITES)).contains(SAVED)),
                "la preferita nuova non è in " + FAVORITES);

        fx(() -> {
            menu.show();
            return null;
        });
        check(await(() -> fx(() -> item(menu.getItems(), I18n.t("favorites.manage")) != null)), "manca «Gestisci»");
        fx(() -> {
            MenuItem manage = item(menu.getItems(), I18n.t("favorites.manage"));
            menu.hide();
            manage.fire();
            return null;
        });
        Stage manager = window(I18n.t("favorites.title"));
        ListView<?> list = node(manager, ".list-view", ListView.class, l -> true);
        check(await(() -> fx(() -> select(list, SAVED))), "nella finestra manca la preferita salvata");
        Button delete = button(manager, I18n.t("favorites.delete"));
        Platform.runLater(delete::fire);
        Button confirm = confirm();
        measure("preferiti: eliminazione", confirm::fire, 6);
        check(await(() -> !Files.readString(config.resolve(FAVORITES)).contains(SAVED)),
                "la preferita eliminata è ancora in " + FAVORITES);
        close(manager);
    }

    private void templates(Path config) throws Exception {
        MenuItem open = fx(() -> menuItem(I18n.t("menu.templates")));
        measure("modelli SQL: prima apertura della finestra", open::fire, 6);
        DialogPane pane = dialog(p -> p.getStyleClass().contains("sql-templates"));
        check(await(() -> fx(() -> pane.lookupAll(".text-field").stream()
                .anyMatch(n -> "provat".equals(((TextField) n).getText())))),
                "la finestra non mostra il modello del file");
        Button save = fx(() -> {
            // Il secondo campo è la descrizione del modello scelto.
            pane.lookupAll(".text-field").stream().map(TextField.class::cast)
                    .filter(f -> "di prova".equals(f.getText())).findFirst().orElseThrow().setText("modificata");
            ButtonType type = pane.getButtonTypes().stream()
                    .filter(t -> I18n.t("features.templates.save").equals(t.getText())).findFirst().orElseThrow();
            return (Button) pane.lookupButton(type);
        });
        measure("modelli SQL: salva", save::fire, 6);
        check(await(() -> Files.readString(config.resolve(TEMPLATES)).contains("modificata")),
                "il modello modificato non è in " + TEMPLATES);
    }

    private void bookmarksAndFilter(Path config) throws Exception {
        Predicate<NavValue> table = v -> v instanceof NavValue.Meta m && TABLE.equals(m.node().name());
        MenuItem add = navigatorItem(table, I18n.t("navigator.addBookmark"));
        measure("segnalibri: aggiungi", () -> fire(add), 6);
        check(await(() -> Files.readString(config.resolve(NAVIGATOR)).contains(TABLE)),
                "il segnalibro non è in " + NAVIGATOR);
        MenuItem remove = navigatorItem(table, I18n.t("navigator.removeBookmark"));
        measure("segnalibri: togli", () -> fire(remove), 6);
        check(await(() -> !Files.readString(config.resolve(NAVIGATOR)).contains(TABLE)),
                "il segnalibro è ancora in " + NAVIGATOR);

        MenuItem filter = navigatorItem(v -> v instanceof NavValue.Connection, I18n.t("navigator.filterEdit"));
        Platform.runLater(() -> fire(filter));
        DialogPane pane = dialog(p -> p.lookupAll(".text-field").size() == 4);
        Button ok = fx(() -> {
            // Il terzo campo: le tabelle da includere.
            ((TextField) List.copyOf(pane.lookupAll(".text-field")).get(2)).setText(TABLE);
            return (Button) pane.lookupButton(ButtonType.OK);
        });
        measure("filtri di schemi e tabelle: salva", ok::fire, 6);
        check(await(() -> Files.readString(config.resolve(NAVIGATOR)).contains("includeTables")
                && Files.readString(config.resolve(NAVIGATOR)).contains(TABLE)),
                "il filtro non è in " + NAVIGATOR);
    }

    private void savedTasks(Path config) throws Exception {
        MenuItem open = fx(() -> menuItem(I18n.t("menu.savedTasks")));
        measure("attività salvate: apertura della finestra", open::fire, 6);
        Stage tasks = window(I18n.t("tools.tasks.title"));
        TableView<?> table = node(tasks, ".table-view", TableView.class, t -> true);
        check(await(() -> fx(() -> !table.getItems().isEmpty())), "la finestra non mostra l'attività del file");
        fx(() -> {
            table.getSelectionModel().select(0);
            return null;
        });
        Button delete = button(tasks, I18n.t("tools.tasks.delete"));
        Platform.runLater(delete::fire);
        Button confirm = confirm();
        measure("attività salvate: eliminazione", confirm::fire, 6);
        check(await(() -> !Files.readString(config.resolve(TASKS)).contains(TASK)),
                "l'attività eliminata è ancora in " + TASKS);
        close(tasks);

        // «Esporta più tabelle» prende la connessione dalla selezione del navigator.
        MenuItem export = fx(() -> menuItem(I18n.t("menu.multiExport")));
        Platform.runLater(export::fire);
        Stage exporter = window(I18n.t("tools.export.title", profile.name()));
        ListView<?> tables = node(exporter, ".list-view", ListView.class, l -> l.getParent() != null);
        check(await(() -> fx(() -> !tables.getItems().isEmpty())), "l'export non elenca le tabelle");
        Button all = button(exporter, I18n.t("tools.tables.all"));
        Button saveAs = button(exporter, I18n.t("tools.tasks.saveAs"));
        TextField folder = node(exporter, ".text-field", TextField.class,
                f -> !(f.getParent() instanceof javafx.scene.control.ComboBoxBase));
        fx(() -> {
            all.fire();
            folder.setText(config.toString());
            return null;
        });
        Platform.runLater(saveAs::fire);
        DialogPane name = dialog(p -> p.lookup(".text-field") != null);
        Button ok = fx(() -> {
            ((TextField) name.lookup(".text-field")).setText(NEW_TASK);
            return (Button) name.lookupButton(ButtonType.OK);
        });
        measure("attività salvate: salva da «Esporta più tabelle»", ok::fire, 6);
        check(await(() -> Files.readString(config.resolve(TASKS)).contains(NEW_TASK)),
                "l'attività salvata non è in " + TASKS);
        String before = Files.readString(config.resolve(TASKS));
        fx(() -> {
            folder.setText(config.getParent().toString());
            return null;
        });
        Platform.runLater(saveAs::fire);
        DialogPane again = dialog(p -> p.lookup(".text-field") != null);
        Button same = fx(() -> {
            ((TextField) again.lookup(".text-field")).setText(NEW_TASK);
            return (Button) again.lookupButton(ButtonType.OK);
        });
        Platform.runLater(same::fire);
        DialogPane question = dialog(p -> I18n.t("tools.tasks.replace", NEW_TASK).equals(p.getHeaderText()));
        Platform.runLater(((Button) question.lookupButton(ButtonType.CANCEL))::fire);
        check(await(() -> fx(() -> question.getScene() == null
                || !question.getScene().getWindow().isShowing()))
                && Files.readString(config.resolve(TASKS)).equals(before),
                "un'attività omonima è stata sostituita senza conferma");
        close(exporter);
    }

    /** La voce del menu contestuale del navigator, aperto sul primo nodo che va bene fuori dai segnalibri. */
    private MenuItem navigatorItem(Predicate<NavValue> node, String text) throws Exception {
        sleep(1);
        fx(() -> {
            TreeCell<?> cell = root.lookupAll(".tree-cell").stream().map(n -> (TreeCell<?>) n)
                    .filter(c -> !c.isEmpty() && c.getTreeItem() != null)
                    .filter(c -> c.getTreeItem().getValue() instanceof NavValue v && node.test(v))
                    .filter(c -> !bookmark(c.getTreeItem())).findFirst().orElseThrow();
            Point2D at = cell.localToScreen(10, 5);
            Event.fireEvent(cell, new ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED, 10, 5, at.getX(),
                    at.getY(), false, null));
            return null;
        });
        Supplier<MenuItem> find = () -> Window.getWindows().stream()
                .filter(w -> w instanceof ContextMenu && w.isShowing())
                .map(w -> item(((ContextMenu) w).getItems(), text)).filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
        if (!await(() -> fx(find) != null)) {
            throw new IllegalStateException("nel menu del navigator manca " + text);
        }
        return fx(find);
    }

    private static boolean bookmark(TreeItem<?> item) {
        return item.getParent() != null && item.getParent().getValue() instanceof NavValue.Bookmarks;
    }

    /** Sceglie la voce e chiude i menu contestuali, come un clic. */
    private static void fire(MenuItem item) {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w instanceof ContextMenu menu) {
                menu.hide();
            }
        }
        item.fire();
    }

    private MenuBar menuBar() {
        return (MenuBar) root.lookup(".menu-bar");
    }

    private MenuItem menuItem(String text) {
        MenuItem found = item(List.copyOf(menuBar().getMenus()), text);
        if (found == null) {
            throw new IllegalStateException("nella barra dei menu manca " + text);
        }
        return found;
    }

    private static MenuItem item(List<? extends MenuItem> items, String text) {
        for (MenuItem i : items) {
            if (i instanceof Menu menu) {
                MenuItem found = item(menu.getItems(), text);
                if (found != null) {
                    return found;
                }
            } else if (text.equals(plain(i))) {
                return i;
            }
        }
        return null;
    }

    /** Il testo senza il segno della lettera dei menu. */
    private static String plain(MenuItem item) {
        return item.getText() == null ? "" : item.getText().replace("_", "");
    }

    private static boolean select(ListView<?> list, String name) {
        for (int i = 0; i < list.getItems().size(); i++) {
            if (list.getItems().get(i).toString().contains(name)) {
                list.getSelectionModel().select(i);
                return true;
            }
        }
        return false;
    }

    /** Il dialogo nuovo che va bene; aspetta che compaia. */
    private DialogPane dialog(Predicate<DialogPane> test) throws Exception {
        Supplier<DialogPane> find = () -> {
            for (Window w : Window.getWindows()) {
                if (w.isShowing() && !seen.contains(w) && w.getScene().getRoot() instanceof DialogPane pane
                        && test.test(pane)) {
                    seen.add(w);
                    return pane;
                }
            }
            return null;
        };
        DialogPane[] found = new DialogPane[1];
        if (!await(() -> (found[0] = fx(find)) != null)) {
            throw new IllegalStateException("il dialogo atteso non è comparso");
        }
        return found[0];
    }

    /** Il pulsante «OK» della domanda aperta. */
    private Button confirm() throws Exception {
        DialogPane pane = dialog(p -> p.getButtonTypes().contains(ButtonType.OK)
                && !(p.getContent() instanceof TextArea));
        return fx(() -> (Button) pane.lookupButton(ButtonType.OK));
    }

    /** La finestra con quel titolo; aspetta che compaia. */
    private static Stage window(String title) throws Exception {
        Supplier<Stage> find = () -> Window.getWindows().stream().filter(Stage.class::isInstance)
                .map(Stage.class::cast).filter(s -> s.isShowing() && title.equals(s.getTitle()))
                .findFirst().orElse(null);
        if (!await(() -> fx(find) != null)) {
            throw new IllegalStateException("manca la finestra " + title);
        }
        return fx(find);
    }

    private static <T extends Node> T node(Stage window, String selector, Class<T> type, Predicate<T> test)
            throws Exception {
        Supplier<T> find = () -> window.getScene().getRoot().lookupAll(selector).stream().filter(type::isInstance)
                .map(type::cast).filter(test).findFirst().orElse(null);
        if (!await(() -> fx(find) != null)) {
            throw new IllegalStateException("in «" + fx(window::getTitle) + "» manca " + selector);
        }
        return fx(find);
    }

    private static Button button(Stage window, String text) throws Exception {
        return node(window, ".button", Button.class, b -> text.equals(b.getText()));
    }

    private static void close(Stage window) throws Exception {
        fx(() -> {
            window.close();
            return null;
        });
        sleep(1);
    }

    /** Con la libreria in LD_PRELOAD l'open rallentata si deve vedere, o la misura non vale. */
    private void slowdown() throws IOException {
        Path probe = app.platform().directories().config().resolve("prova-" + FAVORITES);
        Files.writeString(probe, "{}");
        long start = System.nanoTime();
        Files.readString(probe);
        long ms = (System.nanoTime() - start) / 1_000_000;
        Files.delete(probe);
        System.out.println("SMOKE file-lenti-preferiti: open di prova " + ms + " ms");
        if (System.getenv("LD_PRELOAD") != null && System.getenv("DEER_SLOW") != null) {
            check(ms >= 900, "LD_PRELOAD c'è ma l'open non è rallentata");
        }
    }

    /**
     * Fa l'azione sul thread JavaFX e stampa il fermo più lungo nei secondi che
     * seguono. Non aspetta la fine dell'azione: un dialogo la tiene aperta.
     */
    private void measure(String name, Runnable action, double seconds) throws Exception {
        AtomicBoolean running = new AtomicBoolean(true);
        AtomicLong longest = new AtomicLong();
        Thread probe = Thread.ofPlatform().daemon().start(() -> {
            while (running.get()) {
                long start = System.nanoTime();
                try {
                    fx(() -> null);
                    longest.accumulateAndGet((System.nanoTime() - start) / 1_000_000, Math::max);
                    Thread.sleep(5);
                } catch (Exception e) {
                    return;
                }
            }
        });
        sleep(0.5);
        Platform.runLater(action);
        sleep(seconds);
        running.set(false);
        probe.join();
        System.out.println("MISURA file-lenti | " + name + " | " + longest.get() + " ms");
    }

    /** Riprova finché la condizione è vera, per 30 s al più: ciò che va in sottofondo arriva dopo. */
    private static boolean await(Callable<Boolean> condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!condition.call()) {
            if (System.nanoTime() > end) {
                return false;
            }
            sleep(0.2);
        }
        return true;
    }

    private static <T> T fx(Supplier<T> supplier) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                result.complete(supplier.get());
            } catch (RuntimeException e) {
                result.completeExceptionally(e);
            }
        });
        return result.get(60, TimeUnit.SECONDS);
    }

    private void check(boolean ok, String problem) {
        if (!ok) {
            failures.add(problem);
        }
    }

    private static void sleep(double seconds) throws InterruptedException {
        Thread.sleep((long) (seconds * 1000));
    }
}
