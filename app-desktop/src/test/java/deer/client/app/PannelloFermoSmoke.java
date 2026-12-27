package deer.client.app;

import deer.client.app.automation.FileQueue;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.save.FileFermo;
import deer.client.app.save.WriteBehind;
import deer.client.app.shell.HomePage;
import deer.client.app.shell.ScriptsPane;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Pannello Script (nuovo script e nuova cartella, rinomina, eliminazione), File › Nuovo script e file recenti con i file
 * che non rispondono. Un controllo su un file non si ferma con una coda
 * o una FIFO: si ferma l'esecutore di sottofondo, dove quel lavoro deve andare. Con l'esecutore fermo
 * ogni azione torna e sul disco non è cambiato niente; una che usasse il file sul thread JavaFX lo
 * avrebbe già cambiato. Fa parte del modo «salvataggi».
 */
final class PannelloFermoSmoke {
    private final AppContext app;
    private final MainWindow window;
    private final Consumer<Function<String, ButtonType>> answers;
    private final Consumer<String> fail;
    private final Consumer<String> step;
    private final Runnable next;
    private Held held;
    private ExecutorService real;
    private Path folder;
    private ScriptsPane pane;
    private Stage side;
    /** Com'erano schede e recenti, da rimettere alla fine. */
    private List<Tab> tabs;
    private List<String> recentFiles;

    PannelloFermoSmoke(AppContext app, MainWindow window, Consumer<Function<String, ButtonType>> answers,
            Consumer<String> fail, Consumer<String> step, Runnable next) {
        this.app = app;
        this.window = window;
        this.answers = answers;
        this.fail = fail;
        this.step = step;
        this.next = next;
    }

    /** L'esecutore di sottofondo che, fermo, tiene i lavori in coda. */
    private static final class Held extends AbstractExecutorService {
        private final ExecutorService real;
        private final Queue<Runnable> waiting = new ArrayDeque<>();
        private boolean holding;

        Held(ExecutorService real) {
            this.real = real;
        }

        synchronized void hold() {
            holding = true;
        }

        synchronized void release() {
            holding = false;
            waiting.forEach(real::execute);
            waiting.clear();
        }

        @Override
        public synchronized void execute(Runnable work) {
            if (holding) {
                waiting.add(work);
            } else {
                real.execute(work);
            }
        }

        @Override
        public void shutdown() {
            real.shutdown();
        }

        @Override
        public List<Runnable> shutdownNow() {
            return real.shutdownNow();
        }

        @Override
        public boolean isShutdown() {
            return real.isShutdown();
        }

        @Override
        public boolean isTerminated() {
            return real.isTerminated();
        }

        @Override
        public boolean awaitTermination(long time, TimeUnit unit) throws InterruptedException {
            return real.awaitTermination(time, unit);
        }
    }

    void run() {
        tabs = List.copyOf(window.editorTabs().getTabs());
        recentFiles = app.settings().recentFiles();
        try {
            real = app.background();
            held = new Held(real);
            swap(held);
            folder = Files.createDirectories(app.scriptsFolder());
            newScript();
        } catch (IOException | ReflectiveOperationException e) {
            fail.accept("prova del pannello: " + e);
            end();
        }
    }

    /** Solo per la prova, senza un aggancio nell'applicazione. */
    private void swap(ExecutorService executor) throws ReflectiveOperationException {
        var field = AppContext.class.getDeclaredField("background");
        field.setAccessible(true);
        field.set(app, executor);
    }

    /** File › Nuovo script: la scheda c'è subito, il file solo dopo lo sblocco. */
    private void newScript() {
        List<Path> before = scripts();
        held.hold();
        window.newScript();
        Tab tab = window.editorTabs().getSelectionModel().getSelectedItem();
        check(scripts().equals(before), "nuovo script: il file è stato creato sul thread JavaFX");
        held.release();
        SqlEditorTab editor = (SqlEditorTab) tab;
        until("il file del nuovo script", () -> editor.file() != null, () -> closeEmptyScript(editor));
    }

    /**
     * Lo script rimasto vuoto si chiude con una scrittura ferma in coda: la chiusura non la aspetta e
     * il file resta. Il file si toglie (o no) in un giro dopo {@code closeTab}: si guarda più tardi, con
     * la coda ancora ferma.
     */
    private void closeEmptyScript(SqlEditorTab tab) {
        Path file = tab.file();
        FileFermo stuck;
        try {
            stuck = new FileFermo(app.writes(), file);
        } catch (InterruptedException e) {
            fail.accept("file fermo: " + e);
            end();
            return;
        }
        long from = System.nanoTime();
        check(window.closeTab(tab), "il nuovo script non si chiude");
        check(!window.editorTabs().getTabs().contains(tab), "il nuovo script è ancora aperto");
        later(() -> {
            check(seconds(from) < 20, "chiusura dello script vuoto: ha aspettato il file fermo");
            check(Files.exists(file), "chiusura dello script vuoto: tolto con una scrittura in coda");
            stuck.sblocca();
            until("la coda dello script vuoto", () -> app.writes().await(file, Duration.ZERO), () -> {
                check(Files.exists(file), "chiusura dello script vuoto: tolto dopo lo sblocco");
                // Lasciato di proposito: la prova lo toglie per non contarlo dopo.
                remove(file);
                emptyScriptToDelete();
            });
        });
    }

    /** Un altro script vuoto, questa volta senza scritture in coda: alla chiusura il file si toglie. */
    private void emptyScriptToDelete() {
        window.newScript();
        SqlEditorTab tab = (SqlEditorTab) window.editorTabs().getSelectionModel().getSelectedItem();
        until("il file del secondo script nuovo", () -> tab.file() != null, () -> deleteEmptyScript(tab));
    }

    /** L'eliminazione è ferma nella coda del file: la chiusura torna e il file resta fino allo sblocco. */
    private void deleteEmptyScript(SqlEditorTab tab) {
        Path file = tab.file();
        CountDownLatch release = new CountDownLatch(1);
        try {
            stop(file, release);
        } catch (ReflectiveOperationException e) {
            fail.accept("coda del file ferma: " + e);
            end();
            return;
        }
        long from = System.nanoTime();
        check(window.closeTab(tab), "il secondo script nuovo non si chiude");
        later(() -> {
            check(seconds(from) < 20, "eliminazione dello script vuoto: la chiusura l'ha aspettata");
            check(Files.exists(file), "eliminazione dello script vuoto: fatta sul thread JavaFX");
            release.countDown();
            until("lo script vuoto tolto", () -> !Files.exists(file), this::paneCreate);
        });
    }

    /**
     * Ferma la coda di un file senza lasciarci una scrittura: con una scrittura in coda lo script vuoto
     * non si toglie. Solo per la prova, senza un aggancio nell'applicazione.
     */
    @SuppressWarnings("unchecked")
    private void stop(Path file, CountDownLatch release) throws ReflectiveOperationException {
        var field = WriteBehind.class.getDeclaredField("targets");
        field.setAccessible(true);
        var targets = (Map<Path, Object>) field.get(app.writes());
        var type = Class.forName(WriteBehind.class.getName() + "$Target");
        var constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object target = constructor.newInstance();
        var queue = type.getDeclaredField("queue");
        queue.setAccessible(true);
        ((FileQueue) queue.get(target)).submit(() -> release.await(30, TimeUnit.SECONDS));
        synchronized (app.writes()) {
            targets.put(file.toAbsolutePath().normalize(), target);
        }
    }

    private static long seconds(long from) {
        return TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - from);
    }

    /** Nel pannello: il nome si propone e il file si crea fuori dal thread JavaFX. */
    private void paneCreate() {
        pane = new ScriptsPane(app, path -> { });
        side = new Stage();
        side.setScene(new Scene(pane, 400, 500));
        side.show();
        List<Path> before = scripts();
        boolean[] asked = new boolean[1];
        held.hold();
        pane.newScript();
        check(scripts().equals(before), "pannello, nuovo script: creato sul thread JavaFX");
        answers.accept(text -> {
            asked[0] = true;
            // Prima di confermare il nome si ferma di nuovo: la creazione resta in coda.
            held.hold();
            return ButtonType.OK;
        });
        held.release();
        until("la domanda del nome", () -> asked[0], () -> later(() -> {
            answers.accept(null);
            check(scripts().equals(before), "pannello, nuovo script: creato sul thread JavaFX dopo il nome");
            held.release();
            // Anche nell'albero, che la nuova cartella usa: compare dopo il file.
            until("lo script del pannello", () -> scripts().size() == before.size() + 1 && tree() != null
                    && scripts().stream().filter(p -> !before.contains(p)).allMatch(p -> item(p) != null),
                    this::newFolder);
        }));
    }

    /** Anche la cartella nuova si crea fuori dal thread JavaFX. */
    private void newFolder() {
        Path made = folder.resolve("fermo432-cartella");
        boolean[] asked = new boolean[1];
        held.hold();
        tree().getContextMenu().getItems().stream()
                .filter(i -> I18n.t("scripts.newFolder").equals(i.getText())).findFirst().orElseThrow().fire();
        answers.accept(text -> {
            asked[0] = true;
            nameField().setText(made.getFileName().toString());
            held.hold();
            return ButtonType.OK;
        });
        held.release();
        until("la domanda del nome della cartella", () -> asked[0], () -> later(() -> {
            answers.accept(null);
            check(!Files.exists(made), "pannello, nuova cartella: creata sul thread JavaFX");
            held.release();
            until("la cartella nuova", () -> Files.isDirectory(made), () -> {
                remove(made);
                rename();
            });
        }));
    }

    private void rename() {
        Path old = folder.resolve("fermo432-vecchio.sql");
        Path renamed = folder.resolve("fermo432-nuovo.sql");
        write(old);
        pane.refresh();
        until("lo script da rinominare", () -> item(old) != null, () -> {
            select(item(old));
            answers.accept(text -> {
                nameField().setText(renamed.getFileName().toString());
                held.hold();
                return ButtonType.OK;
            });
            // Torna quando la domanda è chiusa.
            key(KeyCode.F2);
            until("la domanda della rinomina", () -> nameField() == null, () -> later(() -> {
                answers.accept(null);
                check(Files.exists(old) && !Files.exists(renamed), "rinomina: fatta sul thread JavaFX");
                held.release();
                until("lo script rinominato", () -> Files.exists(renamed) && item(renamed) != null,
                        () -> delete(renamed));
            }));
        });
    }

    /**
     * Cestino e, dove non c'è, eliminazione: con l'esecutore fermo il file resta. La seconda domanda, se
     * arriva, ferma di nuovo.
     */
    private void delete(Path file) {
        select(item(file));
        int[] asked = new int[1];
        answers.accept(text -> {
            asked[0]++;
            held.hold();
            return ButtonType.OK;
        });
        key(KeyCode.DELETE);
        until("la conferma dell'eliminazione", () -> asked[0] == 1, () -> later(() -> {
            check(Files.exists(file), "eliminazione: fatta sul thread JavaFX");
            held.release();
            until("il cestino o la seconda domanda", () -> asked[0] == 2 || !Files.exists(file), () -> later(() -> {
                if (asked[0] == 2) {
                    check(Files.exists(file), "eliminazione senza cestino: fatta sul thread JavaFX");
                    held.release();
                }
                until("il file eliminato", () -> !Files.exists(file), () -> {
                    answers.accept(null);
                    side.close();
                    recents();
                });
            }));
        }));
    }

    /** La pagina iniziale si disegna senza chiedere al disco se i recenti ci sono. */
    private void recents() {
        String missing = folder.resolve("fermo432-mancante.sql").toString();
        app.updateSettings(app.settings().withRecentFiles(List.of(missing)));
        held.hold();
        window.showHome();
        HomePage home = window.visibleHome().orElse(null);
        if (home == null) {
            fail.accept("la pagina iniziale non c'è");
            end();
            return;
        }
        home.refresh();
        String drawn = recentState(home);
        held.release();
        until("il recente segnato come mancante", () -> !recentState(home).equals(drawn), this::end);
    }

    /** Testo, classi e stato dei pulsanti della scheda dei recenti. */
    private static String recentState(HomePage home) {
        home.applyCss();
        home.layout();
        StringBuilder out = new StringBuilder();
        for (var node : home.lookupAll(".home-scripts .button")) {
            out.append(node.getStyleClass()).append(node.getPseudoClassStates()).append(node.getOpacity())
                    .append(node instanceof javafx.scene.control.Button b ? b.getText() + b.getTooltip() : "");
        }
        return out.toString();
    }

    private void end() {
        if (held != null) {
            held.release();
            try {
                swap(real);
            } catch (ReflectiveOperationException e) {
                fail.accept("l'esecutore di prima non torna: " + e);
            }
        }
        app.updateSettings(app.settings().withRecentFiles(recentFiles));
        for (Tab tab : List.copyOf(window.editorTabs().getTabs())) {
            if (!tabs.contains(tab)) {
                check(window.closeTab(tab), "non si chiude: " + tab.getText());
            }
        }
        System.out.println("SMOKE salvataggi: pannello Script, nuovo script e recenti con i file fermi provati");
        next.run();
    }

    private List<Path> scripts() {
        try (var files = Files.list(folder)) {
            return files.filter(Files::isRegularFile).sorted().toList();
        } catch (IOException e) {
            fail.accept("cartella degli script: " + e);
            return List.of();
        }
    }

    private void remove(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            fail.accept("file di prova: " + e);
        }
    }

    private void write(Path file) {
        try {
            Files.writeString(file, "select 1;\n");
        } catch (IOException e) {
            fail.accept("file di prova: " + e);
        }
    }

    private TreeView<?> tree() {
        return (TreeView<?>) pane.lookup(".tree-view");
    }

    private TreeItem<?> item(Path path) {
        TreeView<?> tree = tree();
        if (tree == null || tree.getRoot() == null) {
            return null;
        }
        // Il valore di una voce è il suo ScriptFolder.Entry, che da qui non si vede: conta il nome.
        return tree.getRoot().getChildren().stream()
                .filter(i -> String.valueOf(i.getValue()).contains(path.getFileName().toString())).findFirst()
                .orElse(null);
    }

    @SuppressWarnings("unchecked")
    private <T> void select(TreeItem<?> item) {
        ((TreeView<T>) tree()).getSelectionModel().select((TreeItem<T>) item);
    }

    private void key(KeyCode code) {
        tree().fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false));
    }

    private static TextField nameField() {
        for (Window w : Window.getWindows()) {
            if (w.isShowing() && w.getScene().getRoot() instanceof DialogPane dialog
                    && dialog.lookup(".text-field") instanceof TextField field) {
                return field;
            }
        }
        return null;
    }

    private void until(String what, BooleanSupplier ready, Runnable then) {
        until(what, ready, then, 300);
    }

    private void until(String what, BooleanSupplier ready, Runnable then, int tries) {
        step.accept(what);
        if (ready.getAsBoolean()) {
            then.run();
        } else if (tries == 0) {
            fail.accept("non arriva: " + what);
            answers.accept(null);
            end();
        } else {
            later(0.1, () -> until(what, ready, then, tries - 1));
        }
    }

    /** Lascia finire la domanda in corso prima di guardare. */
    private static void later(Runnable action) {
        later(0.5, action);
    }

    private static void later(double seconds, Runnable action) {
        PauseTransition pause = new PauseTransition(javafx.util.Duration.seconds(seconds));
        pause.setOnFinished(e -> Platform.runLater(action));
        pause.play();
    }

    private void check(boolean ok, String problem) {
        if (!ok) {
            fail.accept(problem);
        }
    }
}
