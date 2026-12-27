package deer.client.app;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Labeled;
import javafx.scene.control.ToolBar;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Gli attrezzi delle prove della finestra con file lenti o fermi:
 * quanto si ferma il thread JavaFX durante un'azione, se aspetta un file fermo
 * ({@link SondaFileFermo}), le pipe che nessuno legge o scrive, le finestre e i
 * loro pulsanti. Le prove girano in un thread a parte.
 */
public final class ProvaFile {
    private static final double WINDOW = 8;
    /** Chi scrive nella pipe di {@link #stuck}, per percorso. */
    private static final Map<Path, Thread> WRITERS = new ConcurrentHashMap<>();

    /** I passi di una prova. */
    @FunctionalInterface
    public interface Steps {
        void run() throws Exception;
    }

    private final String name;
    private final Executor ui;
    private final List<String> failures = new CopyOnWriteArrayList<>();
    private volatile Thread uiThread;

    public ProvaFile(String name) {
        this(name, Platform::runLater, null);
    }

    /** Con un altro thread al posto di quello JavaFX, o {@code null} per cercarlo in {@link #run}. */
    ProvaFile(String name, Executor ui, Thread uiThread) {
        this.name = name;
        this.ui = ui;
        this.uiThread = uiThread;
    }

    List<String> failures() {
        return failures;
    }

    /** Esegue i passi in un thread a parte e dice l'esito sul thread JavaFX. */
    public void run(Steps steps, Consumer<Boolean> done) {
        Thread.ofPlatform().daemon().name(name).start(() -> {
            try {
                uiThread = fx(Thread::currentThread);
                steps.run();
            } catch (Exception | AssertionError e) {
                e.printStackTrace(System.out);
                failures.add(e.toString());
            }
            System.out.println("SMOKE " + name + ": problemi=" + failures);
            CountDownLatch told = new CountDownLatch(1);
            Platform.runLater(() -> {
                told.countDown();
                done.accept(failures.isEmpty());
            });
            try {
                if (!told.await(60, TimeUnit.SECONDS)) {
                    System.out.println("SMOKE " + name + ": il thread JavaFX non risponde più, la prova si interrompe");
                    Runtime.getRuntime().halt(1);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    public void check(boolean ok, String problem) {
        if (!ok) {
            failures.add(problem);
            System.out.println("SMOKE " + name + " problema: " + problem);
        }
    }

    // ------------------------------------------------------------------ tempi

    /** Fa l'azione sul thread JavaFX e stampa il fermo più lungo nei secondi che seguono. */
    public void measure(String action, Runnable work) throws Exception {
        measure(action, work, WINDOW);
    }

    void measure(String action, Runnable work, double seconds) throws Exception {
        System.out.println("MISURA " + name + " | " + action + " | " + longestStop(work, seconds) + " ms");
    }

    /** Con la libreria in LD_PRELOAD l'open rallentata si deve vedere, o la misura non vale. */
    public void slowdown(Path probe) throws IOException {
        Files.writeString(probe, "{}");
        long start = System.nanoTime();
        Files.readString(probe);
        long ms = (System.nanoTime() - start) / 1_000_000;
        Files.delete(probe);
        System.out.println("SMOKE " + name + ": lettura di prova " + ms + " ms");
        if (System.getenv("LD_PRELOAD") != null && System.getenv("DEER_SLOW") != null) {
            check(ms >= 900, "LD_PRELOAD c'è ma i file non sono rallentati");
        }
    }

    /**
     * L'azione parte mentre il suo file è fermo: il thread JavaFX non lo deve
     * aspettare. Chi chiama tiene il file fermo finché questo metodo non torna.
     */
    public void responsive(String action, Runnable work) throws Exception {
        responsive(action, work, () -> { });
    }

    /** @param release libera il file, solo se il thread JavaFX lo aspetta: così la prova finisce */
    public void responsive(String action, Runnable work, Steps release) throws Exception {
        responsive(action, work, release, () -> { });
    }

    /**
     * @param whileStuck i controlli che valgono con il file ancora fermo: si fanno
     *         quando il thread JavaFX ha risposto, e intanto si continua a guardarlo
     */
    public void responsive(String action, Runnable work, Steps release, Steps whileStuck) throws Exception {
        SondaFileFermo probe = new SondaFileFermo(ui, uiThread, release);
        probe.start(work);
        try {
            probe.settle();
            whileStuck.run();
        } finally {
            SondaFileFermo.Outcome seen = probe.stop();
            System.out.println("SMOKE " + name + ": " + action + " con il file fermo, fermo più lungo "
                    + seen.longest() + " ms, attesa più lunga " + seen.waited() + " ms");
            check(seen.problem() == null, action + ": " + seen.problem());
        }
    }

    /** Un'attesa vera, sul thread JavaFX vero, si deve scoprire: se no le altre prove non dicono niente. */
    public void realWaitIsFound() throws Exception {
        ProvaFile expected = new ProvaFile(name + " (attesa voluta)", ui, uiThread);
        CompletableFuture<Void> file = new CompletableFuture<>();
        try {
            expected.responsive("attesa da scoprire", file::join, () -> file.complete(null));
        } finally {
            file.complete(null);
        }
        check(!expected.failures.isEmpty(), "un'attesa vera del thread JavaFX non si scopre");
    }

    private static long longestStop(Runnable action, double seconds) throws Exception {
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
        // Senza aspettare la fine: l'azione può mostrare un dialogo e tornare solo alla sua chiusura.
        Platform.runLater(action);
        sleep(seconds);
        running.set(false);
        probe.join();
        return longest.get();
    }

    // ------------------------------------------------------------------ pipe

    /** Una pipe al posto del file: chi la apre aspetta l'altro capo. */
    public static Path pipe(Path file) throws Exception {
        stopWriter(file);
        Files.deleteIfExists(file);
        if (new ProcessBuilder("mkfifo", file.toString()).inheritIO().start().waitFor() != 0) {
            throw new IOException("mkfifo " + file);
        }
        return file;
    }

    /** Toglie la pipe dopo aver fermato chi ci scrive, che se no scriverebbe nel file messo al suo posto. */
    public static void removePipe(Path pipe) throws Exception {
        stopWriter(pipe);
        Files.delete(pipe);
    }

    /** Al posto della pipe, un file normale con quel testo. */
    public static void replacePipe(Path pipe, String text) throws Exception {
        removePipe(pipe);
        Files.writeString(pipe, text);
    }

    private static void stopWriter(Path pipe) throws Exception {
        Thread writer = WRITERS.remove(pipe.toAbsolutePath());
        if (writer == null) {
            return;
        }
        writer.interrupt();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (writer.isAlive()) {
            if (!Files.exists(pipe) || Files.isRegularFile(pipe)) {
                // La pipe non c'è già più: chi aspetta un lettore resta sulla vecchia e non tocca altro.
                writer.join(200);
                return;
            }
            if (System.nanoTime() > end) {
                throw new IllegalStateException("chi scrive nella pipe " + pipe + " non si ferma");
            }
            // Chi aspetta un lettore non sente l'interruzione: lo si apre. In lettura e scrittura non si aspetta
            // nessuno, e alla chiusura una scrittura rimasta a metà fallisce.
            try (FileChannel _ = FileChannel.open(pipe, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
                writer.join(50);
            }
        }
    }

    /** L'azione legge dalla pipe, che dà il testo quando il thread JavaFX ha risposto, e poi a ogni altra lettura. */
    public void stuck(Path pipe, String text, String action, Runnable work) throws Exception {
        stuck(pipe, text, action, work, () -> { });
    }

    /** @param whileStuck i controlli che valgono prima che la pipe dia il testo */
    public void stuck(Path pipe, String text, String action, Runnable work, Steps whileStuck) throws Exception {
        CountDownLatch free = new CountDownLatch(1);
        WRITERS.put(pipe.toAbsolutePath(), Thread.ofPlatform().daemon().start(() -> {
            try {
                free.await();
                // Finché removePipe non lo ferma.
                while (true) {
                    // Senza CREATE: tolta la pipe, non deve nascere un file.
                    Files.writeString(pipe, text, StandardOpenOption.WRITE);
                    awaitReader(pipe);
                }
            } catch (IOException | InterruptedException e) {
                // La pipe non c'è più.
            }
        }));
        try {
            responsive(action, work, free::countDown, whileStuck);
        } finally {
            free.countDown();
        }
    }

    /**
     * La lettura che segue è un'altra apertura: chi ha appena letto deve prima
     * chiudere, se no riceve il testo una seconda volta. Chi aspetta di
     * aprire la pipe non ha ancora un descrittore, quindi non conta. Non ce l'ha
     * nemmeno chi è stato sospeso mentre la apriva: la pausa gli dà il tempo.
     */
    private static void awaitReader(Path pipe) throws IOException, InterruptedException {
        sleep(0.3);
        Path descriptors = Path.of("/proc/self/fd");
        if (!Files.isDirectory(descriptors)) {
            // Senza /proc (macOS) non si sa chi la tiene aperta.
            return;
        }
        Path target = pipe.toRealPath();
        while (holds(descriptors, target)) {
            sleep(0.02);
        }
    }

    private static boolean holds(Path descriptors, Path target) throws IOException {
        try (DirectoryStream<Path> open = Files.newDirectoryStream(descriptors)) {
            for (Path descriptor : open) {
                try {
                    if (Files.readSymbolicLink(descriptor).equals(target)) {
                        return true;
                    }
                } catch (IOException e) {
                    // Chiuso nel frattempo.
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ finestre

    /** La finestra con quel titolo, o {@code null}. */
    public static Stage window(String title) {
        return Window.getWindows().stream().filter(Stage.class::isInstance).map(Stage.class::cast)
                .filter(s -> title.equals(s.getTitle())).findFirst().orElse(null);
    }

    /** Aspetta la finestra con quel titolo. */
    public static Stage awaitWindow(String title) throws Exception {
        if (!await(() -> fx(() -> window(title) != null))) {
            throw new IllegalStateException("la finestra «" + title + "» non si apre");
        }
        return fx(() -> window(title));
    }

    /**
     * Vero per la finestra che dice di aspettare un disco lento ({@code PatientWait}): si chiude da
     * sola, e non è una domanda. Chi risponde da sé alle finestre premerebbe il suo «Annulla».
     */
    static boolean waiting(DialogPane pane) {
        return pane.lookup(".progress-indicator") != null;
    }

    /** Il pulsante OK del dialogo con quel titolo, quando è acceso. */
    public static Button awaitOk(String title) throws Exception {
        Stage dialog = awaitWindow(title);
        Button ok = fx(() -> (Button) ((DialogPane) dialog.getScene().getRoot()).lookupButton(ButtonType.OK));
        if (!await(() -> fx(() -> !ok.isDisabled()))) {
            throw new IllegalStateException("«OK» di «" + title + "» resta spento");
        }
        return ok;
    }

    /** Il pulsante con quel testo. */
    public static <T extends Labeled> T button(Stage window, Class<T> type, String text) {
        return nodes(window.getScene().getRoot()).filter(type::isInstance).map(type::cast)
                .filter(b -> text.equals(b.getText())).findFirst()
                .orElseThrow(() -> new IllegalStateException("manca il pulsante " + text));
    }

    /** Tutti i nodi, anche le voci di una barra finite nel suo menu. */
    public static Stream<Node> nodes(Node node) {
        List<Node> children = node instanceof ToolBar bar ? bar.getItems()
                : node instanceof Parent parent ? parent.getChildrenUnmodifiable() : List.of();
        return Stream.concat(Stream.of(node), List.copyOf(children).stream().flatMap(ProvaFile::nodes));
    }

    // ------------------------------------------------------------------ attese

    /** Riprova finché la condizione è vera, per 30 s al più: ciò che va in sottofondo arriva dopo. */
    public static boolean await(Callable<Boolean> condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!condition.call()) {
            if (System.nanoTime() > end) {
                return false;
            }
            sleep(0.05);
        }
        return true;
    }

    public static <T> T fx(Supplier<T> supplier) throws Exception {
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

    public static void sleep(double seconds) throws InterruptedException {
        Thread.sleep((long) (seconds * 1000));
    }
}
