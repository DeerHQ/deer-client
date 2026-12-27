package deer.client.app.editor;

import deer.client.app.PerfFrames;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionProfile;
import deer.client.core.perf.PerfTrace;
import deer.client.core.perf.Phase;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.ConnectionCounter;
import deer.client.engine.ExecutionOptions;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;

/**
 * Il modo «fasi» della prova dell'interfaccia: esegue dall'editor
 * la SELECT da 200 righe e la query aggregata con il registro delle fasi
 * spento e acceso, alternati nello stesso processo, e misura da fuori il
 * tempo dalla chiamata di «Esegui» al primo pulse dopo il risultato. Poi
 * controlla che editor e scheda Dati scrivano tutte le fasi in ordine con lo
 * stesso id, stampa il riepilogo e salva l'esportazione JSON accanto allo
 * screenshot. Conta anche le connessioni aperte per il profilo
 * ({@link ConnectionCounter}): dopo la prima esecuzione, le esecuzioni
 * ripetute dall'editor e gli «Aggiorna» della scheda Dati non devono aprirne
 * di nuove. Sul database di {@code scripts/smoke-home.py}.
 */
public final class FasiSmoke {
    static final String SELECT_200 = "SELECT * FROM ordini ORDER BY id LIMIT 200";
    static final String AGGREGATA = "SELECT c.nome, COUNT(*) AS ordini, ROUND(SUM(o.importo), 2) AS totale\n"
            + "FROM clienti c JOIN ordini o ON o.cliente_id = c.id\nGROUP BY c.nome ORDER BY totale DESC";
    private static final int WARMUP = Integer.getInteger("fasi.warmup", 5);
    private static final int RUNS = Integer.getInteger("fasi.runs", 200);
    /** Le esecuzioni per variante del confronto A/B a registro spento; 0 lo salta. */
    private static final int AB_RUNS = Integer.getInteger("fasi.ab", 200);
    /** Quante volte la variante «zavorra» ripete le chiamate al registro di un'esecuzione. */
    private static final int BALLAST = Integer.getInteger("fasi.zavorra", 10_000);
    /** Le fasi scritte nel buffer dalla prova delle allocazioni sul thread JavaFX. */
    private static final int ALLOCATION_MARKS = 1_000_000;
    /** Sempre 0, ma volatile: il JIT non può togliere né fondere le chiamate della zavorra. */
    private static volatile long zero;
    /** Le fasi che un'esecuzione dall'editor scrive con {@code mark}, più {@code fallita}. */
    private static final Phase[] OFF_PATH = {Phase.SPLIT, Phase.VARIABLES, Phase.SESSION_READY, Phase.SAFETY,
        Phase.QUEUED, Phase.DEQUEUED, Phase.CONNECTED, Phase.CURSOR_CLOSED, Phase.SENT, Phase.EXECUTED,
        Phase.RESULT_METADATA, Phase.FIRST_ROW, Phase.PAGE_READ, Phase.CONVERSION, Phase.FX_RETURN,
        Phase.FAILED};

    static final List<Phase> EDITOR = List.of(Phase.INPUT, Phase.SPLIT, Phase.VARIABLES, Phase.SESSION_READY,
            Phase.SAFETY, Phase.QUEUED, Phase.DEQUEUED, Phase.CONNECTED, Phase.CURSOR_CLOSED, Phase.SENT,
            Phase.EXECUTED, Phase.RESULT_METADATA, Phase.FIRST_ROW, Phase.PAGE_READ, Phase.CONVERSION,
            Phase.FX_RETURN, Phase.SHOWN, Phase.FIRST_FRAME, Phase.INTERACTIVE, Phase.DRAWN);
    static final List<Phase> DATA = List.of(Phase.INPUT, Phase.SESSION_READY, Phase.QUEUED, Phase.DEQUEUED,
            Phase.CONNECTED, Phase.CURSOR_CLOSED, Phase.SENT, Phase.EXECUTED, Phase.RESULT_METADATA,
            Phase.FIRST_ROW, Phase.PAGE_READ, Phase.CONVERSION, Phase.FX_RETURN, Phase.SHOWN, Phase.FIRST_FRAME,
            Phase.INTERACTIVE, Phase.DRAWN);
    /** La scheda Dati con la chiave primaria nota: pagina per chiave, il cursore aperto non si chiude. */
    static final List<Phase> DATA_BY_KEY = DATA.stream().filter(p -> p != Phase.CURSOR_CLOSED).toList();

    private final Stage stage;
    private final BiConsumer<ConnectionProfile, String> openEditor;
    private final BiConsumer<MetaNode, ObjectEditorTab.Page> openObject;
    private final ConnectionProfile profile;
    private final String base;
    private final Consumer<Boolean> finish;
    private final List<String> failures = new ArrayList<>();
    private final StringBuilder report = new StringBuilder();
    /** Le connessioni aperte dopo la prima operazione del gruppo che si sta ripetendo. */
    private ConnectionCounter.Counts afterFirst;

    public FasiSmoke(Stage stage, BiConsumer<ConnectionProfile, String> openEditor,
            BiConsumer<MetaNode, ObjectEditorTab.Page> openObject, ConnectionProfile profile, String png,
            Consumer<Boolean> finish) {
        this.stage = stage;
        this.openEditor = openEditor;
        this.openObject = openObject;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.finish = finish;
    }

    public void run() {
        offCost();
        offPathCost();
        fxAllocation();
        SqlEditorTab tab = open(SELECT_200);
        if (tab == null) {
            failures.add("editor non aperto");
            end();
            return;
        }
        Runnable traced = () -> measure(tab, "select200", RUNS, () -> {
            tab.code().replaceText(AGGREGATA);
            tab.code().moveTo(0);
            measure(tab, "aggregata", 30, () -> dataTab());
        });
        if (AB_RUNS > 0) {
            measureOff(tab, AB_RUNS, traced);
        } else {
            traced.run();
        }
    }

    /**
     * Tutte le chiamate al registro di un'esecuzione dall'editor, come le fa
     * il codice a registro spento: {@code begin}, una {@code mark} per fase,
     * {@code describe}, {@code withTrace} e {@link PerfFrames#afterShow}. L'id
     * passa ogni volta da un campo volatile, così il JIT non può fondere i
     * controlli: costa un po' più delle chiamate vere, mai meno.
     */
    static long offPath(Node node) {
        long id = PerfTrace.begin(PerfTrace.Source.EDITOR);
        for (Phase p : OFF_PATH) {
            PerfTrace.mark(id | zero, p);
        }
        PerfTrace.describe(id | zero, SELECT_200);
        ExecutionOptions options = ExecutionOptions.DEFAULT.withTrace(id | zero);
        PerfFrames.afterShow(id | zero, node);
        return options.trace() + id;
    }

    /** Il costo delle chiamate al registro di un'esecuzione, spento, sul thread JavaFX. */
    private void offPathCost() {
        PerfTrace.setMode(PerfTrace.Mode.OFF);
        Node node = stage.getScene().getRoot();
        long sink = 0;
        for (int round = 0; round < 3; round++) {
            long start = System.nanoTime();
            for (int i = 0; i < 1_000_000; i++) {
                sink += offPath(node);
            }
            long ns = System.nanoTime() - start;
            line("FASI costo-spento-esecuzione giro=%d ns/esecuzione=%.2f", round, ns / 1_000_000.0);
        }
        if (sink != 0) {
            failures.add("registro spento: begin ha dato un id diverso da 0");
        }
    }

    /**
     * Le allocazioni di {@code mark} a registro acceso sul thread JavaFX:
     * {@value #ALLOCATION_MARKS} fasi di un'esecuzione finta, contate con
     * {@code ThreadMXBean}. Con una registrazione JFR in corso gli stessi
     * eventi finiscono in {@code jdk.ObjectAllocationSample}, se ce ne sono.
     */
    private void fxAllocation() {
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        for (PerfTrace.Mode mode : List.of(PerfTrace.Mode.ON, PerfTrace.Mode.JFR)) {
            PerfTrace.setMode(mode);
            long id = Long.MAX_VALUE - mode.ordinal();
            for (int i = 0; i < 100_000; i++) {
                PerfTrace.mark(id, Phase.SENT);
            }
            long before = threads.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            for (int i = 0; i < ALLOCATION_MARKS; i++) {
                PerfTrace.mark(id, Phase.SENT);
            }
            long ns = System.nanoTime() - start;
            long bytes = threads.getCurrentThreadAllocatedBytes() - before;
            line("FASI allocazioni-thread-fx modo=%s fasi=%d byte=%d byte/fase=%.4f ns/fase=%.1f",
                    mode.name().toLowerCase(Locale.ROOT), ALLOCATION_MARKS, bytes, bytes / (double) ALLOCATION_MARKS,
                    ns / (double) ALLOCATION_MARKS);
            if (mode == PerfTrace.Mode.ON && bytes >= 64 * 1024) {
                failures.add("mark alloca sul thread JavaFX: " + bytes + " byte in " + ALLOCATION_MARKS + " fasi");
            }
        }
        PerfTrace.setMode(PerfTrace.Mode.OFF);
        PerfTrace.reset();
    }

    /**
     * Il confronto A/B a registro spento, nello stesso processo: tre varianti
     * alternate in ordine casuale (seme fisso), {@code runs} esecuzioni
     * ciascuna. A e A' sono la stessa cosa (spento): la loro differenza è il
     * rumore della misura. Z è spento più {@code fasi.zavorra} volte (10.000 di norma) le
     * chiamate al registro di un'esecuzione ({@link #offPath}), fatte sul
     * thread JavaFX dentro il tempo misurato: dice quanto pesano, in grande.
     */
    private void measureOff(SqlEditorTab tab, int runs, Runnable next) {
        int warm = 3 * WARMUP;
        int total = warm + 3 * runs;
        long[][] samples = new long[3][runs];
        long[][] frames = new long[3][runs];
        int[] filled = new int[3];
        int[] order = new int[total];
        Random random = new Random(107);
        for (int t = 0; t < total; t += 3) {
            int[] perm = {0, 1, 2};
            for (int j = 2; j > 0; j--) {
                int r = random.nextInt(j + 1);
                int x = perm[j];
                perm[j] = perm[r];
                perm[r] = x;
            }
            for (int j = 0; j < 3 && t + j < total; j++) {
                order[t + j] = perm[j];
            }
        }
        Node node = stage.getScene().getRoot();
        long[] sink = {0};
        int[] i = {0};
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (i[0] >= total) {
                summarizeOff("mostrato", samples, sink[0]);
                summarizeOff("primo-pulse", frames, sink[0]);
                next.run();
                return;
            }
            int k = i[0]++;
            int variant = order[k];
            PerfTrace.setMode(PerfTrace.Mode.OFF);
            Runnable before = variant != 2 ? null : () -> {
                for (int b = 0; b < BALLAST; b++) {
                    sink[0] += offPath(node);
                }
            };
            once(tab, before, (shown, frame) -> {
                if (k >= warm) {
                    frames[variant][filled[variant]] = frame;
                    samples[variant][filled[variant]++] = shown;
                }
                Platform.runLater(() -> Platform.runLater(step[0]));
            });
        };
        step[0].run();
    }

    private void summarizeOff(String metric, long[][] samples, long sink) {
        double a = median(samples[0]) / 1e6;
        double a2 = median(samples[1]) / 1e6;
        double z = median(samples[2]) / 1e6;
        double[] ci = bootstrapDiff(samples[1], samples[0]);
        double[] zci = bootstrapDiff(samples[2], samples[0]);
        String text = String.format(Locale.ROOT, "spento-ab %s n=%d zavorra=%d mediana-A=%.3f ms mediana-A'=%.3f ms "
                + "mediana-Z=%.3f ms%n", metric, samples[0].length, BALLAST, a, a2, z)
                + String.format(Locale.ROOT, "spento-ab %s A'-A=%.3f ms (%.2f%%) ic95=[%.3f, %.3f] ms%n", metric,
                        a2 - a, 100 * (a2 - a) / a, ci[0], ci[1])
                + String.format(Locale.ROOT, "spento-ab %s Z-A=%.3f ms (%.2f%%) ic95=[%.3f, %.3f] ms "
                        + "-> per-esecuzione=%.2f ns%n", metric, z - a, 100 * (z - a) / a, zci[0], zci[1],
                        (z - a) * 1e6 / BALLAST);
        text.lines().forEach(l -> line("FASI %s", l));
        if (sink != 0) {
            failures.add("registro spento: begin ha dato un id diverso da 0");
        }
        report.append(text);
    }

    /** L'intervallo al 95% della differenza delle mediane (b - a), in ms: bootstrap a percentili, seme fisso. */
    static double[] bootstrapDiff(long[] b, long[] a) {
        Random rng = new Random(107);
        int rounds = 2000;
        double[] diffs = new double[rounds];
        long[] rb = new long[b.length];
        long[] ra = new long[a.length];
        for (int r = 0; r < rounds; r++) {
            for (int j = 0; j < rb.length; j++) {
                rb[j] = b[rng.nextInt(b.length)];
            }
            for (int j = 0; j < ra.length; j++) {
                ra[j] = a[rng.nextInt(a.length)];
            }
            diffs[r] = (median(rb) - median(ra)) / 1e6;
        }
        Arrays.sort(diffs);
        return new double[] {diffs[(int) (0.025 * rounds)], diffs[(int) (0.975 * rounds) - 1]};
    }

    /** Il costo di una fase con il registro spento: la parte che resta nel codice di tutti. */
    private void offCost() {
        PerfTrace.setMode(PerfTrace.Mode.OFF);
        long sink = 0;
        for (int round = 0; round < 3; round++) {
            long start = System.nanoTime();
            for (int i = 0; i < 10_000_000; i++) {
                PerfTrace.mark(i & 1, Phase.SENT);
                sink += i;
            }
            long ns = System.nanoTime() - start;
            line("FASI costo-spento giro=%d ns/fase=%.2f", round, ns / 10_000_000.0);
        }
        if (sink == 42) {
            line("FASI");
        }
    }

    private SqlEditorTab open(String sql) {
        openEditor.accept(profile, sql);
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e && e.isSelected()) {
                    e.code().moveTo(0);
                    return e;
                }
            }
        }
        return null;
    }

    /**
     * Esegue la query dell'editor {@code WARMUP + runs} volte per modo,
     * alternando spento e acceso, e confronta le mediane.
     */
    private void measure(SqlEditorTab tab, String name, int runs, Runnable next) {
        int total = 2 * (WARMUP + runs);
        long[] off = new long[runs];
        long[] on = new long[runs];
        long[] offShown = new long[runs];
        long[] onShown = new long[runs];
        List<Long> onIds = new ArrayList<>();
        int[] i = {0};
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (i[0] >= total) {
                connections(name, total - 1);
                summarize(name, off, on, onIds);
                compare(name + " mostrato", offShown, onShown);
                next.run();
                return;
            }
            int k = i[0]++;
            boolean traced = k % 2 == 1;
            PerfTrace.setMode(traced ? PerfTrace.Mode.ON : PerfTrace.Mode.OFF);
            once(tab, null, (shown, ns) -> {
                if (k == 0) {
                    afterFirst = ConnectionCounter.of(profile.id());
                }
                int n = k / 2 - WARMUP;
                if (n >= 0) {
                    (traced ? on : off)[n] = ns;
                    (traced ? onShown : offShown)[n] = shown;
                    if (traced) {
                        onIds.add(lastId());
                    }
                }
                if (traced) {
                    // Il registro si spegne al giro dopo: prima deve arrivare «disegnato», dal thread del disegno.
                    Platform.runLater(() -> waitInteractive(step[0]));
                } else {
                    Platform.runLater(() -> Platform.runLater(step[0]));
                }
            });
        };
        PerfTrace.reset();
        step[0].run();
    }

    /** I due tempi di un'esecuzione misurati dalla prova, in ns dalla chiamata di «Esegui». */
    interface Timed {
        void accept(long shown, long frame);
    }

    /**
     * Un'esecuzione. Parte subito dopo un pulse, così ogni esecuzione trova
     * il thread JavaFX nello stesso punto del ciclo dei pulse. Misura due
     * tempi dalla chiamata di «Esegui»: fino a quando l'editor smette di
     * eseguire (risultato mostrato, «Ctrl+Invio → prima pagina») e fino al
     * primo pulse con l'editor fermo.
     */
    private void once(SqlEditorTab tab, Runnable before, Timed done) {
        Scene scene = stage.getScene();
        Runnable[] align = new Runnable[1];
        align[0] = () -> {
            scene.removePostLayoutPulseListener(align[0]);
            Platform.runLater(() -> start(tab, before, done));
        };
        scene.addPostLayoutPulseListener(align[0]);
        Platform.requestNextPulse();
    }

    private void start(SqlEditorTab tab, Runnable before, Timed done) {
        Scene scene = stage.getScene();
        long[] shown = {0};
        long start = System.nanoTime();
        javafx.beans.value.ChangeListener<Boolean> stopped = new javafx.beans.value.ChangeListener<>() {
            @Override
            public void changed(javafx.beans.value.ObservableValue<? extends Boolean> o, Boolean was, Boolean now) {
                if (!now) {
                    shown[0] = System.nanoTime() - start;
                    tab.runningProperty().removeListener(this);
                }
            }
        };
        tab.runningProperty().addListener(stopped);
        if (before != null) {
            before.run();
        }
        tab.runCurrent();
        Runnable[] listener = new Runnable[1];
        listener[0] = () -> {
            if (tab.isRunning()) {
                Platform.requestNextPulse();
                return;
            }
            long ns = System.nanoTime() - start;
            scene.removePostLayoutPulseListener(listener[0]);
            tab.runningProperty().removeListener(stopped);
            done.accept(shown[0] > 0 ? shown[0] : ns, ns);
        };
        scene.addPostLayoutPulseListener(listener[0]);
        Platform.requestNextPulse();
    }

    /**
     * Le connessioni aperte durante le ripetizioni: nessuna, a parte quella
     * dei metadati se si stava ancora aprendo in background alla prima.
     */
    private void connections(String name, int repeated) {
        ConnectionCounter.Counts now = ConnectionCounter.of(profile.id());
        ConnectionCounter.Counts opened = now.minus(afterFirst);
        line("FASI %s connessioni ripetizioni=%d nuove=%d (%s) aperte-dall'avvio: %s", name, repeated,
                opened.total(), opened, now);
        if (opened.total() - opened.metadata() != 0 || opened.metadata() > 1) {
            failures.add(name + ": " + opened.total() + " connessioni nuove in " + repeated + " ripetizioni ("
                    + opened + ")");
        }
    }

    private static long lastId() {
        List<PerfTrace.Execution> recent = PerfTrace.recent(java.time.Duration.ofMinutes(10));
        return recent.isEmpty() ? 0 : recent.getLast().id();
    }

    /** Spento contro acceso su un tempo: mediane, differenza e il suo intervallo al 95%. */
    private void compare(String name, long[] off, long[] on) {
        double medOff = median(off) / 1e6;
        double medOn = median(on) / 1e6;
        double[] ci = bootstrapDiff(on, off);
        String text = String.format(Locale.ROOT, "%s n=%d mediana-spento=%.3f ms mediana-acceso=%.3f ms "
                + "differenza=%.3f ms (%.2f%%) ic95=[%.3f, %.3f] ms", name, off.length, medOff, medOn,
                medOn - medOff, 100 * (medOn - medOff) / medOff, ci[0], ci[1]);
        line("FASI %s", text);
        report.append(text).append('\n');
    }

    private void summarize(String name, long[] off, long[] on, List<Long> onIds) {
        compare(name + " primo-pulse", off, on);
        List<PerfTrace.Execution> traced = PerfTrace.recent(java.time.Duration.ofMinutes(10)).stream()
                .filter(e -> onIds.contains(e.id())).toList();
        int ordered = 0;
        double explained = 0;
        for (int j = 0; j < traced.size(); j++) {
            PerfTrace.Execution e = traced.get(j);
            if (e.phases().equals(EDITOR)) {
                ordered++;
            }
            long last = e.steps().getLast().offsetNanos();
            long firstFrame = e.steps().stream().filter(s -> s.phase() == Phase.FIRST_FRAME).findFirst()
                    .map(PerfTrace.Execution.Step::offsetNanos).orElse(0L);
            explained += firstFrame > 0 ? (double) firstFrame / Math.max(1, on[j]) : 0;
            if (j == 0 && last > 0) {
                line("FASI %s fasi-della-prima=%s", name, e.phases());
            }
        }
        line("FASI %s esecuzioni-tracciate=%d con-tutte-le-fasi-in-ordine=%d primo-frame-tracciato/misura-esterna=%.1f%%",
                name, traced.size(), ordered, traced.isEmpty() ? 0 : 100 * explained / traced.size());
        if (ordered != traced.size() || traced.size() != on.length) {
            failures.add(name + ": fasi mancanti o fuori ordine in " + (on.length - ordered) + " esecuzioni");
        }
        report.append("== ").append(name).append('\n').append(PerfTrace.summaryText(traced));
        System.out.print(PerfTrace.summaryText(traced).lines().map(l -> "FASI " + name + " " + l + "\n")
                .reduce("", String::concat));
    }

    /** La scheda Dati: «Aggiorna» cinque volte con il registro acceso. */
    private void dataTab() {
        PerfTrace.setMode(PerfTrace.Mode.ON);
        PerfTrace.reset();
        openObject.accept(new MetaNode(MetaKind.TABLE, "ordini", null, null, null, null, "", false),
                ObjectEditorTab.Page.DATA);
        ObjectEditorTab object = null;
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof ObjectEditorTab o && o.isSelected()) {
                    object = o;
                }
            }
        }
        if (object == null) {
            failures.add("scheda Dati non aperta");
            end();
            return;
        }
        ObjectEditorTab tab = object;
        int[] left = {5};
        // Le letture attese: quella dell'apertura, che può partire in ritardo (i filtri si leggono in
        // sottofondo e intanto loadData non fa niente), poi una per ogni «Aggiorna».
        int[] wanted = {1};
        Runnable[] step = new Runnable[1];
        step[0] = () -> waitInteractive(wanted[0], () -> {
            if (left[0] == 4) {
                afterFirst = ConnectionCounter.of(profile.id());
            }
            if (left[0]-- > 0) {
                wanted[0]++;
                tab.loadData();
                Platform.runLater(step[0]);
            } else {
                checkData();
            }
        });
        step[0].run();
    }

    /** Aspetta che ogni esecuzione cominciata sia arrivata a «disegnato», l'ultima fase. */
    private void waitInteractive(Runnable next) {
        waitInteractive(0, next);
    }

    /** Come sopra, ma aspetta anche che le letture della scheda Dati cominciate siano almeno {@code reads}. */
    private void waitInteractive(int reads, Runnable next) {
        long deadline = System.nanoTime() + 20_000_000_000L;
        Runnable[] poll = new Runnable[1];
        poll[0] = () -> {
            List<PerfTrace.Execution> recent = PerfTrace.recent(java.time.Duration.ofMinutes(10));
            boolean pending = recent.stream().anyMatch(e -> !e.has(Phase.DRAWN))
                    || recent.stream().filter(e -> "dati".equals(e.source())).count() < reads;
            if (pending && System.nanoTime() < deadline) {
                javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(
                        javafx.util.Duration.millis(20));
                p.setOnFinished(e -> poll[0].run());
                p.play();
            } else {
                next.run();
            }
        };
        poll[0].run();
    }

    private void checkData() {
        connections("dati", 4);
        List<PerfTrace.Execution> data = PerfTrace.recent(java.time.Duration.ofMinutes(10)).stream()
                .filter(e -> "dati".equals(e.source())).toList();
        long ok = data.stream().filter(e -> e.phases().equals(DATA) || e.phases().equals(DATA_BY_KEY)).count();
        line("FASI dati esecuzioni=%d con-tutte-le-fasi-in-ordine=%d", data.size(), ok);
        if (!data.isEmpty()) {
            line("FASI dati fasi-della-prima=%s", data.getFirst().phases());
        }
        if (data.size() < 5 || ok != data.size()) {
            failures.add("scheda Dati: " + data.size() + " esecuzioni, " + ok + " con tutte le fasi in ordine");
        }
        report.append("== dati\n").append(PerfTrace.summaryText(data));
        try {
            Files.writeString(Path.of(base + "-fasi.json"), PerfTrace.exportJson(java.time.Duration.ofMinutes(10)));
            Files.writeString(Path.of(base + "-fasi.txt"), report.toString());
            line("FASI rapporto=%s-fasi.txt esportazione=%s-fasi.json", base, base);
        } catch (java.io.IOException e) {
            failures.add("scrittura del rapporto: " + e);
        }
        end();
    }

    private static double median(long[] values) {
        long[] v = values.clone();
        Arrays.sort(v);
        return v.length % 2 == 1 ? v[v.length / 2] : (v[v.length / 2 - 1] + v[v.length / 2]) / 2.0;
    }

    private void line(String format, Object... args) {
        System.out.println(String.format(Locale.ROOT, format, args));
    }

    private void end() {
        PerfTrace.setMode(PerfTrace.Mode.OFF);
        failures.forEach(f -> System.out.println("FASI fallito: " + f));
        finish.accept(failures.isEmpty());
    }
}
