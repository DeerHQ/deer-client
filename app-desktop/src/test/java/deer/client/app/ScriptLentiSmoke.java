package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.shell.RecentFiles;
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
import javafx.application.Platform;
import javafx.scene.control.Tab;

/**
 * Il modo «script-lenti»: quanto si ferma il thread JavaFX quando si
 * apre, si crea o si chiude uno script che sta su un disco lento. La lentezza
 * la mette {@code scripts/slow-open.c} in {@code LD_PRELOAD}, con
 * {@code DEER_SLOW=lento,script.sql} e {@code DEER_SLOW_STAT=1}; senza, il modo
 * dà i tempi di confronto. Per ogni azione un {@code runLater} ripetuto ogni 5 ms
 * dice l'attesa più lunga. Poi, con una pipe che nessuno scrive, uno script
 * fermo non deve fermare né scavalcare gli altri.
 */
final class ScriptLentiSmoke {
    private static final double WINDOW = 5;

    private final AppContext app;
    private final MainWindow window;
    private final Consumer<Boolean> done;
    private final List<String> failures = new ArrayList<>();

    ScriptLentiSmoke(AppContext app, MainWindow window, Consumer<Boolean> done) {
        this.app = app;
        this.window = window;
        this.done = done;
    }

    void run() {
        Thread.ofPlatform().daemon().name("script-lenti").start(() -> {
            try {
                steps();
            } catch (Exception e) {
                failures.add(e.toString());
            }
            System.out.println("SMOKE script-lenti: problemi=" + failures);
            Platform.runLater(() -> done.accept(failures.isEmpty()));
        });
    }

    private void steps() throws Exception {
        Path dir = Files.createTempDirectory("deer-script");
        Path script = Files.writeString(dir.resolve("lento.sql"), "SELECT 1;\n");
        Path notebook = Files.writeString(dir.resolve("lento.deernb"), "{\"format\":1,\"title\":\"prova\",\"cells\":"
                + "[{\"id\":\"a\",\"type\":\"markdown\",\"source\":\"prova\"}]}");
        Path scripts = Files.createDirectories(app.scriptsFolder());
        Files.deleteIfExists(scripts.resolve("script.sql"));
        slowdown(dir);

        measure("apri uno script", () -> window.openFile(script));
        check(await(() -> fx(() -> script.equals(shownFile()))), "lo script non si è aperto");
        measure("apri un notebook", () -> window.openFile(notebook));
        check(await(() -> fx(() -> window.editorTabs().getSelectionModel().getSelectedItem()
                instanceof deer.client.app.notebook.NotebookTab)), "il notebook non si è aperto");

        fx(() -> {
            Settings s = app.settings();
            app.updateSettings(s.withRecentFiles(RecentFiles.add(s.recentFiles(), script, Settings.MAX_RECENT)));
            return null;
        });
        measure("pagina iniziale con i file recenti", window::showHome);

        measure("nuovo script", window::newScript);
        Path created = scripts.resolve("script.sql");
        check(await(() -> fx(() -> created.equals(shownFile()))), "lo script nuovo non ha il suo file");
        measure("chiudi lo script nuovo, vuoto", () ->
                window.closeTab(window.editorTabs().getSelectionModel().getSelectedItem()));
        check(await(() -> !Files.exists(created)), "lo script rimasto vuoto non è stato tolto");

        stalled(dir);
    }

    /** Uno script fermo per davvero: gli altri si aprono, e quando arriva non toglie la scheda in uso. */
    private void stalled(Path dir) throws Exception {
        Path pipe = dir.resolve("fermo.sql");
        if (new ProcessBuilder("mkfifo", pipe.toString()).inheritIO().start().waitFor() != 0) {
            failures.add("mkfifo");
            return;
        }
        Path other = Files.writeString(dir.resolve("altro.sql"), "SELECT 2;\n");
        // Se l'app aspetta il file sul thread JavaFX, dopo un po' la pipe la libera e la prova finisce.
        CompletableFuture<Void> writer = CompletableFuture.runAsync(() -> {
            try {
                sleep(3);
                Files.writeString(pipe, "SELECT 'fermo';\n");
            } catch (IOException | InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        long start = System.nanoTime();
        fx(() -> {
            window.openFile(pipe);
            window.openFile(other);
            return null;
        });
        check(await(() -> fx(() -> other.equals(shownFile()))), "altro.sql non si è aperto");
        long ms = (System.nanoTime() - start) / 1_000_000;
        System.out.println("SMOKE script-lenti: altro.sql aperto dopo " + ms + " ms, con fermo.sql in attesa");
        check(ms < 2500, "uno script fermo ha fermato anche gli altri: " + ms + " ms");
        writer.get(30, TimeUnit.SECONDS);
        check(await(() -> fx(() -> window.editorTabs().getTabs().stream().anyMatch(t -> pipe.equals(file(t))))),
                "fermo.sql non si è aperto quando è arrivato");
        check(fx(() -> other.equals(shownFile())), "fermo.sql ha tolto dallo schermo la scheda in uso");
    }

    private Path shownFile() {
        return file(window.editorTabs().getSelectionModel().getSelectedItem());
    }

    private static Path file(Tab tab) {
        return tab instanceof SqlEditorTab e ? e.file() : null;
    }

    /** Con la libreria in LD_PRELOAD l'open rallentata si deve vedere, o la misura non vale. */
    private void slowdown(Path dir) throws IOException {
        Path probe = Files.writeString(dir.resolve("lento-prova.txt"), "x");
        long start = System.nanoTime();
        Files.isRegularFile(probe);
        long stat = (System.nanoTime() - start) / 1_000_000;
        start = System.nanoTime();
        Files.readString(probe);
        long open = (System.nanoTime() - start) / 1_000_000;
        System.out.println("SMOKE script-lenti: controllo di prova " + stat + " ms, lettura di prova " + open + " ms");
        if (System.getenv("LD_PRELOAD") != null && System.getenv("DEER_SLOW") != null) {
            check(stat >= 900 && open >= 900, "LD_PRELOAD c'è ma i file non sono rallentati");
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
        sleep(WINDOW);
        running.set(false);
        probe.join();
        System.out.println("MISURA script-lenti | " + name + " | " + longest.get() + " ms");
    }

    /** Riprova finché la condizione è vera, per 30 s al più: ciò che va in sottofondo arriva dopo. */
    private static boolean await(Callable<Boolean> condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!condition.call()) {
            if (System.nanoTime() > end) {
                return false;
            }
            sleep(0.05);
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
