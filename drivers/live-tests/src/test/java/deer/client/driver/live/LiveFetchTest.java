package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * La lettura a pagine sul motore vero: nessuna riga persa o ripetuta
 * ai bordi delle pagine, con l'auto-commit acceso e spento (la logica
 * dei test su H2), e, dietro un proxy con 20 ms di andata e ritorno
 * ({@link CountingLatencyProxy}), quanti viaggi e quanti byte costa la prima
 * pagina, quanto costano le pagine successive e quanto costa lasciare un
 * risultato a metà per eseguire un'altra istruzione.
 *
 * <pre>scripts/live-engine.sh postgresql-17 --tests '*LiveFetch*'</pre>
 *
 * Le righe {@code MISURA fetch} danno i numeri. Il ritardo si cambia con
 * {@code DEER_CLIENT_TEST_FETCH_RTT} (predefinito 20 ms). Sui motori in un
 * file (SQLite, H2, DuckDB) non c'è rete: girano solo le prove delle pagine.
 */
@Tag(LiveEngine.TAG)
class LiveFetchTest {
    private static final int ROWS = 100_000;
    private static final int PAGE = 200;
    /** Le opzioni dell'editor con le preferenze predefinite: 500 righe per viaggio, pagine da 200. */
    private static final ExecutionOptions EDITOR = ExecutionOptions.DEFAULT.withDeferredOrigin(true);
    private static final int RUNS = Integer.getInteger("fetch.prove", 5);

    private static LiveEngine engine;
    private static String label;

    @BeforeAll
    static void prepara() throws Exception {
        engine = LiveEngine.require();
        label = System.getenv().getOrDefault("DEER_CLIENT_TEST_ENGINE_LABEL", engine.id());
        try (DatabaseSession s = engine.open()) {
            engine.dropFetchTable().forEach(sql -> LiveEngine.attempt(s, sql));
            for (String sql : engine.fetchTable()) {
                s.execute(sql, ExecutionOptions.DEFAULT.confirm()).get(600, TimeUnit.SECONDS);
            }
            if (!s.isAutoCommit()) {
                s.commit().join();
            }
            var count = LiveEngine.rows(s, "SELECT COUNT(*) FROM fetch_righe");
            assertEquals(ROWS, ((Number) count.getFirst().getFirst()).intValue());
        }
    }

    /**
     * Toglie le tabelle: il server è condiviso, e la batteria comune
     * ({@link LiveConformanceTest}) conta le tabelle dello schema. Senza,
     * se questa classe gira prima, quella fallisce.
     */
    @AfterAll
    static void togli() throws Exception {
        if (engine == null) {
            return;
        }
        try (DatabaseSession s = engine.open()) {
            engine.dropFetchTable().forEach(sql -> LiveEngine.attempt(s, sql));
            if (!s.isAutoCommit()) {
                s.commit().join();
            }
        }
    }

    /** Auto-commit acceso e spento, dove il motore ha entrambi. */
    private static boolean[] commitModes() {
        return engine.hasManualCommit() ? new boolean[] {true, false} : new boolean[] {true};
    }

    private static String select(int upTo) {
        return "SELECT id, testo FROM fetch_righe WHERE id <= " + upTo + " ORDER BY id";
    }

    private static long id(List<Object> row) {
        return ((Number) row.getFirst()).longValue();
    }

    /** Legge tutte le pagine di {@code sql} e controlla le righe, come i test su H2. */
    private static void readAllPages(DatabaseSession s, int count, int size, String what) throws Exception {
        var first = (ExecutionResult.Rows) s.execute(select(count), new ExecutionOptions(500, size, false))
                .get(120, TimeUnit.SECONDS);
        assertEquals(Math.min(count, size), first.rows().size(), what);
        assertEquals(count > size, first.hasMore(), what + ": altre righe dopo la prima pagina");
        List<Long> ids = new ArrayList<>(count);
        first.rows().forEach(r -> ids.add(id(r)));
        var last = first;
        int pages = 1;
        while (last.hasMore()) {
            last = s.fetchMore(size).get(120, TimeUnit.SECONDS);
            pages++;
            assertFalse(last.rows().isEmpty(), what + ": una pagina con «altre righe» prima non è mai vuota");
            assertTrue(last.rows().size() <= size, what);
            last.rows().forEach(r -> ids.add(id(r)));
        }
        assertEquals(Math.max(1, (count + size - 1) / size), pages, what + ": nessuna richiesta in più");
        assertEquals(count, ids.size(), what + ": righe");
        for (int i = 0; i < count; i++) {
            if (ids.get(i) != i + 1) {
                throw new AssertionError(what + ": alla posizione " + i + " c'è " + ids.get(i) + " invece di "
                        + (i + 1) + " (riga persa o ripetuta)");
            }
        }
        var after = s.fetchMore(size).get(60, TimeUnit.SECONDS);
        assertTrue(after.rows().isEmpty(), what + ": dopo l'ultima pagina il cursore è chiuso");
    }

    @Test
    void lePagineNonPerdonoNeRipetonoRigheConLAutoCommitAccesoESpento() throws Exception {
        for (boolean autoCommit : commitModes()) {
            try (DatabaseSession s = engine.open(engine.profile(autoCommit))) {
                for (int count : new int[] {0, 1, 199, 200, 201, 399, 400, 401, 5000}) {
                    readAllPages(s, count, PAGE, "auto-commit " + autoCommit + ", " + count + " righe");
                }
                readAllPages(s, 401, 1, "auto-commit " + autoCommit + ", pagine da una riga");
                // Tutto il risultato: il fetch size cresce fino al tetto e oltre i bordi delle pagine.
                readAllPages(s, ROWS, PAGE, "auto-commit " + autoCommit + ", tutte le righe");
                if (!autoCommit) {
                    s.rollback().join();
                }
            }
        }
    }

    @Test
    void lEsportazioneLeggeTutteLeRigheConLAutoCommitAccesoESpento() throws Exception {
        for (boolean autoCommit : commitModes()) {
            try (DatabaseSession s = engine.open(engine.profile(autoCommit))) {
                long[] next = {1};
                long n = s.stream(select(ROWS), EDITOR, new deer.client.db.RowSink() {
                    @Override
                    public void start(List<deer.client.db.ColumnInfo> columns) {}

                    @Override
                    public void row(List<Object> values) {
                        assertEquals(next[0]++, id(values), "auto-commit " + autoCommit + ": riga persa o ripetuta");
                    }

                    @Override
                    public void end() {}
                }).get(300, TimeUnit.SECONDS);
                assertEquals(ROWS, n, "auto-commit " + autoCommit);
                // La sessione resta usabile dopo l'esportazione.
                assertEquals(1, LiveEngine.rows(s, engine.quickQuery()).size());
                if (!autoCommit) {
                    s.rollback().join();
                }
            }
        }
    }

    /** Una misura: viaggi, byte verso il client e tempo. */
    private record Sample(long trips, long bytes, double ms) {}

    private static Sample measure(CountingLatencyProxy proxy, Step step) throws Exception {
        var before = proxy.counters();
        long start = System.nanoTime();
        step.run();
        double ms = (System.nanoTime() - start) / 1e6;
        var diff = proxy.counters().minus(before);
        return new Sample(diff.trips(), diff.bytesDown(), ms);
    }

    @FunctionalInterface
    private interface Step {
        void run() throws Exception;
    }

    private static double median(double[] values) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    private static String report(String what, String variant, boolean autoCommit, int rtt, List<Sample> samples) {
        double[] trips = samples.stream().mapToDouble(Sample::trips).toArray();
        double[] bytes = samples.stream().mapToDouble(Sample::bytes).toArray();
        double[] ms = samples.stream().mapToDouble(Sample::ms).toArray();
        String line = String.format(Locale.ROOT,
                "MISURA fetch %s motore=%s variante=%s autocommit=%s rtt=%d n=%d viaggi=%.0f byte=%.0f "
                        + "ms_p50=%.1f ms_min=%.1f ms_max=%.1f",
                what, label, variant, autoCommit, rtt, samples.size(), median(trips), median(bytes), median(ms),
                Arrays.stream(ms).min().orElse(0), Arrays.stream(ms).max().orElse(0));
        System.out.println(line);
        return line;
    }

    /**
     * Un risultato piccolo: su PostgreSQL il controllo risponde «no» e
     * si ricorda, quindi dalla seconda esecuzione la prima pagina costa i
     * viaggi di sempre.
     */
    @Test
    void unRisultatoPiccoloDallaSecondaEsecuzioneNonCostaViaggiInPiu() throws Exception {
        assumeTrue(engine.networked() && engine.firstPageTrips() > 0, "serve un motore in rete");
        try (var proxy = new CountingLatencyProxy(engine.host(), engine.port(), 2);
                DatabaseSession s = engine.open(engine.profile(true).withEndpoint("127.0.0.1", proxy.port()))) {
            var first = (ExecutionResult.Rows) s.execute(select(1000), EDITOR).get(120, TimeUnit.SECONDS);
            // La tabella d'origine delle colonne si chiede dopo aver consegnato la pagina, una volta per
            // istruzione: senza aspettarla, il suo viaggio si conterebbe nella seconda esecuzione.
            first.fullColumns().get(120, TimeUnit.SECONDS);
            Sample second = measure(proxy, () -> s.execute(select(1000), EDITOR).get(120, TimeUnit.SECONDS));
            assertTrue(second.trips() <= engine.firstPageTrips(), "prima pagina in " + second.trips() + " viaggi");
        }
    }

    /**
     * Un risultato che il server stima sopra i 32 MiB, su PostgreSQL in
     * auto-commit: si legge a blocchi, senza righe perse o ripetute. La
     * prima pagina costa un viaggio in più, quello di catalogo e piano: il «sì»
     * non si tiene in memoria, perché un'altra connessione può cambiare lo schema.
     */
    @Test
    void unRisultatoGrandeSuPostgresqlSiLeggeABlocchiConUnViaggioInPiu() throws Exception {
        assumeTrue(engine.id().equals("postgresql"), "solo PostgreSQL legge così");
        int rows = 20_000;
        String sql = "SELECT id, testo FROM fetch_larghe ORDER BY id";
        try (DatabaseSession setup = engine.open()) {
            LiveEngine.attempt(setup, "DROP TABLE fetch_larghe");
            try {
                // PLAIN: compresse, le righe risulterebbero strette anche nella stima.
                for (String statement : new String[] {
                        "CREATE TABLE fetch_larghe (id integer PRIMARY KEY, testo text)",
                        "ALTER TABLE fetch_larghe ALTER COLUMN testo SET STORAGE PLAIN",
                        "INSERT INTO fetch_larghe SELECT g, repeat('x', 2000) FROM generate_series(1, " + rows + ") g",
                        "ANALYZE fetch_larghe"}) {
                    setup.execute(statement, ExecutionOptions.DEFAULT.confirm()).get(600, TimeUnit.SECONDS);
                }
                try (var proxy = new CountingLatencyProxy(engine.host(), engine.port(), 2);
                        DatabaseSession s = engine.open(
                                engine.profile(true).withEndpoint("127.0.0.1", proxy.port()))) {
                    // Il primo giro paga anche ciò che si chiede una volta per connessione.
                    var warmup = (ExecutionResult.Rows) s.execute(sql, EDITOR).get(120, TimeUnit.SECONDS);
                    s.releaseCursor(warmup.cursor()).get(120, TimeUnit.SECONDS);
                    ExecutionResult.Rows[] page = new ExecutionResult.Rows[1];
                    Sample first = measure(proxy, () -> page[0] =
                            (ExecutionResult.Rows) s.execute(sql, EDITOR).get(120, TimeUnit.SECONDS));
                    assertFalse(s.driverHoldsWholeResult(page[0].cursor()), "il driver legge a blocchi");
                    assertTrue(first.trips() <= engine.firstPageTrips() + 1,
                            "prima pagina in " + first.trips() + " viaggi");
                    long next = 1;
                    var last = page[0];
                    while (true) {
                        for (List<Object> row : last.rows()) {
                            assertEquals(next++, id(row), "nessuna riga persa o ripetuta");
                        }
                        if (!last.hasMore()) {
                            break;
                        }
                        last = s.fetchMore(PAGE).get(120, TimeUnit.SECONDS);
                    }
                    assertEquals(rows + 1, next);
                }
            } finally {
                LiveEngine.attempt(setup, "DROP TABLE fetch_larghe");
            }
        }
    }

    /**
     * Con la latenza simulata: viaggi, byte e tempo della prima pagina di un
     * risultato da 100.000 righe; delle dieci pagine dopo; e della prima
     * istruzione eseguita dopo aver lasciato il risultato a metà.
     */
    @Test
    void primaPaginaEPagineSuccessiveConLaLatenzaSimulata() throws Exception {
        assumeTrue(engine.networked(), "un motore in un file non ha rete");
        int rtt = Integer.parseInt(System.getenv().getOrDefault("DEER_CLIENT_TEST_FETCH_RTT", "20").strip());
        Map<String, Map<String, String>> variants = new LinkedHashMap<>();
        variants.put("plugin", Map.of());
        variants.putAll(engine.fetchVariants());
        List<String> lines = new ArrayList<>();
        try (var proxy = new CountingLatencyProxy(engine.host(), engine.port(), rtt)) {
            for (var variant : variants.entrySet()) {
                for (boolean autoCommit : commitModes()) {
                    if (!autoCommit && !engine.keepsTransactionAfterAbandonedResult()) {
                        System.out.println("MISURA fetch saltata motore=" + label + " autocommit=false: lasciare un "
                                + "risultato a metà annulla la transazione");
                        continue;
                    }
                    ConnectionProfile p = engine.profile(autoCommit, variant.getValue())
                            .withEndpoint("127.0.0.1", proxy.port());
                    try (DatabaseSession s = engine.open(p)) {
                        List<Sample> first = new ArrayList<>();
                        List<Sample> next = new ArrayList<>();
                        List<Sample> after = new ArrayList<>();
                        // Un giro in più all'inizio, fuori dalla misura: classi, piani, istruzioni preparate.
                        for (int i = 0; i <= RUNS; i++) {
                            ExecutionResult.Rows[] page = new ExecutionResult.Rows[1];
                            Sample f = measure(proxy, () -> page[0] = (ExecutionResult.Rows) s
                                    .execute(select(ROWS), EDITOR).get(300, TimeUnit.SECONDS));
                            assertEquals(PAGE, page[0].rows().size());
                            assertTrue(page[0].hasMore());
                            assertEquals(1, id(page[0].rows().getFirst()));
                            long[] lastId = {id(page[0].rows().getLast())};
                            Sample n = measure(proxy, () -> {
                                for (int k = 0; k < 10; k++) {
                                    var more = s.fetchMore(PAGE).get(300, TimeUnit.SECONDS);
                                    assertEquals(PAGE, more.rows().size());
                                    assertEquals(lastId[0] + 1, id(more.rows().getFirst()), "nessun buco");
                                    lastId[0] = id(more.rows().getLast());
                                }
                            });
                            // Il risultato resta a metà: la prossima istruzione lo chiude.
                            Sample a = measure(proxy, () -> LiveEngine.rows(s, engine.quickQuery()));
                            if (i > 0) {
                                first.add(f);
                                next.add(n);
                                after.add(a);
                            }
                        }
                        lines.add(report("prima-pagina", variant.getKey(), autoCommit, rtt, first));
                        if (variant.getKey().equals("plugin") && engine.firstPageTrips() > 0) {
                            double trips = median(first.stream().mapToDouble(Sample::trips).toArray());
                            assertTrue(trips <= engine.firstPageTrips(), "prima pagina in " + trips + " viaggi");
                        }
                        lines.add(report("dieci-pagine-dopo", variant.getKey(), autoCommit, rtt, next));
                        lines.add(report("istruzione-dopo-risultato-a-meta", variant.getKey(), autoCommit, rtt,
                                after));
                        if (!autoCommit) {
                            s.rollback().join();
                        }
                    }
                }
            }
        }
        lines.forEach(l -> System.out.println("RIEPILOGO " + l));
    }
}
