package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.navigator.NavValue;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionProfile;
import deer.client.core.perf.FxThreadGuard;
import deer.client.core.perf.FxWatchdog;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;
import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Parent;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Il budget del thread JavaFX: gli scenari tipici con il cane da
 * guardia ({@link FxWatchdog}) e la guardia JDBC ({@link FxThreadGuard})
 * accesi, sulla cartella di {@code scripts/perf-home.py}. Gli scenari, in
 * ordine: aprire il navigator con 10.000 tabelle, aprire la tabella da un
 * milione di righe sulla pagina Dati, aprire uno script da 1 MB, saltarne a
 * metà e scriverci,
 * eseguire una SELECT e caricare 50.000 righe, scorrerle, aprire 20 schede.
 *
 * <p>Per ogni scenario scrive {@code BUDGET <scenario> blocchi=<n>
 * massimo_ms=<ms>} e una riga {@code BUDGET-BLOCCO} per blocco, con la fase
 * e il punto di Deer Client più visto nei campioni; poi una riga
 * {@code BUDGET-JDBC} per ogni punto che chiama JDBC dal thread JavaFX.
 * Fallisce se un blocco supera {@code -Dbudget.soglia} ms (100 di norma:
 * larga per la CI) o se c'è anche una sola chiamata JDBC dal thread JavaFX.
 * Si lancia con {@code -PsmokeArgs=budget}.
 *
 * <p>Con {@code -Dbudget.campioni=true}, per la diagnosi: campiona il
 * thread JavaFX ogni {@value #SAMPLE_MS} ms, per ogni blocco scrive una riga
 * {@code BUDGET-DOVE} con i campioni divisi per di chi è il codice, e apre una
 * seconda volta lo script grande e la tabella. Con {@code -Dbudget.pile=true} aggiunge,
 * per ogni blocco, la pila del primo campione e righe {@code BUDGET-GRUPPO}: i campioni
 * divisi per punto, con quanti sono.
 *
 * <p>Con i campioni scrive anche {@code BUDGET-RAMO}: tutti i campioni del blocco divisi per la
 * parte dell'apertura che li ha chiesti ({@link #branch}). {@code BUDGET-TEMPO} dice dopo quanto lo script è
 * tutto nell'editor e la zona dei risultati è a schermo. {@code BUDGET-SCHEDE} dice quante delle venti
 * schede hanno la griglia, prima e dopo {@code venti-schede-ritorno}, che ci ripassa. Con {@code -Dbudget.editorPrimo=true} c'è un
 * solo scenario, {@value #FIRST_EDITOR}: lo script grande aperto prima di ogni tabella e connessione.
 *
 * <p>Con i campioni dice anche se un blocco è lavoro dell'app o una fermata del computer: in fondo,
 * una riga {@code BUDGET-FERMO} per blocco con {@code cpu_ms} (il processore usato dal thread JavaFX nel
 * blocco), le {@code fermate} per quota, {@code quota_ms} e {@code vuoto_ms} di {@link CampionatoreFermi} e
 * {@code gc_ms}, le pause della memoria. All'inizio {@code GRIGLIA-AMBIENTE} dice processori e
 * {@code cpu.max}. Le righe si scrivono alla fine per non allungare gli scenari.
 */
final class BudgetSmoke {
    private static final int TABLES = sizeFromEnv("DEER_PERF_TABLES", 10_000);
    private static final int ROWS_WANTED = sizeFromEnv("DEER_PERF_ROWS_WANTED", 50_000);
    /** Lo script grande: circa 1 MB di istruzioni. */
    private static final int SCRIPT_BYTES = 1_000_000;
    /** Caratteri scritti nello script grande, uno ogni 40 ms (una persona che scrive in fretta). */
    private static final int TYPED = 40;
    private static final int TABS = 20;
    private static final int SCROLL_FRAMES = 600;
    private static final double SCROLL_STEP = 48;
    private static final double THRESHOLD_MS = Double.parseDouble(System.getProperty("budget.soglia", "100"));
    private static final boolean SAMPLING = Boolean.getBoolean("budget.campioni");
    private static final int SAMPLE_MS = 5;
    private static final boolean STACKS = Boolean.getBoolean("budget.pile");
    /** Quanti gruppi di campioni si scrivono per blocco. */
    private static final int GROUPS = 8;
    private static final boolean EDITOR_FIRST = Boolean.getBoolean("budget.editorPrimo");
    private static final String FIRST_EDITOR = "script-1mb-primo";

    /** Un campione del thread JavaFX: quando, e di chi è il codice in quel momento. */
    private record Sample(long nanos, String owner, String point, String branch) {}

    private final java.util.Queue<Sample> samples = new java.util.concurrent.ConcurrentLinkedQueue<>();

    /** Un compito del cane rimasto in coda a lungo: quando è partito e arrivato, e il processore usato intanto. */
    private record Wait(long sentAt, long at, long cpuNanos) {}

    /** Un blocco di uno scenario chiuso, con il processore del thread JavaFX, o -1 se non si sa. */
    private record Closed(String scenario, FxWatchdog.Block block, double cpuMillis) {}

    private final ConcurrentLinkedQueue<Wait> waits = new ConcurrentLinkedQueue<>();
    private final List<Closed> closed = new ArrayList<>();
    /** Null senza campioni. */
    private CampionatoreFermi sampler;

    private final Stage stage;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final Runnable done;
    private final List<String> failures = new ArrayList<>();
    private FxWatchdog dog;
    private String scenario = "avvio";

    BudgetSmoke(Stage stage, MainWindow window, ConnectionProfile profile, Runnable done) {
        this.stage = stage;
        this.window = window;
        this.profile = profile;
        this.done = done;
    }

    /** Da chiamare prima di aprire qualunque connessione: la guardia avvolge solo quelle aperte dopo. */
    static void prepare() {
        FxThreadGuard.setMode(FxThreadGuard.Mode.RECORD);
        deer.client.core.perf.PerfTrace.setMode(deer.client.core.perf.PerfTrace.Mode.ON);
    }

    List<String> failures() {
        return failures;
    }

    void run() {
        if (SAMPLING) {
            CampionatoreFermi.describe();
            // Caricata qui, la classe comincia ad ascoltare le pause della memoria.
            FotogrammiLunghi.PAUSES.clear();
            sampler = new CampionatoreFermi(Thread.currentThread());
            sampler.start();
            dog = watchdog(Thread.currentThread());
            sample(Thread.currentThread());
        } else {
            dog = PerfFrames.startWatchdog(true);
        }
        System.out.printf(Locale.ROOT, "BUDGET-INFO soglia_ms %.0f%nBUDGET-INFO tabelle %d%nBUDGET-INFO righe %d%n",
                THRESHOLD_MS, TABLES, ROWS_WANTED);
        // L'avvio non è uno scenario: i blocchi della prima finestra si dicono a parte.
        pause(1.0, () -> {
            close("avvio", false);
            if (EDITOR_FIRST) {
                firstEditor();
            } else {
                navigator();
            }
        });
    }

    /**
     * Lo stesso cane di {@link PerfFrames#startWatchdog}, che di ogni attesa lunga segna anche il processore
     * usato dal thread JavaFX tra la partenza e l'arrivo del compito: gli stessi estremi del blocco.
     */
    private FxWatchdog watchdog(Thread fx) {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long id = fx.threadId();
        return new FxWatchdog(task -> {
            long sentAt = System.nanoTime();
            long before = threads.getThreadCpuTime(id);
            Platform.runLater(() -> {
                long used = threads.getCurrentThreadCpuTime() - before;
                long at = System.nanoTime();
                if (at - sentAt > FxWatchdog.THRESHOLD.toNanos() / 2) {
                    waits.add(new Wait(sentAt, at, before < 0 ? -1 : used));
                }
                task.run();
            });
        }, fx, FxWatchdog.PERIOD, FxWatchdog.THRESHOLD);
    }

    /** Il processore del thread JavaFX in un blocco: l'attesa dello stesso compito, partito appena dopo il suo inizio. */
    private double cpuMillis(FxWatchdog.Block b) {
        return waits.stream()
                .filter(w -> w.sentAt() - b.startNanos() >= 0 && w.at() - b.startNanos() <= b.durationNanos())
                .findFirst().filter(w -> w.cpuNanos() >= 0).map(w -> w.cpuNanos() / 1e6).orElse(-1.0);
    }

    /** Ferma il campionatore e scrive, per ogni blocco della sessione, di che cosa è fatto. */
    private void stops() {
        if (sampler == null) {
            return;
        }
        sampler.stop();
        for (Closed c : closed) {
            long start = c.block().startNanos();
            long end = start + c.block().durationNanos();
            CampionatoreFermi.Verdict v = sampler.verdict(FotogrammiLunghi.PAUSES, start, end);
            System.out.printf(Locale.ROOT, "BUDGET-FERMO %s %.1f cpu_ms=%.1f fermate=%d quota_ms=%.1f vuoto_ms=%.1f"
                    + " gc_ms=%.1f gruppo_ms=%.1f%n", c.scenario(), c.block().millis(), c.cpuMillis(), v.throttled(),
                    v.quotaMs(), v.gapMs(), CampionatoreFermi.overlap(FotogrammiLunghi.PAUSES, start, end) / 1e6,
                    v.groupMs());
        }
        System.out.println("BUDGET-CAMPIONI " + sampler.summary());
        sampler = null;
    }

    private void sample(Thread fx) {
        Thread.ofPlatform().daemon().name("budget-campioni").start(() -> {
            while (fx.isAlive()) {
                StackTraceElement[] stack = fx.getStackTrace();
                samples.add(new Sample(System.nanoTime(), owner(stack), STACKS ? point(stack) : "", branch(stack)));
                try {
                    Thread.sleep(SAMPLE_MS);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    /**
     * Di chi è il codice in cima alla pila: il caricamento di una classe e il
     * collegamento di una lambda vincono su chi li ha chiesti; poi il primo
     * passo che non è della libreria di base.
     */
    private static String owner(StackTraceElement[] stack) {
        for (StackTraceElement e : stack) {
            String type = e.getClassName();
            if (type.startsWith("java.lang.ClassLoader") || type.startsWith("jdk.internal.loader.")
                    || e.getMethodName().equals("<clinit>")) {
                return "classi";
            }
            if (type.startsWith("java.lang.invoke.")) {
                return "lambda";
            }
        }
        for (StackTraceElement e : stack) {
            String type = e.getClassName();
            if (type.startsWith("javafx.") || type.startsWith("com.sun.")) {
                return "javafx";
            }
            if (type.startsWith("org.fxmisc.") || type.startsWith("org.reactfx.")) {
                return "richtextfx";
            }
            if (type.startsWith("deer.client.")) {
                return "deer_client";
            }
        }
        return "altro";
    }

    /** Dove sta un campione: il passo in cima e i primi tre di Deer Client sotto, dal più interno. */
    private static String point(StackTraceElement[] stack) {
        if (stack.length == 0) {
            return "?";
        }
        StringBuilder point = new StringBuilder(step(stack[0]));
        int found = 0;
        for (int i = 1; i < stack.length && found < 3; i++) {
            if (stack[i].getClassName().startsWith("deer.client.")) {
                point.append(" < ").append(step(stack[i]));
                found++;
            }
        }
        return point.toString();
    }

    /**
     * Quale parte dell'apertura di una scheda SQL ha chiesto il lavoro: la griglia dei risultati, il
     * testo che entra, la riga del costruttore della scheda o un altro suo metodo; altrimenti il fuoco,
     * il CSS o il layout della scena. Il primo che si trova, in quest'ordine.
     */
    private static String branch(StackTraceElement[] stack) {
        String tab = null;
        String scene = null;
        for (StackTraceElement e : stack) {
            String type = e.getClassName();
            String method = e.getMethodName();
            if (type.endsWith(".ResultsView") && method.equals("<init>")) {
                return "ResultsView.<init>";
            }
            if (type.endsWith(".GridPreparation")) {
                return "preparazione-griglia";
            }
            if (type.endsWith(".ProgressiveLoad")) {
                return "testo";
            }
            if (type.endsWith(".SqlEditorTab")) {
                // La più esterna: la riga del costruttore, non il metodo che chiama.
                tab = method.equals("<init>") ? step(e) : "SqlEditorTab." + method;
            }
            if (scene == null && type.equals("javafx.scene.Scene")) {
                scene = switch (method) {
                    case "doCSSPass" -> "css";
                    case "doLayoutPass" -> "layout";
                    case "requestFocus", "setFocusOwner", "focusInitial" -> "fuoco";
                    default -> null;
                };
            }
        }
        return tab != null ? tab : scene != null ? scene : "altro";
    }

    private static String step(StackTraceElement e) {
        return e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1) + '.' + e.getMethodName() + ':'
                + e.getLineNumber();
    }

    /** Comincia uno scenario: i blocchi di prima non contano. */
    private void begin(String name) {
        scenario = name;
        dog.reset();
        samples.clear();
        waits.clear();
    }

    /**
     * Chiude lo scenario corrente: aspetta che il cane abbia visto l'ultimo
     * blocco, scrive i blocchi e annota se uno supera la soglia.
     */
    private void close(String name, boolean judged) {
        List<FxWatchdog.Block> blocks = dog.blocks();
        double max = blocks.stream().mapToDouble(FxWatchdog.Block::millis).max().orElse(0);
        System.out.printf(Locale.ROOT, "BUDGET %s blocchi=%d massimo_ms=%.1f%n", name, blocks.size(), max);
        for (FxWatchdog.Block b : blocks) {
            System.out.printf(Locale.ROOT, "BUDGET-BLOCCO %s %.1f fase=%s campioni=%d %s%n", name, b.millis(),
                    b.phase().isEmpty() ? "-" : b.phase().replace(' ', '_'), b.samples(), b.hotFrame());
            if (SAMPLING) {
                closed.add(new Closed(name, b, cpuMillis(b)));
                Map<String, Integer> owners = new java.util.TreeMap<>();
                Map<String, Integer> branches = new java.util.TreeMap<>();
                for (Sample s : samples) {
                    long after = s.nanos() - b.startNanos();
                    if (after >= 0 && after <= b.durationNanos()) {
                        owners.merge(s.owner(), 1, Integer::sum);
                        branches.merge(s.branch(), 1, Integer::sum);
                    }
                }
                System.out.printf(Locale.ROOT, "BUDGET-DOVE %s %.1f %s%n", name, b.millis(), owners);
                System.out.printf(Locale.ROOT, "BUDGET-RAMO %s %.1f %s%n", name, b.millis(), branches);
            }
            if (SAMPLING && STACKS) {
                Map<String, Integer> points = new java.util.HashMap<>();
                for (Sample s : samples) {
                    long after = s.nanos() - b.startNanos();
                    if (after >= 0 && after <= b.durationNanos()) {
                        points.merge(s.point(), 1, Integer::sum);
                    }
                }
                points.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                        .limit(GROUPS).forEach(e -> System.out.printf(Locale.ROOT, "BUDGET-GRUPPO %s %.1f %d %s%n", name,
                                b.millis(), e.getValue(), e.getKey()));
            }
            if (STACKS) {
                // Con -Dbudget.pile=true la pila del primo campione, per capire chi chiama.
                b.stack().stream().limit(40).forEach(e -> System.out.println("BUDGET-PILA     " + e));
            }
        }
        if (judged && max > THRESHOLD_MS) {
            failures.add(String.format(Locale.ROOT, "%s: blocco di %.0f ms", name, max));
        }
    }

    private Parent root() {
        return stage.getScene().getRoot();
    }

    @SuppressWarnings("unchecked")
    private TreeView<NavValue> tree() {
        return (TreeView<NavValue>) root().lookup(".tree-view");
    }

    private static TreeItem<NavValue> child(TreeItem<NavValue> parent, String label) {
        return parent.getChildren().stream().filter(i -> i.getValue().label().equals(label)).findFirst()
                .orElse(null);
    }

    private void navigator() {
        begin("navigator");
        TreeItem<NavValue> folder = child(tree().getRoot(), "Prove");
        if (folder == null) {
            fail("cartella Prove non trovata");
            return;
        }
        folder.setExpanded(true);
        until("la connessione nel navigator", () -> child(folder, profile.name()) != null, () -> {
            TreeItem<NavValue> connection = child(folder, profile.name());
            connection.setExpanded(true);
            String tablesLabel = I18n.t("nav.folder.tables");
            until("la cartella Tabelle", () -> child(connection, tablesLabel) != null, () -> {
                TreeItem<NavValue> tables = child(connection, tablesLabel);
                tables.setExpanded(true);
                until("le tabelle", () -> tables.getChildren().size() >= TABLES, () -> settle(() -> {
                    close("navigator", true);
                    // Lo scorrimento fino all'ultima tabella, come il tasto Fine, è uno scenario a parte.
                    begin("navigator-fine");
                    tree().scrollTo(tree().getRow(tables.getChildren().getLast()));
                    settle(() -> {
                        close("navigator-fine", true);
                        table(tables);
                    });
                }));
            });
        });
    }

    private void table(TreeItem<NavValue> tables) {
        begin("tabella");
        TreeItem<NavValue> item = child(tables, "righe");
        if (item == null || !(item.getValue() instanceof NavValue.Meta meta)) {
            fail("tabella righe non trovata nel navigator");
            return;
        }
        window.openObject(profile, meta.node(), ObjectEditorTab.Page.DATA);
        until("la prima pagina della tabella", () -> objectGrid() != null && !objectGrid().getItems().isEmpty(),
                () -> settle(() -> {
                    close("tabella", true);
                    ObjectEditorTab tab = objectTab();
                    tab.getTabPane().getTabs().remove(tab);
                    settle(SAMPLING ? () -> tableAgain(meta) : this::bigScript);
                }));
    }

    /** La stessa tabella una seconda volta: quello che resta non è il costo della prima. */
    private void tableAgain(NavValue.Meta meta) {
        begin("tabella-riapertura");
        window.openObject(profile, meta.node(), ObjectEditorTab.Page.DATA);
        until("la prima pagina della tabella", () -> objectGrid() != null && !objectGrid().getItems().isEmpty(),
                () -> settle(() -> {
                    close("tabella-riapertura", false);
                    ObjectEditorTab tab = objectTab();
                    tab.getTabPane().getTabs().remove(tab);
                    settle(this::bigScript);
                }));
    }

    private ObjectEditorTab objectTab() {
        for (javafx.scene.Node n : root().lookupAll(".tab-pane")) {
            for (javafx.scene.control.Tab t : ((javafx.scene.control.TabPane) n).getTabs()) {
                if (t instanceof ObjectEditorTab o) {
                    return o;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private TableView<List<Object>> objectGrid() {
        ObjectEditorTab tab = objectTab();
        if (tab == null || tab.getContent() == null) {
            return null;
        }
        return (TableView<List<Object>>) tab.getContent().lookup(".results .table-view");
    }

    /** Uno script da circa 1 MB: istruzioni brevi, come un file di migrazione. */
    static String script(int bytes) {
        StringBuilder sb = new StringBuilder(bytes + 100);
        int i = 0;
        while (sb.length() < bytes) {
            sb.append("-- passo ").append(i).append('\n');
            sb.append("UPDATE righe SET importo = importo * 1.01, nome = 'cliente ").append(i)
                    .append("' WHERE id = ").append(i).append(" AND creato >= '2026-01-01';\n");
            i++;
        }
        return sb.toString();
    }

    /** Quanto si aspettano i colori oltre testo e griglia: meno della pausa che chiude lo scenario. */
    private static final int COLORS_MS = 1_200;

    private void bigScript() {
        begin("script-1mb-apertura");
        String sql = script(SCRIPT_BYTES);
        times("script-1mb-apertura", sql.length());
        window.openEditor(profile, sql, false);
        until("l'editor dello script", () -> editor() != null && editor().code().getLength() >= SCRIPT_BYTES,
                // La colorazione parte 120 ms dopo l'ultima modifica: si aspetta che sia passata.
                () -> pause(1.5, () -> {
                    close("script-1mb-apertura", true);
                    // Il salto a metà dello script è uno scenario a parte: la scrittura misura solo i tasti.
                    begin("script-1mb-salto");
                    SqlEditorTab tab = editor();
                    tab.code().moveTo(tab.code().getLength() / 2);
                    tab.code().requestFollowCaret();
                    pause(1.0, () -> {
                        close("script-1mb-salto", true);
                        begin("script-1mb-scrittura");
                        type(tab, TYPED, () -> pause(1.5, () -> {
                            close("script-1mb-scrittura", true);
                            tab.getTabPane().getTabs().remove(tab);
                            settle(SAMPLING ? this::bigScriptAgain : this::execute);
                        }));
                    });
                }));
    }

    /** Lo script grande come prima cosa della sessione: nessuna tabella ha già pagato la prima griglia. */
    private void firstEditor() {
        begin(FIRST_EDITOR);
        String sql = script(SCRIPT_BYTES);
        boolean[] ready = times(FIRST_EDITOR, sql.length());
        window.openEditor(profile, sql, false);
        until("l'editor dello script", () -> ready[0], () -> pause(1.5, () -> {
            close(FIRST_EDITOR, true);
            report();
        }));
    }

    /**
     * Dopo quanto, da adesso, il testo è tutto nell'editor e la griglia vuota dei risultati è disposta.
     * Guarda la scena senza chiedere la griglia all'editor, che per darla la costruirebbe. Scrive anche
     * dopo quanto l'inizio del testo è a schermo ({@code visto_ms}) e in quanti fotogrammi il testo è
     * cresciuto: dicono se il ritardo sta prima del testo o nei pezzi. {@code visto_ms} si legge a layout
     * finito, con l'area disposta. {@code primo_ms} è letto all'inizio di un fotogramma, prima del layout:
     * dice quando il testo è nell'area, non quando si vede, e tra i due può esserci tutto il primo layout.
     * {@code colori_ms} è quando il primo carattere, un commento, ha il suo stile: a testo e griglia
     * arrivati lo si aspetta al massimo {@value #COLORS_MS} ms, poi vale -1.
     *
     * @return in posizione 0, vero quando ci sono tutti e due
     */
    private boolean[] times(String name, int length) {
        double[] colors = {-1};
        long start = System.nanoTime();
        double[] at = {-1, -1, -1, -1};
        int[] seen = {0, 0};
        boolean[] ready = {false};
        SqlEditorTab before = editor();
        javafx.scene.Scene scene = stage.getScene();
        Runnable look = () -> {
            SqlEditorTab tab = at[3] < 0 ? editor() : null;
            if (tab != null && tab != before && tab.code().getLength() > 0 && tab.code().getHeight() > 0) {
                at[3] = (System.nanoTime() - start) / 1e6;
            }
        };
        scene.addPostLayoutPulseListener(look);
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                SqlEditorTab tab = editor();
                if (tab == null || tab == before) {
                    return;
                }
                double ms = (System.nanoTime() - start) / 1e6;
                int size = tab.code().getLength();
                if (size > seen[0]) {
                    seen[0] = size;
                    seen[1]++;
                    at[2] = at[2] < 0 ? ms : at[2];
                }
                if (at[0] < 0 && !tab.loading() && tab.code().getLength() >= length) {
                    at[0] = ms;
                }
                if (at[1] < 0 && hasGrid(tab)) {
                    at[1] = ms;
                }
                if (colors[0] < 0 && size > 0 && !tab.code().getStyleOfChar(0).isEmpty()) {
                    colors[0] = ms;
                }
                ready[0] = at[0] >= 0 && at[1] >= 0;
                if (ready[0] && (colors[0] >= 0 || ms - Math.max(at[0], at[1]) > COLORS_MS) || ms > 60_000) {
                    stop();
                    scene.removePostLayoutPulseListener(look);
                    System.out.printf(Locale.ROOT, "BUDGET-TEMPO %s testo_ms=%.1f risultati_ms=%.1f primo_ms=%.1f "
                            + "visto_ms=%.1f fotogrammi=%d colori_ms=%.1f%n", name, at[0], at[1], at[2], at[3], seen[1],
                            colors[0]);
                }
            }
        }.start();
        return ready;
    }

    /** Lo script grande una seconda volta, come {@link #tableAgain}. */
    private void bigScriptAgain() {
        begin("script-1mb-riapertura");
        window.openEditor(profile, script(SCRIPT_BYTES), false);
        until("l'editor dello script", () -> editor() != null && editor().code().getLength() >= SCRIPT_BYTES,
                () -> pause(1.5, () -> {
                    close("script-1mb-riapertura", false);
                    SqlEditorTab tab = editor();
                    tab.getTabPane().getTabs().remove(tab);
                    settle(this::execute);
                }));
    }

    private SqlEditorTab editor() {
        List<SqlEditorTab> tabs = UiSmoke.editors(root());
        return tabs.isEmpty() ? null : tabs.getLast();
    }

    /** Scrive {@code n} caratteri, uno ogni 40 ms, come eventi di tastiera veri. */
    private void type(SqlEditorTab tab, int n, Runnable then) {
        if (n == 0) {
            then.run();
            return;
        }
        String ch = String.valueOf((char) ('a' + n % 26));
        Event.fireEvent(tab.code(), new KeyEvent(KeyEvent.KEY_TYPED, ch, "", KeyCode.UNDEFINED, false, false,
                false, false));
        pause(0.04, () -> type(tab, n - 1, then));
    }

    private void execute() {
        begin("esecuzione");
        window.openEditor(profile, "SELECT * FROM righe", true);
        until("la prima pagina", () -> grid() != null && !grid().getItems().isEmpty(), () -> {
            int[] last = {0};
            until("le pagine successive", () -> {
                int n = grid().getItems().size();
                javafx.scene.control.Button more = moreButton();
                if (n != last[0] && more != null && !more.isDisabled() && n < ROWS_WANTED) {
                    last[0] = n;
                    more.fire();
                }
                return n >= ROWS_WANTED;
            }, () -> settle(() -> {
                close("esecuzione", true);
                scroll();
            }));
        });
    }

    @SuppressWarnings("unchecked")
    private TableView<List<Object>> grid() {
        return (TableView<List<Object>>) root().lookup(".results .table-view");
    }

    private javafx.scene.control.Button moreButton() {
        String text = I18n.t("results.more");
        for (javafx.scene.Node n : root().lookupAll(".button")) {
            if (n instanceof javafx.scene.control.Button b && text.equals(b.getText()) && b.getScene() != null) {
                return b;
            }
        }
        return null;
    }

    private void scroll() {
        begin("scorrimento");
        if (!(grid().lookup(".virtual-flow") instanceof VirtualFlow<?> flow)) {
            fail("la griglia non ha un VirtualFlow");
            return;
        }
        List<Long> frames = new ArrayList<>(SCROLL_FRAMES);
        new AnimationTimer() {
            private long last;

            @Override
            public void handle(long now) {
                if (last != 0) {
                    frames.add(now - last);
                }
                last = now;
                if (frames.size() >= SCROLL_FRAMES) {
                    stop();
                    List<Long> sorted = frames.stream().sorted().toList();
                    System.out.printf(Locale.ROOT, "BUDGET-FOTOGRAMMI scorrimento n=%d p50_ms=%.1f p99_ms=%.1f "
                            + "massimo_ms=%.1f%n", sorted.size(), sorted.get(sorted.size() / 2) / 1e6,
                            sorted.get((int) Math.ceil(sorted.size() * 0.99) - 1) / 1e6, sorted.getLast() / 1e6);
                    settle(() -> {
                        close("scorrimento", true);
                        tabs(TABS);
                    });
                    return;
                }
                flow.scrollPixels(SCROLL_STEP);
            }
        }.start();
    }

    /** Apre {@code n} editor, uno ogni 100 ms, come chi preme Ctrl+T di seguito. */
    private void tabs(int n) {
        if (n == TABS) {
            begin("venti-schede");
        }
        if (n == 0) {
            settle(() -> {
                close("venti-schede", true);
                if (SAMPLING) {
                    tabsAgain();
                } else {
                    report();
                }
            });
            return;
        }
        window.openEditor(profile, "SELECT " + n, false);
        pause(0.1, () -> tabs(n - 1));
    }

    /**
     * Torna su ognuna delle venti schede e aspetta la sua griglia: una scheda lasciata a metà paga qui
     * ciò che in {@code venti-schede} non ha costruito.
     */
    private void tabsAgain() {
        List<SqlEditorTab> all = UiSmoke.editors(root());
        List<SqlEditorTab> opened = all.subList(Math.max(0, all.size() - TABS), all.size());
        countGrids("venti-schede", opened);
        begin("venti-schede-ritorno");
        tabAgain(opened, 0);
    }

    private void tabAgain(List<SqlEditorTab> opened, int i) {
        if (i == opened.size()) {
            settle(() -> {
                close("venti-schede-ritorno", false);
                countGrids("venti-schede-ritorno", opened);
                report();
            });
            return;
        }
        SqlEditorTab tab = opened.get(i);
        tab.getTabPane().getSelectionModel().select(tab);
        until("la griglia della scheda " + i, () -> hasGrid(tab), () -> pause(0.1, () -> tabAgain(opened, i + 1)));
    }

    private static void countGrids(String name, List<SqlEditorTab> opened) {
        System.out.printf(Locale.ROOT, "BUDGET-SCHEDE %s con_griglia=%d preparate=%d di=%d%n", name,
                opened.stream().filter(BudgetSmoke::hasGrid).count(),
                opened.stream().filter(BudgetSmoke::isPrepared).count(), opened.size());
    }

    /** Vero se la griglia dei risultati è stata disposta; guarda i nodi, senza chiederla alla scheda. */
    private static boolean hasGrid(SqlEditorTab tab) {
        return tab.getContent().lookup(".results") instanceof javafx.scene.layout.Region r && r.getHeight() > 0;
    }

    /** Vero se la preparazione della griglia è finita: averla a schermo non basta. */
    private static boolean isPrepared(SqlEditorTab tab) {
        return hasGrid(tab) && tab.getContent().lookup(".results") instanceof deer.client.app.editor.ResultsView grid
                && grid.prepared();
    }

    private void report() {
        stops();
        Map<String, Integer> where = new LinkedHashMap<>();
        for (FxThreadGuard.Violation v : FxThreadGuard.violations()) {
            where.merge(v.call() + " " + v.where(), 1, Integer::sum);
        }
        where.forEach((k, count) -> System.out.printf(Locale.ROOT, "BUDGET-JDBC %d %s%n", count, k));
        System.out.printf(Locale.ROOT, "BUDGET jdbc_dal_thread_grafico=%d%n", FxThreadGuard.violations().size());
        if (!where.isEmpty()) {
            failures.add(FxThreadGuard.violations().size() + " chiamate JDBC dal thread JavaFX");
        }
        failures.forEach(f -> System.out.println("BUDGET superato: " + f));
        System.out.println("BUDGET esito=" + (failures.isEmpty() ? "OK" : "FALLITO"));
        UiSmoke.snapshot(stage, System.getProperty("smoke.png", "ui-smoke.png"));
        done.run();
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("BUDGET fallita: " + what);
        report();
    }

    /** Due fotogrammi e mezzo secondo: il lavoro lasciato in coda finisce dentro lo scenario. */
    private void settle(Runnable r) {
        pause(0.5, r);
    }

    private static void pause(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    /** Controlla la condizione a ogni fotogramma; dopo 120 secondi rinuncia. */
    private void until(String what, BooleanSupplier condition, Runnable then) {
        long deadline = System.nanoTime() + 120_000_000_000L;
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (condition.getAsBoolean()) {
                    stop();
                    then.run();
                } else if (System.nanoTime() > deadline) {
                    stop();
                    fail("tempo scaduto aspettando " + what + " (" + scenario + ")");
                }
            }
        }.start();
    }

    private static int sizeFromEnv(String name, int fallback) {
        String v = System.getenv(name);
        try {
            return v == null || v.isBlank() ? fallback : Integer.parseInt(v.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
