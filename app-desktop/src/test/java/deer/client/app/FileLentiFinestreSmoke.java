package deer.client.app;

import deer.client.analysis.schedule.Schedule;
import deer.client.analysis.schedule.ScheduledJob;
import deer.client.app.automation.OsJobDialog;
import deer.client.app.automation.TraceWindow;
import deer.client.app.insight.GrowthWindow;
import deer.client.app.tools.ProjectOpen;
import deer.client.core.ConnectionProfile;
import deer.client.platform.common.DirectoryResolver;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.TextArea;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Il modo «file-lenti-finestre»: quanto si ferma il thread JavaFX con
 * «Crescita», «Job di sistema», «Traccia JDBC» e l'apertura di un progetto su
 * file lenti. La lentezza la mette {@code scripts/slow-open.c} in
 * {@code LD_PRELOAD}; senza, il modo dà i tempi di confronto. Le azioni passano
 * dalle finestre vere; l'apertura di un progetto chiama {@code ProjectOpen.show}
 * come fa il menu, senza il selettore di cartelle del sistema.
 *
 * <p>La prova fallisce, con lo stack del thread JavaFX, se durante un'azione lo trova fermo
 * dentro un accesso a un file; con i file lenti anche se il fermo arriva a nove decimi di
 * {@code DEER_SLOW_MS}, qualunque cosa stia aspettando (un lucchetto o un {@code join} su chi è
 * sul file). Un'attesa indiretta più corta, perché chi è sul file era già partito, si vede solo
 * dal numero. Con {@code DEER_SLOW_REPORT_ONLY}, per il codice di prima, stampa soltanto.
 */
final class FileLentiFinestreSmoke {
    private static final String CONNECTION = "smoke-sqlite";
    private static final String PROJECT_CONNECTION = "progetto-sqlite";
    /** Compare nel nome dei file del job, che così si possono rallentare. */
    private static final String JOB = "misura_file";

    private final Stage stage;
    private final AppContext app;
    private final ConnectionProfile profile;
    private final Consumer<Boolean> done;
    private final List<String> failures = new CopyOnWriteArrayList<>();
    /** I titoli dei dialoghi a cui si è risposto, nell'ordine. */
    private final List<String> dialogs = new CopyOnWriteArrayList<>();
    private final Set<Window> answered = new HashSet<>();
    /** È comparso l'avviso di fine apertura del progetto. */
    private volatile boolean summaryShown;
    /** Se rispondere «sì» alla prossima domanda: mai a «Registra il job». */
    private volatile boolean accept = true;
    private volatile boolean finished;

    FileLentiFinestreSmoke(Stage stage, AppContext app, ConnectionProfile profile, Consumer<Boolean> done) {
        this.stage = stage;
        this.app = app;
        this.profile = profile;
        this.done = done;
    }

    private static Path project() {
        return DirectoryResolver.resolve().config().resolveSibling("progetto-di-prova");
    }

    /** I file, prima che l'applicazione parta. */
    static void prepare() throws IOException {
        Path config = DirectoryResolver.resolve().config();
        Files.createDirectories(config);
        Files.writeString(config.resolve("growth.json"), "{\"format\":1,\"enabled\":[\"" + CONNECTION + "\"]}");
        Files.writeString(config.resolve("jdbc-trace.json"), "{\"format\":1,\"enabled\":[],\"toFile\":false}");
        Path project = project();
        Files.createDirectories(project.resolve("sql"));
        Files.createDirectories(project.resolve("qualita"));
        Files.writeString(project.resolve("deer-client.project.json"), "{\"format\":1,\"name\":\"Progetto di prova\","
                + "\"connections\":[{\"id\":\"" + PROJECT_CONNECTION + "\",\"name\":\"Progetto (SQLite)\","
                + "\"driverId\":\"sqlite\",\"host\":\"\",\"port\":0,\"database\":\"progetto.db\",\"user\":\"\","
                + "\"customUrl\":\"\",\"properties\":{},\"environment\":\"DEV\",\"folder\":\"Prove\","
                + "\"readOnly\":false,\"autoCommit\":false,\"savePassword\":false}],"
                + "\"filters\":{\"" + PROJECT_CONNECTION + "\":{\"includeTables\":\"ordini\"}},"
                + "\"scripts\":\"sql\",\"quality\":\"qualita\"}");
    }

    void run() {
        Thread.ofPlatform().daemon().name("dialoghi").start(this::answerDialogs);
        Thread.ofPlatform().daemon().name("file-lenti-finestre").start(() -> {
            try {
                steps();
            } catch (Exception e) {
                e.printStackTrace();
                failures.add(e.toString());
            }
            finished = true;
            System.out.println("SMOKE file-lenti-finestre: dialoghi=" + dialogs + " problemi=" + failures);
            Platform.runLater(() -> done.accept(failures.isEmpty()));
        });
    }

    private void steps() throws Exception {
        slowdown();
        Path config = app.platform().directories().config();
        sleep(4);
        growth(config);
        trace(config);
        job(config);
        openProject(config);
    }

    private void growth(Path config) throws Exception {
        measure("crescita: apertura della finestra", () -> GrowthWindow.show(app, profile), 8);
        Stage window = window(I18n.t("growth.title", profile.name()));
        CheckBox enabled = node(window, ".check-box", CheckBox.class, I18n.t("growth.enabled"));
        // Il segno c'è solo se growth.json è stato letto.
        check(await(() -> fx(() -> !enabled.isDisabled() && enabled.isSelected())),
                "l'interruttore di «Crescita» non mostra quello che c'è in growth.json");
        measure("crescita: interruttore spento", enabled::fire, 6);
        check(await(() -> !Files.readString(config.resolve("growth.json")).contains(CONNECTION)),
                "growth.json non è stato riscritto");
        close(window);
    }

    private void trace(Path config) throws Exception {
        TraceWindow[] opened = new TraceWindow[1];
        fx(() -> opened[0] = TraceWindow.show(app, profile));
        Stage window = fx(opened[0]::stage);
        sleep(2);
        CheckBox on = node(window, ".check-box", CheckBox.class, I18n.t("trace.on"));
        CheckBox toFile = node(window, ".check-box", CheckBox.class, I18n.t("trace.toFile"));
        measure("traccia: traccia questa connessione", on::fire, 6);
        measure("traccia: scrivi anche su file", toFile::fire, 6);
        Path file = config.resolve("jdbc-trace.json");
        check(await(() -> {
            String text = Files.readString(file).replaceAll("\\s", "");
            return text.contains(CONNECTION) && text.contains("\"toFile\":true");
        }), "jdbc-trace.json non ha le due scelte");
        close(window);
    }

    private void job(Path config) throws Exception {
        String home = System.getProperty("user.home");
        // I file del job systemd vanno sotto la cartella dell'utente: qui non quella del runner.
        System.setProperty("user.home", config.resolveSibling("casa-del-job").toString());
        try {
            ScheduledJob job = new ScheduledJob(JOB, ScheduledJob.Target.SAVED_TASK, "Prova misura",
                    Schedule.daily(LocalTime.of(3, 0)), true, false, System.currentTimeMillis(), 0);
            List<Path> files = fx(() -> OsJobDialog.generate(app, job, deer.client.analysis.osjob.OsJobs.Os.current())
                    .files().stream().map(f -> f.path()).toList());
            Stage window = fx(() -> OsJobDialog.show(app, job));
            sleep(2);
            Button write = node(window, ".button", Button.class, I18n.t("osjob.write"));
            Button register = node(window, ".button", Button.class, I18n.t("osjob.register"));
            accept = true;
            measure("job di sistema: scrivi i file", write::fire, 8);
            check(await(() -> files.stream().allMatch(Files::exists)), "i file del job non ci sono: " + files);
            // La domanda arriva solo se il controllo ha trovato i file; si risponde sempre di no.
            accept = false;
            int before = dialogs.size();
            measure("job di sistema: registra, controllo dei file", register::fire, 8);
            check(await(() -> dialogs.size() > before), "«Registra» non ha chiesto conferma");
            accept = true;
            close(window);
        } finally {
            System.setProperty("user.home", home);
        }
    }

    private void openProject(Path config) throws Exception {
        // Il tipo del risultato qui non conta: si chiama per riflessione.
        Method show = ProjectOpen.class.getMethod("show", AppContext.class, Path.class);
        Path project = project();
        AtomicReference<Object> result = new AtomicReference<>();
        measure("progetto: apertura", () -> {
            try {
                result.set(show.invoke(null, app, project));
            } catch (ReflectiveOperationException e) {
                failures.add(e.toString());
            }
        }, 20);
        check(await(() -> Files.readString(config.resolve("connections.json")).contains(PROJECT_CONNECTION)),
                "la connessione del progetto non è in connections.json");
        check(await(() -> Files.readString(config.resolve("navigator.json")).contains(PROJECT_CONNECTION)),
                "il filtro del progetto non è in navigator.json");
        check(await(() -> Files.readString(config.resolve("notes-projects.json")).contains(PROJECT_CONNECTION)),
                "il legame delle note non è in notes-projects.json");
        check(await(() -> Files.readString(config.resolve("quality.json")).contains("qualita")),
                "la cartella delle regole non è in quality.json");
        // Anche le domande sulle cartelle hanno il titolo del progetto: il riassunto si riconosce dal testo.
        check(await(() -> summaryShown), "non è comparso il riassunto del progetto");
        // L'apertura continua dopo il ritorno di «show»: un suo errore è solo nel future.
        if (result.get() instanceof CompletableFuture<?> opening) {
            opening.get(30, TimeUnit.SECONDS);
        }
    }

    /** Risponde alle conferme e chiude gli avvisi; un errore fa fallire la prova. */
    private void answerDialogs() {
        while (!finished) {
            Platform.runLater(() -> {
                for (Window w : List.copyOf(Window.getWindows())) {
                    if (!w.isShowing() || answered.contains(w)
                            || !(w.getScene().getRoot() instanceof DialogPane pane)) {
                        continue;
                    }
                    answered.add(w);
                    String title = ((Stage) w).getTitle();
                    if (pane.getContent() instanceof TextArea area) {
                        failures.add("errore: " + title + ": " + area.getText());
                    }
                    dialogs.add(title);
                    String content = pane.getContentText();
                    if (content != null && content.contains(I18n.t("project.readOnly"))) {
                        summaryShown = true;
                    }
                    ButtonType wanted = pane.getButtonTypes().stream()
                            .filter(t -> accept ? t.getButtonData() == ButtonBar.ButtonData.OK_DONE
                                    : t.getButtonData().isCancelButton())
                            .findFirst().orElse(pane.getButtonTypes().getFirst());
                    ((Button) pane.lookupButton(wanted)).fire();
                }
            });
            try {
                sleep(0.2);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Con la libreria in LD_PRELOAD l'attesa si deve vedere, o la misura non vale. */
    private void slowdown() throws IOException {
        Path probe = app.platform().directories().config().resolve("prova-growth.json");
        Files.writeString(probe, "{}");
        long start = System.nanoTime();
        Files.readString(probe);
        long open = (System.nanoTime() - start) / 1_000_000;
        start = System.nanoTime();
        Files.exists(probe);
        long stat = (System.nanoTime() - start) / 1_000_000;
        Files.delete(probe);
        System.out.println("SMOKE file-lenti-finestre: open di prova " + open + " ms, stat di prova " + stat + " ms");
        if (System.getenv("LD_PRELOAD") != null && System.getenv("DEER_SLOW") != null) {
            check(open >= 900, "LD_PRELOAD c'è ma l'open non è rallentata");
            check(System.getenv("DEER_SLOW_STAT") == null || stat >= 900,
                    "LD_PRELOAD c'è ma la stat non è rallentata");
        }
    }

    /**
     * Fa l'azione sul thread JavaFX e stampa il fermo più lungo nei secondi che
     * seguono. Non aspetta la fine dell'azione: un dialogo la tiene aperta.
     */
    private void measure(String name, Runnable action, double seconds) throws Exception {
        AtomicBoolean running = new AtomicBoolean(true);
        AtomicReference<Stall> longest = new AtomicReference<>(new Stall(0, null, false));
        AtomicReference<Stall> onFile = new AtomicReference<>();
        Thread javafx = fx(Thread::currentThread);
        Thread probe = Thread.ofPlatform().daemon().start(() -> {
            while (running.get()) {
                try {
                    Stall stall = ping(Platform::runLater, javafx);
                    longest.accumulateAndGet(stall, (a, b) -> b.millis() > a.millis() ? b : a);
                    if (stall.onFile()) {
                        onFile.compareAndSet(null, stall);
                    }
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
        System.out.println("MISURA file-lenti | " + name + " | " + longest.get().millis() + " ms");
        Stall seen = onFile.get() != null ? onFile.get() : longest.get();
        if (seen.fails(slowLimit(System.getenv()))) {
            System.out.println("SMOKE file-lenti-finestre: " + name + ": il thread JavaFX "
                    + (seen.onFile() ? "aspetta un file in" : "resta fermo in"));
            for (StackTraceElement frame : seen.stack()) {
                System.out.println("    " + frame);
            }
            check(System.getenv("DEER_SLOW_REPORT_ONLY") != null,
                    name + (seen.onFile() ? ": file sul thread JavaFX" : ": thread JavaFX fermo"));
        }
    }

    /**
     * Un giro sul thread dell'interfaccia: quanto ha tardato e, oltre i 500 ms, lo stack preso
     * allora. {@code onFile} dice se in cima c'era un accesso a un file.
     */
    record Stall(long millis, StackTraceElement[] stack, boolean onFile) {
        /** Con {@code limit} a zero conta solo il file trovato in cima allo stack. */
        boolean fails(long limit) {
            return onFile || limit > 0 && millis >= limit && stack != null;
        }
    }

    /** Il fermo che fa fallire la prova con i file lenti; zero se non sono rallentati. */
    static long slowLimit(Map<String, String> env) {
        if (env.get("LD_PRELOAD") == null || env.get("DEER_SLOW") == null) {
            return 0;
        }
        return Long.parseLong(env.getOrDefault("DEER_SLOW_MS", "1000")) * 9 / 10;
    }

    static Stall ping(Executor ui, Thread thread) throws Exception {
        long start = System.nanoTime();
        CompletableFuture<Void> turn = new CompletableFuture<>();
        ui.execute(() -> turn.complete(null));
        StackTraceElement[] stack = null;
        boolean onFile = false;
        try {
            turn.get(500, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            stack = thread.getStackTrace();
            // L'attesa di un file lento sta in cima, in un metodo nativo di java.io o di java.nio.file.
            onFile = stack.length > 0 && stack[0].isNativeMethod() && (stack[0].getClassName().startsWith("java.io.")
                    || stack[0].getClassName().startsWith("sun.nio.fs."));
            turn.get(60, TimeUnit.SECONDS);
        }
        return new Stall((System.nanoTime() - start) / 1_000_000, stack, onFile);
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

    private static <T extends javafx.scene.control.Labeled> T node(Stage window, String selector, Class<T> type,
            String text) throws Exception {
        Supplier<T> find = () -> window.getScene().getRoot().lookupAll(selector).stream().filter(type::isInstance)
                .map(type::cast).filter(n -> text.equals(n.getText())).findFirst().orElse(null);
        if (!await(() -> fx(find) != null)) {
            throw new IllegalStateException("in «" + fx(window::getTitle) + "» manca " + text);
        }
        return fx(find);
    }

    private static void close(Stage window) throws Exception {
        fx(() -> {
            window.close();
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
