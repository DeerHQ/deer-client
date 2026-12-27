package deer.client.app;

import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.platform.common.DirectoryResolver;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToolBar;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.stage.Stage;

/**
 * Il modo «file-lenti»: quanto si ferma il thread JavaFX quando note,
 * filtri della scheda dati e larghezza del cassetto stanno su file lenti. La
 * lentezza la mette {@code scripts/slow-open.c} in {@code LD_PRELOAD}; senza,
 * il modo dà i tempi di confronto. Per ogni azione un {@code runLater} di
 * controllo, ripetuto ogni 5 ms, dice l'attesa più lunga.
 */
final class FileLentiSmoke {
    private static final String NOTES = "notes.json";
    private static final String FILTERS = "grid-filters.json";
    private static final String DRAWER = "results-drawer.properties";
    private static final String TABLE = "ordini";
    private static final String DEFAULT_WHERE = "importo > 0";

    private static final int WIDTH = 420;
    /** Il divisore si mangia qualche pixel. */
    private static final int WIDTH_TOLERANCE = 10;

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final Consumer<Boolean> done;
    private final List<String> failures = new ArrayList<>();

    FileLentiSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile,
            Consumer<Boolean> done) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.done = done;
    }

    /** I tre file, prima che l'applicazione parta: senza file non c'è niente da leggere. */
    static void prepare() throws IOException {
        Path config = DirectoryResolver.resolve().config();
        Files.createDirectories(config);
        notes(config, "prima nota");
        Files.writeString(config.resolve(FILTERS), "{\"tables\":{\"smoke-sqlite|" + TABLE
                + "\":{\"where\":[],\"orderBy\":[],\"defaultFilter\":{\"where\":\"" + DEFAULT_WHERE
                + "\",\"orderBy\":\"\"}}}}");
        Files.writeString(config.resolve(DRAWER), "width=" + WIDTH + "\n");
    }

    private static void notes(Path config, String text) throws IOException {
        Files.writeString(config.resolve(NOTES), "{\"format\":1,\"connections\":{\"smoke-sqlite\":["
                + "{\"note\":\"" + text + "\"},{\"table\":\"clienti\",\"note\":\"" + text + "\"}]}}");
    }

    void run() {
        Thread.ofPlatform().daemon().name("file-lenti").start(() -> {
            try {
                steps();
            } catch (Exception e) {
                failures.add(e.toString());
            }
            System.out.println("SMOKE file-lenti: problemi=" + failures);
            Platform.runLater(() -> done.accept(failures.isEmpty()));
        });
    }

    private void steps() throws Exception {
        slowdown();
        Path config = app.platform().directories().config();
        Parent root = fx(() -> stage.getScene().getRoot());

        CompletableFuture<Void> expanded = new CompletableFuture<>();
        Platform.runLater(() -> UiSmoke.expand(root, List.of("Prove", profile.name(), I18n.t("nav.folder.tables"), TABLE), 0, null,
                () -> expanded.complete(null)));
        expanded.get(60, TimeUnit.SECONDS);
        sleep(4);
        // Il file cambia da fuori, come dopo un «git pull»; passati i 2 s il navigator si ridisegna.
        notes(config, "seconda nota");
        sleep(3);
        measure("note: navigator ridisegnato con il file cambiato",
                () -> ((TreeView<?>) root.lookup(".tree-view")).refresh());
        int marks = fx(() -> root.lookupAll(".nav-note-mark").size());
        check(marks > 0, "nel navigator non c'è il segno di nessuna nota");
        // Anche con le note vecchie il segno c'è: conta il testo nuovo, sulla tabella.
        check(await(() -> fx(() -> noteShown(root, "clienti", "seconda nota"))),
                "sulla tabella clienti non è arrivata la nota nuova");

        MetaNode node = new MetaNode(MetaKind.TABLE, TABLE, null, null, null, null, "", false);
        measure("filtri: apertura della scheda Dati", () ->
                window.openObject(profile, node, ObjectEditorTab.Page.DATA));
        ObjectEditorTab data = fx(() -> window.editorTabs().getTabs().stream()
                .filter(ObjectEditorTab.class::isInstance).map(ObjectEditorTab.class::cast).findFirst()
                .orElseThrow());
        String where = fx(() -> data.dataFilters().whereField().getText());
        check(DEFAULT_WHERE.equals(where), "il filtro predefinito non è nel campo WHERE: " + where);
        measure("filtri: lettura dei dati con una condizione nuova", () -> {
            data.dataFilters().whereField().setText("importo > 1");
            data.loadData();
        });
        // La condizione finisce nel file solo se la cronologia è stata usata; si scrive in sottofondo.
        check(await(() -> Files.readString(config.resolve(FILTERS)).contains("importo > 1")),
                "la condizione nuova non è in " + FILTERS);

        Platform.runLater(() -> window.openEditor(profile, "SELECT * FROM " + TABLE, true));
        sleep(6);
        ToggleButton value = fx(() -> find(window.editorTabs().getSelectionModel().getSelectedItem().getContent(),
                ToggleButton.class, b -> I18n.t("results.valuePanel").equals(b.getText())));
        check(value != null, "il pulsante del pannello del valore non si trova");
        if (value == null) {
            return;
        }
        // fire() accende il pannello e lo mette nel divisore: è lì che serve la larghezza.
        measure("cassetto: prima apertura", value::fire);
        SplitPane body = fx(() -> find(window.editorTabs().getSelectionModel().getSelectedItem().getContent(),
                SplitPane.class, s -> s.getItems().stream()
                        .anyMatch(n -> n.getClass().getSimpleName().equals("ResultsDrawer"))));
        check(body != null, "il cassetto non si è aperto");
        if (body == null) {
            return;
        }
        Region drawer = fx(() -> (Region) body.getItems().stream()
                .filter(n -> n.getClass().getSimpleName().equals("ResultsDrawer")).findFirst().orElseThrow());
        boolean wide = await(() -> fx(() -> Math.abs(drawer.getWidth() - WIDTH) <= WIDTH_TOLERANCE));
        check(wide, "il cassetto non ha la larghezza scritta nel file: " + fx(drawer::getWidth));
        String before = Files.readString(config.resolve(DRAWER));
        measure("cassetto: larghezza trascinata", () -> {
            double position = body.getDividers().getLast().getPosition();
            body.setDividerPositions(position - 0.1);
        });
        check(!before.equals(Files.readString(config.resolve(DRAWER))), "la larghezza nuova non è stata scritta");
    }

    /** Con la libreria in LD_PRELOAD l'open rallentata si deve vedere, o la misura non vale. */
    private void slowdown() throws IOException {
        Path probe = app.platform().directories().config().resolve("prova-" + NOTES);
        Files.writeString(probe, "{}");
        long start = System.nanoTime();
        Files.readString(probe);
        long ms = (System.nanoTime() - start) / 1_000_000;
        Files.delete(probe);
        System.out.println("SMOKE file-lenti: open di prova " + ms + " ms");
        if (System.getenv("LD_PRELOAD") != null && System.getenv("DEER_SLOW") != null) {
            check(ms >= 900, "LD_PRELOAD c'è ma l'open non è rallentata");
        }
    }

    /** Fa l'azione sul thread JavaFX e stampa il fermo più lungo nei secondi che seguono. */
    private void measure(String name, Runnable action) throws Exception {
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
        fx(() -> {
            action.run();
            return null;
        });
        sleep(8);
        running.set(false);
        probe.join();
        System.out.println("MISURA file-lenti | " + name + " | " + longest.get() + " ms");
    }

    /** Vero se il testo è nella cella della tabella o nel suo suggerimento. */
    private static boolean noteShown(Parent root, String table, String text) {
        return root.lookupAll(".tree-cell").stream().map(TreeCell.class::cast)
                .filter(c -> c.getGraphic() instanceof HBox box && labels(box).anyMatch(table::equals))
                .anyMatch(c -> c.getTooltip() != null && c.getTooltip().getText().contains(text)
                        || labels((HBox) c.getGraphic()).anyMatch(t -> t.contains(text)));
    }

    private static Stream<String> labels(HBox box) {
        return box.getChildren().stream().filter(Label.class::isInstance).map(n -> ((Label) n).getText());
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

    /** Il primo nodo del tipo dato che va bene, anche tra le voci delle barre finite nel menu. */
    private static <T> T find(Node node, Class<T> type, java.util.function.Predicate<T> test) {
        if (type.isInstance(node) && test.test(type.cast(node))) {
            return type.cast(node);
        }
        List<Node> children = node instanceof ToolBar bar ? bar.getItems()
                : node instanceof SplitPane split ? split.getItems()
                : node instanceof Parent parent ? parent.getChildrenUnmodifiable() : List.of();
        for (Node child : children) {
            T found = find(child, type, test);
            if (found != null) {
                return found;
            }
        }
        return null;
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
