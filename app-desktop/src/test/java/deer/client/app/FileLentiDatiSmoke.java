package deer.client.app;

import deer.client.app.notes.NoteDialog;
import deer.client.app.objects.ErDiagramTab;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.app.transfer.DataFilesDialog;
import deer.client.app.transfer.DataMenu;
import deer.client.app.transfer.FederationDialog;
import deer.client.app.transfer.LocalEngine;
import deer.client.app.widgets.ErDiagramPane;
import deer.client.app.widgets.ErDiagramView;
import deer.client.core.ConnectionProfile;
import deer.client.db.DriverSource;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.platform.common.DirectoryResolver;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Il modo «file-lenti-dati»: quanto si ferma il thread JavaFX con il
 * menu di una connessione, le copie locali, la scheda Dati e le chiavi
 * virtuali, il diagramma ER, una nota, la creazione di una query federata e la
 * rilettura dei file di dati. La lentezza la mette {@code scripts/slow-open.c}
 * in {@code LD_PRELOAD}; senza, il modo dà i tempi di confronto. Il menu si
 * costruisce con {@code DataMenu.connectionItems}, come al clic destro; il
 * resto passa dalle finestre vere. L'elenco di una cartella non si misura:
 * la libreria rallenta le aperture dei file, non la lettura delle cartelle.
 */
final class FileLentiDatiSmoke {
    private static final String CONNECTION = "smoke-sqlite";

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final Consumer<Boolean> done;
    private final List<String> failures = new CopyOnWriteArrayList<>();

    FileLentiDatiSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile,
            Consumer<Boolean> done) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.done = done;
    }

    /** I file, prima che l'applicazione parta. */
    static void prepare() throws IOException {
        Path config = DirectoryResolver.resolve().config();
        Path data = DirectoryResolver.resolve().data();
        Files.createDirectories(config);
        Files.createDirectories(data);
        // Una seconda connessione: la query federata ne vuole almeno due.
        Path connections = config.resolve("connections.json");
        String json = Files.readString(connections);
        int from = json.indexOf('{', json.indexOf('['));
        int to = json.lastIndexOf(']');
        String second = json.substring(from, to).replace(CONNECTION, "seconda-sqlite")
                .replace("Negozio (SQLite)", "Seconda (SQLite)");
        Files.writeString(connections, json.substring(0, to) + "," + second + json.substring(to));
        Files.writeString(config.resolve("local-data.json"), "{\"federations\":[{\"profileId\":\"" + CONNECTION
                + "\",\"sources\":[\"seconda-sqlite\"],\"copies\":[{\"schema\":\"s\",\"table\":\"seminata\","
                + "\"sourceProfileId\":\"seconda-sqlite\",\"sql\":\"SELECT 1\",\"rowLimit\":0,"
                + "\"takenAt\":\"2026-01-01 10:00\",\"rows\":1}]}]}");
        Files.writeString(config.resolve("er-layouts.json"), "{\"layouts\":{\"" + CONNECTION
                + "||\":{\"tables\":{},\"notes\":[{\"id\":\"seminata\",\"text\":\"seminata\",\"x\":10,\"y\":10}]}}}");
        Files.writeString(data.resolve("virtual-keys.json"), "{\"connections\":{\"" + CONNECTION
                + "\":{\"keys\":[{\"schema\":\"\",\"table\":\"ordini\",\"columns\":[\"id\"],\"refSchema\":\"\","
                + "\"refTable\":\"clienti\",\"refColumns\":[\"id\"]}],\"dictionaries\":{}}}}");
    }

    void run() {
        Thread.ofPlatform().daemon().name("file-lenti-dati").start(() -> {
            try {
                steps();
            } catch (Exception e) {
                e.printStackTrace();
                failures.add(e.toString());
            }
            System.out.println("SMOKE file-lenti-dati: problemi=" + failures);
            Platform.runLater(() -> done.accept(failures.isEmpty()));
        });
    }

    private void steps() throws Exception {
        slowdown();
        Path config = app.platform().directories().config();
        Path data = app.platform().directories().data();
        // Largo: la barra della scheda Dati non deve nascondere «Altro».
        fx(() -> {
            stage.setWidth(1600);
            return null;
        });
        sleep(4);
        menu();
        copies();
        virtualKeys(data);
        diagram(config);
        note(config);
        federation(config);
        reload(config);
    }

    private void menu() throws Exception {
        List<MenuItem> items = new ArrayList<>();
        measure("menu della connessione: clic destro",
                () -> items.addAll(DataMenu.connectionItems(app, profile, () -> { })), 5);
        check(await(() -> fx(() -> items.stream().anyMatch(i -> i.isVisible() && i.getText() != null
                && i.getText().startsWith(I18n.t("federation.copies"))))), "il menu non ha «Copie locali»");
    }

    private void copies() throws Exception {
        measure("copie locali: apertura", () -> FederationDialog.showCopies(app, profile, () -> { }), 5);
        Stage dialog = window(I18n.t("federation.copies"));
        TableView<?> table = node(dialog, TableView.class, t -> true);
        check(await(() -> fx(() -> table.getItems().size() == 1)), "le copie locali non sono quelle del file");
        close(dialog);
    }

    private void virtualKeys(Path data) throws Exception {
        MetaNode orders = new MetaNode(MetaKind.TABLE, "ordini", null, null, null, null, "", false);
        measure("scheda Dati: apertura (prima lettura delle chiavi virtuali)",
                () -> window.openObject(profile, orders, ObjectEditorTab.Page.DATA), 10);
        MenuButton more = node(stage, MenuButton.class, b -> b.getItems().stream()
                .anyMatch(i -> I18n.t("grid.vkey.menu").equals(i.getText())));
        MenuItem open = fx(() -> more.getItems().stream()
                .filter(i -> I18n.t("grid.vkey.menu").equals(i.getText())).findFirst().orElseThrow());
        Platform.runLater(open::fire);
        Stage dialog = window(I18n.t("grid.vkey.title"));
        ListView<?> existing = list(dialog, "grid.vkey.existing");
        check(await(() -> fx(() -> existing.getItems().size() == 1)), "manca la chiave virtuale del file");
        ListView<?> from = list(dialog, "grid.vkey.columns");
        ComboBox<?> target = node(dialog, ComboBox.class, c -> I18n.t("grid.vkey.target")
                .equals(c.getAccessibleText()));
        ListView<?> to = list(dialog, "grid.vkey.targetColumns");
        fx(() -> {
            from.getSelectionModel().select(from.getItems().stream()
                    .map(Object::toString).toList().indexOf("cliente_id"));
            for (int i = 0; i < target.getItems().size(); i++) {
                if (target.getItems().get(i) instanceof TableInfo t && t.table().name().equals("clienti")) {
                    target.getSelectionModel().select(i);
                }
            }
            to.getSelectionModel().clearSelection();
            to.getSelectionModel().select(to.getItems().stream().map(Object::toString).toList().indexOf("id"));
            return null;
        });
        Button add = node(dialog, Button.class, b -> I18n.t("grid.vkey.add").equals(b.getText()));
        measure("chiavi virtuali: aggiunta", add::fire, 5);
        check(await(() -> Files.readString(data.resolve("virtual-keys.json")).contains("cliente_id")),
                "virtual-keys.json non è stato riscritto");
        close(dialog);
    }

    private void diagram(Path config) throws Exception {
        measure("diagramma ER: prima apertura", () -> window.openErDiagram(profile, null, null), 10);
        check(await(() -> fx(() -> er() != null && er().editMode().isPresent())), "il diagramma non si apre");
        ErDiagramView view = fx(() -> ((ErDiagramPane) er().getContent()).getView());
        check(await(() -> fx(() -> view.getNotes().stream().anyMatch(n -> "seminata".equals(n.text())))),
                "il diagramma non ha la nota di er-layouts.json");
        measure("diagramma ER: cinque modifiche di seguito", () -> {
            for (int i = 0; i < 5; i++) {
                view.addNote("modifica " + i);
            }
        }, 10);
        check(await(() -> Files.readString(config.resolve("er-layouts.json")).contains("modifica 4")),
                "er-layouts.json non ha l'ultima modifica");
    }

    private void note(Path config) throws Exception {
        // Cambiato adesso: la finestra lo deve riaprire, non bastano le note in memoria.
        Files.writeString(config.resolve("notes.json"), "{\"format\":1,\"connections\":{}}");
        NoteDialog[] opened = new NoteDialog[1];
        measure("nota: apertura della finestra", () -> opened[0] = NoteDialog.open(app, profile, null), 6);
        fx(() -> {
            opened[0].textArea().setText("Nota di misura.");
            return null;
        });
        measure("nota: salvataggio", () -> opened[0].pressSave(), 6);
        check(await(() -> Files.readString(config.resolve("notes.json")).contains("Nota di misura.")),
                "notes.json non ha la nota");
    }

    private void federation(Path config) throws Exception {
        engine();
        Platform.runLater(() -> FederationDialog.create(app,
                new DataFilesDialog.Host(() -> { }, (p, sql) -> { })));
        Stage dialog = window(I18n.t("federation.new"));
        node(dialog, CheckBox.class, c -> true);
        fx(() -> {
            all(dialog.getScene().getRoot(), CheckBox.class).forEach(c -> c.setSelected(true));
            return null;
        });
        DialogPane pane = fx(() -> (DialogPane) dialog.getScene().getRoot());
        Button create = fx(() -> (Button) pane.lookupButton(pane.getButtonTypes().stream()
                .filter(t -> t.getButtonData().isDefaultButton()).findFirst().orElseThrow()));
        measure("query federata: creazione", create::fire, 12);
        // La prova parte con una sola query federata: la seconda è quella appena creata.
        check(await(() -> Files.readString(config.resolve("local-data.json")).split("\"profileId\"", -1).length > 2),
                "local-data.json non ha la query federata");
        Stage importing = window(I18n.t("federation.import"));
        close(importing);
    }

    private void reload(Path config) throws Exception {
        Path folder = Files.createDirectories(config.resolveSibling("dati-di-misura"));
        Files.writeString(folder.resolve("clienti.csv"), "id;nome\n1;Ada\n");
        LocalEngine.Engine engine = LocalEngine.find(app).orElseThrow();
        ConnectionProfile files = fx(() -> DataFilesDialog.create(app, engine, "misura",
                List.of(folder.resolve("clienti.csv")), folder)).get(120, TimeUnit.SECONDS).profile();
        Files.writeString(folder.resolve("ordini.csv"), "id;totale\n1;2\n");
        // Il menu si riapre sulla connessione nuova, come farebbe l'utente.
        List<MenuItem> items = fx(() -> DataMenu.connectionItems(app, files, () -> { }));
        check(await(() -> fx(() -> items.stream().anyMatch(i -> i.isVisible()
                && I18n.t("datafiles.reload").equals(i.getText())))), "il menu non ha la rilettura");
        measure("file di dati: rilettura", () -> DataFilesDialog.reload(app, files, () -> { }), 15);
        check(await(() -> Files.readString(config.resolve("local-data.json")).contains("ordini.csv")),
                "la rilettura non ha ricordato il file nuovo");
        close(window(I18n.t("datafiles.reload")));
    }

    /** Il jar del driver del motore locale nella libreria, come dopo un download accettato. */
    private void engine() throws Exception {
        LocalEngine.Engine engine = LocalEngine.find(app).orElseThrow();
        var artifact = ((DriverSource.Download) engine.plugin().driverSource()).artifact();
        Path target = app.drivers().jarOf(artifact);
        if (!Files.exists(target)) {
            Path jar = Path.of(Class.forName("org.duckdb.DuckDBDriver", false, getClass().getClassLoader())
                    .getProtectionDomain().getCodeSource().getLocation().toURI());
            Files.createDirectories(target.getParent());
            Files.copy(jar, target);
        }
        check(app.drivers().isReady(engine.plugin().driverSource()), "driver del motore locale non pronto");
    }

    private ErDiagramTab er() {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (var t : ((TabPane) n).getTabs()) {
                if (t instanceof ErDiagramTab er) {
                    return er;
                }
            }
        }
        return null;
    }

    /** Con la libreria in LD_PRELOAD l'attesa si deve vedere, o la misura non vale. */
    private void slowdown() throws IOException {
        Path probe = app.platform().directories().config().resolve("prova-local-data.json");
        Files.writeString(probe, "{}");
        long start = System.nanoTime();
        Files.readString(probe);
        long open = (System.nanoTime() - start) / 1_000_000;
        Files.delete(probe);
        System.out.println("SMOKE file-lenti-dati: open di prova " + open + " ms");
        if (System.getenv("LD_PRELOAD") != null && System.getenv("DEER_SLOW") != null) {
            check(open >= 900, "LD_PRELOAD c'è ma l'open non è rallentata");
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

    /** Tutti i nodi di quel tipo, anche dentro barre degli strumenti e riquadri a scorrimento. */
    private static <T> List<T> all(Parent root, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Node child : root.getChildrenUnmodifiable()) {
            if (type.isInstance(child)) {
                out.add(type.cast(child));
            }
            if (child instanceof Parent parent) {
                out.addAll(all(parent, type));
            }
        }
        return out;
    }

    private static <T> T node(Stage window, Class<T> type, java.util.function.Predicate<T> wanted) throws Exception {
        Supplier<T> find = () -> all(window.getScene().getRoot(), type).stream().filter(wanted).findFirst()
                .orElse(null);
        if (!await(() -> fx(find) != null)) {
            throw new IllegalStateException("in «" + fx(window::getTitle) + "» manca un " + type.getSimpleName());
        }
        return fx(find);
    }

    private static ListView<?> list(Stage window, String key) throws Exception {
        return node(window, ListView.class, l -> I18n.t(key).equals(l.getAccessibleText()));
    }

    /** Chiude la finestra; di un dialogo preme «Annulla» o «Chiudi». */
    private static void close(Stage window) throws Exception {
        fx(() -> {
            if (window.getScene().getRoot() instanceof DialogPane pane) {
                ButtonType last = pane.getButtonTypes().stream().filter(t -> t.getButtonData().isCancelButton())
                        .findFirst().orElse(pane.getButtonTypes().getFirst());
                ((Button) pane.lookupButton(last)).fire();
            } else {
                window.close();
            }
            return null;
        });
        sleep(1);
    }

    /** Riprova finché la condizione è vera, per 30 s al più: ciò che va in sottofondo arriva dopo. */
    private static boolean await(Callable<Boolean> condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (true) {
            try {
                if (condition.call()) {
                    return true;
                }
            } catch (IOException e) {
                // Il file può non esserci ancora.
            }
            if (System.nanoTime() > end) {
                return false;
            }
            sleep(0.2);
        }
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
