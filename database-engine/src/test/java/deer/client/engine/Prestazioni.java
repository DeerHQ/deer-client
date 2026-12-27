package deer.client.engine;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Misure ripetibili del motore su SQLite, in un database temporaneo:
 * navigator su 10.000 tabelle, risultato da 1 milione di righe a pagine,
 * memoria. Si lancia con {@code ./gradlew :database-engine:perf}; ogni misura
 * si ripete e si riporta la mediana, con il minimo e il massimo. I numeri
 * valgono solo insieme alla macchina su cui sono presi.
 */
public final class Prestazioni {
    private static final int TABLES = 10_000;
    private static final int ROWS = 1_000_000;
    private static final int PAGE = 200;
    private static final int RUNS = 5;

    private Prestazioni() {
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("deer-client-perf");
        Path many = dir.resolve("tabelle.db");
        Path big = dir.resolve("righe.db");
        long t = System.nanoTime();
        createTables(many);
        createRows(big);
        System.out.printf(Locale.ROOT, "PERF preparazione: %d tabelle e %d righe in %.1f s%n", TABLES, ROWS,
                (System.nanoTime() - t) / 1e9);
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));

        List<Double> navigator = new ArrayList<>();
        for (int i = 0; i < RUNS; i++) {
            try (var s = factory.open(profile(many), null)) {
                long start = System.nanoTime();
                var md = s.metadata();
                MetaNode folder = md.roots().join().stream().filter(n -> n.folderOf() == MetaKind.TABLE)
                        .findFirst().orElseThrow();
                int n = md.children(folder).join().size();
                navigator.add(ms(start));
                check(n == TABLES, "il navigator vede " + n + " tabelle");
            }
        }
        report("navigator, cartella Tabelle con 10.000 tabelle (connessione inclusa)", navigator);

        List<Double> firstPage = new ArrayList<>();
        List<Double> allPages = new ArrayList<>();
        long heapPerRow = 0;
        for (int i = 0; i < RUNS; i++) {
            try (var s = factory.open(profile(big), null)) {
                long start = System.nanoTime();
                var first = (ExecutionResult.Rows) s.execute("SELECT * FROM righe",
                        new ExecutionOptions(1000, PAGE, false)).join();
                firstPage.add(ms(start));
                List<List<Object>> kept = new ArrayList<>(first.rows());
                long before = usedHeap();
                boolean more = first.hasMore();
                while (more) {
                    var page = s.fetchMore(5000).join();
                    kept.addAll(page.rows());
                    more = page.hasMore();
                }
                allPages.add(ms(start));
                check(kept.size() == ROWS, "righe lette " + kept.size());
                heapPerRow = (usedHeap() - before) / kept.size();
                kept.clear();
            }
        }
        report("prima pagina (200 righe) di SELECT su 1.000.000 righe", firstPage);
        report("tutte le 1.000.000 righe a pagine da 5.000", allPages);
        System.out.printf(Locale.ROOT, "PERF memoria: circa %d byte per riga caricata (4 colonne), %.0f MB per un "
                + "milione di righe%n", heapPerRow, heapPerRow * (double) ROWS / (1024 * 1024));
        System.out.printf(Locale.ROOT, "PERF heap massimo della JVM: %d MB%n",
                Runtime.getRuntime().maxMemory() / (1024 * 1024));
        deleteTree(dir);
    }

    private static ConnectionProfile profile(Path file) {
        return new ConnectionProfile("perf", "perf", "sqlite", "", 0, file.toString(), "", "", Map.of(),
                Environment.DEV, "", true, true, false);
    }

    private static void createTables(Path file) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file); Statement st = c.createStatement()) {
            c.setAutoCommit(false);
            for (int i = 0; i < TABLES; i++) {
                st.addBatch("CREATE TABLE t" + i + " (id INTEGER PRIMARY KEY, nome TEXT, valore REAL)");
            }
            st.executeBatch();
            c.commit();
        }
    }

    private static void createRows(Path file) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                st.execute("CREATE TABLE righe (id INTEGER PRIMARY KEY, nome TEXT, importo REAL, creato TEXT)");
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO righe VALUES (?, ?, ?, ?)")) {
                for (int i = 1; i <= ROWS; i++) {
                    ps.setInt(1, i);
                    ps.setString(2, "cliente " + (i % 5000));
                    ps.setDouble(3, (i % 10_000) / 100.0);
                    ps.setString(4, "2026-01-" + String.format(Locale.ROOT, "%02d", 1 + i % 28));
                    ps.addBatch();
                    if (i % 10_000 == 0) {
                        ps.executeBatch();
                    }
                }
            }
            c.commit();
        }
    }

    private static long usedHeap() {
        for (int i = 0; i < 3; i++) {
            System.gc();
        }
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        return heap.getUsed();
    }

    private static double ms(long start) {
        return (System.nanoTime() - start) / 1e6;
    }

    private static void report(String what, List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        System.out.printf(Locale.ROOT, "PERF %s: mediana %.0f ms (min %.0f, max %.0f, %d prove)%n", what,
                sorted.get(sorted.size() / 2), sorted.getFirst(), sorted.getLast(), sorted.size());
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new IllegalStateException(message);
        }
    }

    private static void deleteTree(Path dir) throws java.io.IOException {
        try (var paths = Files.walk(dir)) {
            for (Path p : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
