package deer.client.app;

import deer.client.app.navigator.NavValue;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionProfile;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import javafx.animation.AnimationTimer;
import javafx.scene.Parent;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.control.skin.VirtualFlow;
import javafx.stage.Stage;

/**
 * Misure dell'interfaccia vera, sulla cartella preparata da
 * {@code scripts/perf-home.py}: avvio fino alla prima finestra usabile,
 * memoria a riposo, navigator con 10.000 tabelle, apertura della tabella da 1
 * milione di righe e prima pagina, griglia, scorrimento (tempi dei
 * fotogrammi), memoria sotto carico. Si lancia con
 * {@code ./gradlew :app-desktop:uiSmoke -PsmokeArgs=perf}: le righe
 * {@code BENCH <metrica> <valore>} sono per un programma, le righe {@code PERF} sono per chi legge.
 * Le dimensioni vengono da {@code DEER_PERF_TABLES} e
 * {@code DEER_PERF_ROWS_WANTED}, scritte dallo script per la variante leggera.
 */
final class UiPerf {
    private static final int TABLES = sizeFromEnv("DEER_PERF_TABLES", 10_000);
    private static final int ROWS_WANTED = sizeFromEnv("DEER_PERF_ROWS_WANTED", 50_000);
    /** Fotogrammi dello scorrimento misurato, e pixel per fotogramma: circa due righe. */
    private static final int SCROLL_FRAMES = 600;
    private static final double SCROLL_STEP = 48;
    /** Un fotogramma più lungo di così si vede come uno scatto (meno di 30 al secondo). */
    private static final long SLOW_FRAME_NS = 33_400_000L;

    private final Stage stage;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final Runnable done;
    private final List<String> failures = new ArrayList<>();
    /** I fotogrammi sopra 33 ms, descritti per capire da dove vengono: si stampano a scorrimento finito. */
    private final List<String> slowFrames = new ArrayList<>();

    UiPerf(Stage stage, MainWindow window, ConnectionProfile profile, Runnable done) {
        this.stage = stage;
        this.window = window;
        this.profile = profile;
        this.done = done;
    }

    List<String> failures() {
        return failures;
    }

    void run() {
        // La finestra è usabile quando il primo fotogramma è disegnato: si misura al primo impulso.
        nextPulse(() -> {
            long sinceJvm = System.currentTimeMillis() - ManagementFactory.getRuntimeMXBean().getStartTime();
            System.out.printf(Locale.ROOT, "PERF avvio: finestra disegnata %d ms dopo la partenza della JVM%n",
                    sinceJvm);
            bench("avvio.finestra_ms", sinceJvm);
            System.out.printf(Locale.ROOT, "BENCH-INFO jdk %s%nBENCH-INFO javafx %s%n",
                    System.getProperty("java.runtime.version"), System.getProperty("javafx.runtime.version"));
            // Memoria a riposo: la finestra aperta, nessuna connessione, due secondi senza fare nulla.
            javafx.animation.PauseTransition rest = new javafx.animation.PauseTransition(
                    javafx.util.Duration.seconds(2));
            rest.setOnFinished(e -> {
                memory("riposo", "a riposo, finestra aperta senza connessioni");
                navigator();
            });
            rest.play();
        });
    }

    @SuppressWarnings("unchecked")
    private TreeView<NavValue> tree() {
        return (TreeView<NavValue>) root().lookup(".tree-view");
    }

    private Parent root() {
        return stage.getScene().getRoot();
    }

    private static TreeItem<NavValue> child(TreeItem<NavValue> parent, String label) {
        return parent.getChildren().stream().filter(i -> i.getValue().label().equals(label)).findFirst()
                .orElse(null);
    }

    /** Apre la connessione dal navigator e misura la cartella Tabelle. */
    private void navigator() {
        TreeItem<NavValue> folder = child(tree().getRoot(), "Prove");
        if (folder == null) {
            fail("cartella Prove non trovata");
            return;
        }
        folder.setExpanded(true);
        until("la connessione nel navigator", () -> child(folder, profile.name()) != null, () -> {
            TreeItem<NavValue> connection = child(folder, profile.name());
            long connectStart = System.nanoTime();
            connection.setExpanded(true);
            String tablesLabel = I18n.t("nav.folder.tables");
            until("la cartella Tabelle", () -> child(connection, tablesLabel) != null, () -> {
                System.out.printf(Locale.ROOT, "PERF navigator: connessione aperta e cartelle mostrate in %.0f ms%n",
                        ms(connectStart));
                TreeItem<NavValue> tables = child(connection, tablesLabel);
                long start = System.nanoTime();
                tables.setExpanded(true);
                until("le tabelle", () -> tables.getChildren().size() >= TABLES, () -> {
                    System.out.printf(Locale.ROOT, "PERF navigator: %d tabelle mostrate in %.0f ms%n",
                            tables.getChildren().size(), ms(start));
                    bench("navigator.tabelle_ms", ms(start));
                    long scroll = System.nanoTime();
                    tree().scrollTo(tree().getRow(tables.getChildren().getLast()));
                    nextPulse(() -> {
                        System.out.printf(Locale.ROOT, "PERF navigator: scorrimento fino all'ultima tabella in "
                                + "%.0f ms%n", ms(scroll));
                        openTable(tables);
                    });
                });
            });
        });
    }

    /**
     * Apre la tabella da 1 milione di righe dal navigator, sulla pagina Dati,
     * come un doppio clic, e misura fino alla prima pagina mostrata.
     */
    private void openTable(TreeItem<NavValue> tables) {
        TreeItem<NavValue> item = child(tables, "righe");
        if (item == null || !(item.getValue() instanceof NavValue.Meta meta)) {
            fail("tabella righe non trovata nel navigator");
            return;
        }
        long start = System.nanoTime();
        window.openObject(profile, meta.node(), ObjectEditorTab.Page.DATA);
        until("la prima pagina della tabella", () -> objectGrid() != null && !objectGrid().getItems().isEmpty(),
                () -> {
                    System.out.printf(Locale.ROOT, "PERF tabella: aperta dal navigator, prima pagina (%d righe) "
                            + "mostrata in %.0f ms%n", objectGrid().getItems().size(), ms(start));
                    bench("tabella.prima_pagina_ms", ms(start));
                    // La scheda si chiude: la griglia dopo è quella dell'editor SQL.
                    ObjectEditorTab tab = objectTab();
                    tab.getTabPane().getTabs().remove(tab);
                    nextPulse(this::grid);
                });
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

    /** Esegue la SELECT sulla tabella grande e misura la griglia. */
    private void grid() {
        long start = System.nanoTime();
        window.openEditor(profile, "SELECT * FROM righe", true);
        until("la prima pagina", () -> table() != null && !table().getItems().isEmpty(), () -> {
            System.out.printf(Locale.ROOT, "PERF griglia: prima pagina (%d righe) mostrata in %.0f ms%n",
                    table().getItems().size(), ms(start));
            bench("griglia.prima_pagina_ms", ms(start));
            long moreStart = System.nanoTime();
            int[] last = {0};
            until("le pagine successive", () -> {
                int n = table().getItems().size();
                javafx.scene.control.Button more = moreButton();
                if (n != last[0] && more != null && !more.isDisabled() && n < ROWS_WANTED) {
                    last[0] = n;
                    more.fire();
                }
                return n >= ROWS_WANTED;
            }, () -> {
                System.out.printf(Locale.ROOT, "PERF griglia: %d righe caricate una pagina alla volta in %.0f ms%n",
                        table().getItems().size(), ms(moreStart));
                bench("griglia.pagine_ms", ms(moreStart));
                scroll();
            });
        });
    }

    /**
     * Scorre la griglia piena verso il basso, due righe per fotogramma, e
     * misura l'intervallo tra un fotogramma e il successivo. JavaFX disegna
     * al massimo 60 fotogrammi al secondo: 16,7 ms è il valore migliore.
     */
    private void scroll() {
        if (!(table().lookup(".virtual-flow") instanceof VirtualFlow<?> flow)) {
            fail("la griglia non ha un VirtualFlow");
            return;
        }
        List<Long> frames = new ArrayList<>(SCROLL_FRAMES);
        new AnimationTimer() {
            private long last;
            private long lastGcMs = gcMillis();

            @Override
            public void handle(long now) {
                if (last != 0) {
                    frames.add(now - last);
                    long gcMs = gcMillis();
                    if (now - last > SLOW_FRAME_NS) {
                        slowFrames.add(String.format(Locale.ROOT, "fotogramma %d di %.1f ms, a %.3f s "
                                + "dall'avvio della JVM, GC %d ms", frames.size(), (now - last) / 1e6,
                                ManagementFactory.getRuntimeMXBean().getUptime() / 1000.0, gcMs - lastGcMs));
                    }
                    lastGcMs = gcMs;
                }
                last = now;
                if (frames.size() >= SCROLL_FRAMES) {
                    stop();
                    scrolled(flow, frames);
                    return;
                }
                flow.scrollPixels(SCROLL_STEP);
            }
        }.start();
    }

    /** Tempo passato finora nelle raccolte del GC, in millisecondi, di tutti i raccoglitori. */
    private static long gcMillis() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(gc -> Math.max(0, gc.getCollectionTime())).sum();
    }

    private void scrolled(VirtualFlow<?> flow, List<Long> frames) {
        int first = flow.getFirstVisibleCell() == null ? 0 : flow.getFirstVisibleCell().getIndex();
        if (first == 0) {
            fail("la griglia non è scorsa");
            return;
        }
        long slow = frames.stream().filter(f -> f > SLOW_FRAME_NS).count();
        for (long f : frames) {
            bench("scorrimento.fotogramma_ms", f / 1e6);
        }
        bench("scorrimento.fotogrammi_lenti", slow);
        List<Long> sorted = frames.stream().sorted().toList();
        System.out.printf(Locale.ROOT, "PERF scorrimento: %d fotogrammi fino alla riga %d, mediana %.1f ms, p95 "
                + "%.1f ms, massimo %.1f ms, %d sopra 33 ms%n", frames.size(), first,
                sorted.get(sorted.size() / 2) / 1e6, sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1) / 1e6,
                sorted.getLast() / 1e6, slow);
        slowFrames.forEach(f -> System.out.println("PERF scorrimento lento: " + f));
        memory("carico", "con " + TABLES + " tabelle nel navigator e " + table().getItems().size()
                + " righe in griglia");
        // La schermata dopo le misure: navigator in fondo, griglia scorsa.
        UiSmoke.snapshot(stage, System.getProperty("smoke.png", "ui-smoke.png"));
        done.run();
    }

    /** Heap in uso dopo tre GC e memoria residente del processo, in MB. */
    private static void memory(String phase, String what) {
        for (int i = 0; i < 3; i++) {
            System.gc();
        }
        long heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() / (1024 * 1024);
        long rss = residentMb();
        System.out.printf(Locale.ROOT, "PERF memoria %s: heap in uso %d MB, memoria residente %s%n", what, heap,
                rss < 0 ? "non letta" : rss + " MB");
        bench("memoria." + phase + "_heap_mb", heap);
        if (rss >= 0) {
            bench("memoria." + phase + "_rss_mb", rss);
        }
    }

    /**
     * La memoria residente del processo (RSS), in MB: da {@code /proc} su
     * Linux, da {@code ps} su macOS, il working set su Windows; -1 dove non si legge.
     */
    static long residentMb() {
        try {
            java.nio.file.Path status = java.nio.file.Path.of("/proc/self/status");
            if (java.nio.file.Files.isReadable(status)) {
                for (String line : java.nio.file.Files.readAllLines(status)) {
                    if (line.startsWith("VmRSS:")) {
                        return Long.parseLong(line.replaceAll("\\D", "")) / 1024;
                    }
                }
            }
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
                WindowsProcess.Memory memory = WindowsProcess.memory();
                return memory == null ? -1 : memory.workingSet() / (1024 * 1024);
            }
            Process ps = new ProcessBuilder("ps", "-o", "rss=", "-p", Long.toString(ProcessHandle.current().pid()))
                    .redirectErrorStream(true).start();
            String out = new String(ps.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.US_ASCII)
                    .strip();
            return ps.waitFor() == 0 && out.matches("\\d+") ? Long.parseLong(out) / 1024 : -1;
        } catch (java.io.IOException | RuntimeException e) {
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    private static void bench(String metric, double value) {
        System.out.printf(Locale.ROOT, "BENCH %s %.3f%n", metric, value);
    }

    private static int sizeFromEnv(String name, int fallback) {
        String v = System.getenv(name);
        try {
            return v == null || v.isBlank() ? fallback : Integer.parseInt(v.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    @SuppressWarnings("unchecked")
    private TableView<List<Object>> table() {
        return (TableView<List<Object>>) root().lookup(".results .table-view");
    }

    /** Il pulsante che chiede la pagina successiva. */
    private javafx.scene.control.Button moreButton() {
        String text = I18n.t("results.more");
        for (javafx.scene.Node n : root().lookupAll(".button")) {
            if (n instanceof javafx.scene.control.Button b && text.equals(b.getText()) && b.getScene() != null) {
                return b;
            }
        }
        return null;
    }

    private static double ms(long start) {
        return (System.nanoTime() - start) / 1e6;
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("PERF fallita: " + what);
        done.run();
    }

    private static void nextPulse(Runnable r) {
        new AnimationTimer() {
            private int frames;

            @Override
            public void handle(long now) {
                if (++frames >= 2) {
                    stop();
                    r.run();
                }
            }
        }.start();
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
                    fail("tempo scaduto aspettando " + what);
                }
            }
        }.start();
    }
}
