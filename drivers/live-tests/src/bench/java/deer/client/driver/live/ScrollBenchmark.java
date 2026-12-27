package deer.client.driver.live;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import deer.client.app.grid.ResultMemory;
import deer.client.app.grid.ResultPager;
import deer.client.core.ConnectionProfile;
import deer.client.db.ExecutionResult;
import deer.client.db.FetchStrategy;
import deer.client.db.MetaKind;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Lo scorrimento di un milione di righe e delle tabelle da 100 e 500 colonne
 * dei dati di prova su un motore vero. Il motore è quello di
 * {@code DEER_CLIENT_TEST_ENGINE*}, come nelle altre prove di questo modulo.
 *
 * <p>Il percorso è quello dell'editor: {@link DatabaseSession#execute} con le
 * opzioni predefinite (pagine da 200, 500 righe per viaggio, origine delle
 * colonne dopo), le pagine da {@link ResultPager#cursor}, la
 * {@link FetchStrategy} del plugin, il limite di memoria di
 * {@link ResultMemory}. La vista la fa {@link GridReader}: non si disegna
 * niente. Le righe lette restano in memoria, come nella griglia.
 *
 * <pre>
 *   --uscita &lt;file.json&gt;     il risultato, riscritto dopo ogni scenario
 *   --blocchi 10             il milione di righe, in blocchi da 100.000
 *   --righe-larghe 5000      righe di ogni tabella larga
 *   --ritmo 20000            righe al secondo dell'utente che scorre
 *   --rtt 20                 andata e ritorno della seconda parte, in ms; 0 per saltarla
 *   --righe-rtt 40000        righe del risultato letto con quella latenza
 *   --prove 3                misure della prima pagina e letture delle tabelle larghe
 * </pre>
 */
public final class ScrollBenchmark {
    private static final int PAGE = ExecutionOptions.DEFAULT.pageSize();
    private static final ExecutionOptions EDITOR = ExecutionOptions.DEFAULT.withDeferredOrigin(true);
    private static final long TIMEOUT_S = 180;
    private static final double MB = 1024.0 * 1024.0;

    private final LiveEngine engine;
    private final Map<String, String> args;
    private final Path file;
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final List<Map<String, Object>> scenarios = new ArrayList<>();
    private boolean failed;

    private ScrollBenchmark(LiveEngine engine, Map<String, String> args) {
        this.engine = engine;
        this.args = args;
        this.file = Path.of(args.get("--uscita"));
    }

    public static void main(String[] argv) throws Exception {
        Map<String, String> args = new LinkedHashMap<>(Map.of("--uscita", "build/scorrimento.json", "--blocchi", "10",
                "--righe-larghe", "5000", "--ritmo", "20000", "--rtt", "20", "--righe-rtt", "40000", "--prove", "3"));
        for (int i = 0; i + 1 < argv.length; i += 2) {
            if (args.put(argv[i], argv[i + 1]) == null) {
                throw new IllegalArgumentException("Argomento sconosciuto: " + argv[i]);
            }
        }
        if (argv.length % 2 != 0) {
            throw new IllegalArgumentException("Manca il valore di " + argv[argv.length - 1]);
        }
        var bench = new ScrollBenchmark(LiveEngine.fromEnvironment(), args);
        bench.run();
        // I driver possono lasciare thread non daemon. Un motore con un limite o un errore esce con 1, a misure scritte.
        System.exit(bench.failed ? 1 : 0);
    }

    private int number(String name) {
        return Integer.parseInt(args.get(name));
    }

    private void run() throws Exception {
        int million = number("--blocchi") * 100_000;
        report.put("formato", 1);
        report.put("motore", System.getenv().getOrDefault("DEER_CLIENT_TEST_ENGINE_LABEL", engine.id()));
        report.put("plugin", engine.id());
        report.put("jdk", System.getProperty("java.runtime.version"));
        report.put("heap_massimo_mb", Math.round(Runtime.getRuntime().maxMemory() / MB));
        report.put("pagina", PAGE);
        report.put("prelettura_a", ResultPager.PREFETCH_AT);
        report.put("limite_memoria_mb", ResultMemory.DEFAULT_LIMIT_MB);
        report.put("ritmo_righe_s", number("--ritmo"));
        List<Map<String, Object>> loads = new ArrayList<>();
        report.put("caricamenti", loads);
        report.put("scenari", scenarios);
        List<Table> tables = new ArrayList<>();
        FetchStrategy.ServerCursors cursors;
        try {
            // Chi carica chiude la sua connessione prima delle misure: ciò che tiene sul server non deve pesare.
            try (DatabaseSession s = engine.open()) {
                cursors = s.plugin().fetchStrategy().serverCursors();
                report.put("lettura_a_blocchi", cursors.name());
                load(loads, tables, new Table(LiveEngine.MILLION, 5, million, number("--righe-rtt")), () -> million(s));
                for (int width : new int[] {100, 500}) {
                    int rows = number("--righe-larghe");
                    load(loads, tables, new Table("dc_larga_" + width, width, rows, rows), () -> wide(s, width, rows));
                }
            }
            // Spegnere l'auto-commit cambia qualcosa solo dove il driver allora legge a blocchi.
            boolean both = cursors == FetchStrategy.ServerCursors.WITHOUT_AUTOCOMMIT;
            measure(tables, engine.profile(true), true, 0);
            if (both) {
                measure(tables, engine.profile(false), false, 0);
            }
            int rtt = number("--rtt");
            if (rtt > 0) {
                try (var proxy = new CountingLatencyProxy(engine.host(), engine.port(), rtt)) {
                    measure(tables, engine.profile(true).withEndpoint("127.0.0.1", proxy.port()), true, rtt);
                    if (both) {
                        measure(tables, engine.profile(false).withEndpoint("127.0.0.1", proxy.port()), false, rtt);
                    }
                }
            }
        } finally {
            write();
        }
    }

    /** Una tabella caricata, con le righe che si leggono in locale e con la latenza. */
    private record Table(String name, int columns, int rows, int rowsWithLatency) {}

    @FunctionalInterface
    private interface Step {
        void run() throws Exception;
    }

    private void load(List<Map<String, Object>> loads, List<Table> tables, Table table, Step step) throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tabella", table.name());
        out.put("colonne", table.columns());
        out.put("righe", table.rows());
        loads.add(out);
        long start = System.nanoTime();
        try {
            step.run();
            tables.add(table);
        } catch (Exception e) {
            // Un limite del motore (colonne, dimensione della riga, memoria): si scrive e si continua.
            failure(out, e);
        }
        out.put("ms", millis(System.nanoTime() - start));
        System.out.println("SCORRIMENTO caricamento " + out);
        write();
    }

    private void million(DatabaseSession s) throws Exception {
        engine.dropMillionTable().forEach(sql -> LiveEngine.attempt(s, sql));
        for (String sql : engine.millionTable(number("--blocchi"))) {
            s.execute(sql, ExecutionOptions.DEFAULT.confirm()).get(600, TimeUnit.SECONDS);
        }
    }

    private void wide(DatabaseSession s, int width, int rows) {
        var loader = new SyntheticLoader(s, SyntheticTypes.wide(engine.id()),
                name -> engine.node(MetaKind.TABLE, name), SyntheticData.DEFAULT_SEED);
        if (engine.importsInBatches()) {
            loader.wide(width, rows);
        } else {
            // Poche righe per istruzione: il testo di una query ha un limite (1.000.000 di caratteri su Trino).
            loader.wideWithLiterals(width, rows, Math.max(1, 5_000 / width));
        }
    }

    // ------------------------------------------------------------ misure

    private void measure(List<Table> tables, ConnectionProfile profile, boolean autoCommit, int rtt) throws Exception {
        for (Table table : tables) {
            int rows = rtt > 0 ? table.rowsWithLatency() : table.rows();
            scenario(profile, table, rows, autoCommit, rtt, "ritmo", 1);
            scenario(profile, table, rows, autoCommit, rtt, "fondo", number("--prove"));
        }
    }

    /** Una lettura del risultato, {@code runs} volte; ogni scenario ha la sua connessione, come una scheda nuova. */
    private void scenario(ConnectionProfile profile, Table table, int rows, boolean autoCommit, int rtt, String mode,
            int runs) throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tabella", table.name());
        out.put("colonne", table.columns());
        out.put("righe", rows);
        out.put("autocommit", autoCommit);
        out.put("rtt_ms", rtt);
        out.put("lettura", mode);
        scenarios.add(out);
        // Le tabelle del generatore hanno i nomi tra virgolette, minuscoli anche dove il motore li vuole maiuscoli.
        boolean generated = !table.name().equals(LiveEngine.MILLION);
        String key = generated ? "\"id\"" : "id";
        String sql = "SELECT * FROM " + (generated ? "\"" + table.name() + "\"" : table.name())
                + (rows < table.rows() ? " WHERE " + key + " <= " + rows : "") + " ORDER BY " + key;
        List<Double> firsts = new ArrayList<>();
        List<Double> waits = new ArrayList<>();
        List<Double> waitsAtLimit = new ArrayList<>();
        out.put("prima_pagina_ms", firsts);
        out.put("attese_ms", waits);
        out.put("attese_al_limite_ms", waitsAtLimit);
        List<Map<String, Object>> slow = new ArrayList<>();
        out.put("pagine_lente", slow);
        try (DatabaseSession s = engine.open(profile)) {
            // Una lettura corta fuori dalla misura: classi del driver, piani, codice compilato.
            new GridReader(new Queue(), new ResultMemory(), 0, TIMEOUT_S * 1_000_000_000L, p -> { })
                    .read(first(s, sql, null), limited(s, 50));
            settle(s);
            long base = liveHeap();
            for (int i = 0; i < number("--prove"); i++) {
                var page = first(s, sql, firsts);
                if (i == 0) {
                    out.put("heap_dopo_prima_pagina_mb", mb(liveHeap() - base));
                    out.put("driver_tiene_tutto", s.driverHoldsWholeResult());
                }
                s.releaseCursor(page.cursor()).get(TIMEOUT_S, TimeUnit.SECONDS);
                settle(s);
            }
            for (int run = 0; run < runs; run++) {
                List<List<Object>> held = new ArrayList<>();
                KeyCheck keys = new KeyCheck(rows);
                long[] peak = {0};
                long[] collected = {gcMillis()};
                List<Long> gcPerPage = new ArrayList<>();
                GridReader reader = new GridReader(new Queue(), new ResultMemory(), mode.equals("ritmo")
                        ? number("--ritmo") : 0, TIMEOUT_S * 1_000_000_000L, page -> {
                    page.rows().forEach(r -> keys.add((Number) r.getFirst()));
                    held.addAll(page.rows());
                    peak[0] = Math.max(peak[0], usedHeap());
                    long gc = gcMillis();
                    gcPerPage.add(gc - collected[0]);
                    collected[0] = gc;
                });
                var page = first(s, sql, null);
                GridReader.Outcome done = reader.soFar();
                try {
                    reader.read(page, ResultPager.cursor(s, page.cursor()));
                } finally {
                    done.waits.forEach(w -> waits.add(millis(w)));
                    done.waitsAtLimit.forEach(w -> waitsAtLimit.add(millis(w)));
                    slowPages(slow, done.waits, gcPerPage);
                    out.merge("righe_lette", done.rows, (a, b) -> Math.min((Long) a, (Long) b));
                    out.put("durata_ms", millis(done.nanos));
                    out.put("memoria_stimata_mb", mb(done.estimatedBytes));
                    out.put("limite_a_righe", done.limitAt);
                    out.put("heap_massimo_usato_mb", mb(peak[0]));
                }
                // Peggiora soltanto: un giro sbagliato non si nasconde dietro quello dopo.
                out.merge("righe_perse", keys.missing(), (a, b) -> (Long) a + (Long) b);
                out.merge("righe_doppie", keys.repeated() + keys.unknown(), (a, b) -> (Long) a + (Long) b);
                out.merge("righe_fuori_ordine", keys.outOfOrder(), (a, b) -> (Long) a + (Long) b);
                if (!keys.exact()) {
                    failed = true;
                }
                if (run == runs - 1) {
                    out.put("heap_alla_fine_mb", mb(liveHeap() - base));
                }
                settle(s);
                java.lang.ref.Reference.reachabilityFence(held);
            }
        } catch (Exception | OutOfMemoryError e) {
            failure(out, e);
        }
        System.out.println("SCORRIMENTO " + table.name() + " autocommit=" + autoCommit + " rtt=" + rtt + " " + mode
                + " prima=" + firsts + " attesa massima=" + waits.stream().mapToDouble(d -> d).max().orElse(-1)
                + " righe=" + out.get("righe_lette") + " limite a=" + out.get("limite_a_righe") + " errore="
                + out.get("errore"));
        write();
    }

    private static ExecutionResult.Rows first(DatabaseSession s, String sql, List<Double> times) throws Exception {
        long start = System.nanoTime();
        var page = (ExecutionResult.Rows) s.execute(sql, EDITOR).get(600, TimeUnit.SECONDS);
        if (times != null) {
            times.add(millis(System.nanoTime() - start));
        }
        // La lettura dei metadati rimandati è già in coda sulla sessione: la pagina dopo la aspetta, come nell'app.
        return page;
    }

    /** Il cursore aperto, letto per {@code pages} pagine e poi lasciato: per il riscaldamento. */
    private static ResultPager.Source limited(DatabaseSession s, int pages) {
        int[] left = {pages};
        return rows -> s.fetchMore(rows).thenApply(p -> --left[0] > 0 ? p : new ExecutionResult.Rows(p.sql(), p.kind(),
                p.elapsed(), p.warnings(), p.columns(), p.rows(), false));
    }

    /**
     * Le attese oltre 100 ms, con il giro della memoria della JVM caduto nella
     * stessa pagina: dice se ha aspettato il motore o la raccolta. Al più venti.
     */
    private static void slowPages(List<Map<String, Object>> slow, List<Long> waits, List<Long> gcPerPage) {
        for (int i = 0; i < waits.size() && slow.size() < 20; i++) {
            if (waits.get(i) > 100_000_000L) {
                // La pagina 1 è la prima, che non ha un'attesa: gcPerPage comincia da lei, waits dalla seconda.
                slow.add(Map.of("pagina", i + 2, "ms", millis(waits.get(i)), "gc_ms", gcPerPage.get(i + 1)));
            }
        }
    }

    /** I millisecondi di raccolta della memoria dall'avvio, di tutti i raccoglitori della JVM. */
    private static long gcMillis() {
        return java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(b -> Math.max(0, b.getCollectionTime())).sum();
    }

    /** Chiude ciò che resta del risultato di prima, fuori dalle misure. */
    private void settle(DatabaseSession s) throws Exception {
        if (!s.isAutoCommit()) {
            s.rollback().get(TIMEOUT_S, TimeUnit.SECONDS);
        }
        // Un'altra istruzione chiude il cursore rimasto aperto; il suo costo non finisce nella prima pagina dopo.
        s.execute(engine.quickQuery(), ExecutionOptions.DEFAULT).get(TIMEOUT_S, TimeUnit.SECONDS);
        if (!s.isAutoCommit()) {
            s.rollback().get(TIMEOUT_S, TimeUnit.SECONDS);
        }
    }

    // ------------------------------------------------------------ servizio

    private static long usedHeap() {
        Runtime r = Runtime.getRuntime();
        return r.totalMemory() - r.freeMemory();
    }

    /** L'heap occupato da oggetti vivi: dopo una raccolta chiesta apposta. */
    private static long liveHeap() {
        System.gc();
        return usedHeap();
    }

    private static double mb(long bytes) {
        return Math.round(bytes / MB * 10) / 10.0;
    }

    private static double millis(long nanos) {
        return Math.round(nanos / 1e3) / 1e3;
    }

    private void failure(Map<String, Object> out, Throwable e) {
        failed = true;
        Throwable cause = e;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        String text = cause.getClass().getSimpleName() + ": " + String.valueOf(cause.getMessage()).strip();
        // La prima riga basta: un errore del server può ripetere tutta l'istruzione.
        String line = text.lines().findFirst().orElse(text);
        // Il driver può mettere l'istruzione prima del motivo: di una riga lunga si tengono inizio e fine.
        out.put("errore", line.length() > 400 ? line.substring(0, 100) + " … "
                + line.substring(line.length() - 300) : line);
    }

    private void write() throws Exception {
        Path parent = file.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Files.writeString(file, new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT)
                .writeValueAsString(report) + "\n");
    }

    /** Il thread di chi legge fa la parte di quello dell'interfaccia: esegue le risposte nell'ordine in cui arrivano. */
    private static final class Queue implements GridReader.UiLoop {
        private final LinkedBlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();

        @Override
        public void execute(Runnable task) {
            tasks.add(task);
        }

        @Override
        public long nanoTime() {
            return System.nanoTime();
        }

        @Override
        public boolean await(long deadline) throws InterruptedException {
            Runnable task = tasks.poll(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (task == null) {
                return false;
            }
            task.run();
            return true;
        }
    }
}
