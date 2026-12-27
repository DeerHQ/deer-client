package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.perf.PerfTrace;
import deer.client.core.perf.Phase;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * I metadati di un risultato e la conversione dei valori sul motore vero: che cosa arriva con la prima pagina,
 * che cosa dopo, e quanto costano. Con {@link ExecutionOptions#withDeferredOrigin} la prima pagina
 * non aspetta la query al catalogo che alcuni driver fanno per dire il nome
 * completo del tipo e la tabella d'origine; le colonne complete arrivano
 * subito dopo e sono le stesse di un'esecuzione che le aspetta. Le righe
 * {@code MISURA} danno i tempi per motore.
 */
@Tag(LiveEngine.TAG)
class LiveResultMetadataTest {
    private static final String TABLE = "deer_metadati";
    private static final String QUERY = "SELECT * FROM \"" + TABLE + "\" ORDER BY id LIMIT 200";

    private static String label(LiveEngine engine) {
        return System.getenv().getOrDefault("DEER_CLIENT_TEST_ENGINE_LABEL", engine.id());
    }

    /** Crea la tabella a tipi misti; salta la prova dove non è scritta per il motore. */
    private static void prepare(LiveEngine engine) throws Exception {
        List<String> ddl = engine.mixedTypesTable(TABLE, 200);
        assumeTrue(!ddl.isEmpty(), "nessuna tabella a tipi misti per " + engine.id());
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            for (String sql : ddl) {
                s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
            }
        }
    }

    private static void drop(LiveEngine engine) throws Exception {
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
        }
    }

    private static ExecutionResult.Rows run(DatabaseSession s, String sql, ExecutionOptions options) {
        return (ExecutionResult.Rows) s.execute(sql, options).join();
    }

    @Test
    void leColonneCompleteArrivanoDopoLaPrimaPaginaESonoLeStesse() throws Exception {
        LiveEngine engine = LiveEngine.require();
        prepare(engine);
        try {
            List<ColumnInfo> eager;
            List<List<Object>> eagerRows;
            try (DatabaseSession s = engine.open()) {
                ExecutionResult.Rows r = run(s, QUERY, ExecutionOptions.DEFAULT);
                eager = r.columns();
                eagerRows = r.rows();
                assertTrue(r.fullColumns().isDone(), "senza l'opzione le colonne sono già complete");
                assertSame(eager, r.fullColumns().join());
            }
            try (DatabaseSession s = engine.open()) {
                ExecutionOptions deferred = ExecutionOptions.DEFAULT.withDeferredOrigin(true);
                ExecutionResult.Rows first = run(s, QUERY, deferred);
                List<ColumnInfo> full = first.fullColumns().get(30, TimeUnit.SECONDS);
                assertEquals(eager, full, "le colonne complete sono quelle di un'esecuzione che le aspetta");
                assertEquals(eager.stream().map(ColumnInfo::label).toList(),
                        first.columns().stream().map(ColumnInfo::label).toList());
                assertEquals(eager.stream().map(ColumnInfo::jdbcType).toList(),
                        first.columns().stream().map(ColumnInfo::jdbcType).toList());
                // I valori non dipendono da quando arrivano i metadati.
                assertEquals(texts(eagerRows), texts(first.rows()));
                boolean deferredHere = !first.columns().equals(full);
                System.out.println(String.format(Locale.ROOT, "MISURA colonne-rimandate motore=%s rimandate=%s "
                        + "prima=%s dopo=%s", label(engine), deferredHere, describe(first.columns().getFirst()),
                        describe(full.getFirst())));
                if (deferredHere) {
                    // Prima della query al catalogo: il tipo di base e nessuna tabella.
                    assertTrue(first.columns().stream().allMatch(c -> c.sourceTable().isEmpty()));
                    assertFalse(full.getFirst().sourceTable().isEmpty(), "la tabella d'origine arriva dopo");
                }
                // La stessa query rieseguita: le colonne di prima valgono subito, niente da ridisegnare.
                ExecutionResult.Rows again = run(s, QUERY, deferred);
                assertEquals(full, again.columns());
                assertSame(again.columns(), again.fullColumns().get(30, TimeUnit.SECONDS));
            }
        } finally {
            drop(engine);
        }
    }

    /**
     * I valori della prima riga della tabella a tipi misti, uno per tipo:
     * la classe e il valore che arrivano alla griglia. Sono gli stessi con i
     * metadati aspettati e rimandati, perché la conversione guarda il tipo
     * JDBC, che non cambia.
     */
    @Test
    void iValoriDiOgniTipoSonoQuelliDiSempre() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "valori attesi scritti per PostgreSQL");
        prepare(engine);
        try (DatabaseSession s = engine.open()) {
            for (boolean defer : new boolean[] {false, true}) {
                List<Object> row = run(s, QUERY, ExecutionOptions.DEFAULT.withDeferredOrigin(defer)).rows().getFirst();
                String when = "rimandati=" + defer;
                assertEquals(List.of(1, 1, 1_000_000_007L, new java.math.BigDecimal("1.37"), 0.14285715f,
                        1 / 3.0, "Cliente numero 1", "nota nota ", "bcd", "2026-01-02", "08:01:00"),
                        row.subList(0, 11), when);
                // Con il fuso: c'è lo scostamento, e l'istante è quello scritto.
                assertTrue(String.valueOf(row.get(11)).matches("\\d\\d:\\d\\d:00[+-]\\d\\d:\\d\\d"), when + " " + row.get(11));
                assertEquals("2026-01-01 09:00:00.123", row.get(12), when);
                assertEquals(java.time.Instant.parse("2026-01-01T08:00:00.123456Z"), java.time.OffsetDateTime
                        .parse(((String) row.get(13)).replace(' ', 'T')).toInstant(), when);
                assertEquals(false, row.get(14), when);
                assertEquals("c4ca4238-a0b9-2382-0dcc-509a6f75849b", row.get(15), when);
                assertEquals("{\"id\" : 1, \"tag\" : \"x1\"}", row.get(16), when);
                assertEquals("{\"id\": 1, \"voci\": [1, 2]}", row.get(17), when);
                assertEquals("0xc4ca4238a0b923820dcc509a6f75849b", String.valueOf(row.get(18)), when);
                assertEquals(16, ((deer.client.engine.ValueFormatter.Binary) row.get(18)).length(), when);
                assertEquals("utente1@example.org", row.get(19), when);
            }
        } finally {
            drop(engine);
        }
    }

    /**
     * Che cosa ha visto il server nel momento in cui la prima pagina viene
     * consegnata. Chi aspetta i metadati ha già mandato la query al catalogo;
     * chi li rimanda ha mandato solo la lettura della pagina, e la query al
     * catalogo arriva dopo. La prova non dipende da quante righe porta un
     * viaggio: la prima pagina e la riga letta in anticipo
     * arrivano con il viaggio dell'esecuzione, e dopo l'ultima istruzione
     * vista dal server è il catalogo in tutti e due i casi.
     */
    @Test
    void laQueryAlCatalogoParteDopoLaPrimaPagina() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.serverSessionIdQuery() != null, engine.id() + " non mostra l'ultima istruzione");
        prepare(engine);
        try (DatabaseSession watcher = engine.open()) {
            ExecutionOptions slow = new ExecutionOptions(1, 3, false);
            Seen eager = seen(engine, watcher, slow);
            Seen deferred = seen(engine, watcher, slow.withDeferredOrigin(true));
            System.out.println("MISURA ultima-istruzione motore=" + label(engine) + " aspettando="
                    + shortened(eager.atDelivery()) + " rimandando=" + shortened(deferred.atDelivery())
                    + " rimandando_dopo=" + shortened(deferred.afterFullColumns()));
            assertTrue(isCatalog(eager.atDelivery()),
                    "aspettando i metadati il catalogo parte prima della consegna: " + eager.atDelivery());
            assertTrue(deferred.atDelivery().contains(TABLE),
                    "rimandando, alla consegna l'ultima è la pagina: " + deferred.atDelivery());
            assertFalse(isCatalog(deferred.atDelivery()), deferred.atDelivery());
            assertTrue(isCatalog(deferred.afterFullColumns()),
                    "rimandando, il catalogo parte dopo la consegna: " + deferred.afterFullColumns());
        } finally {
            drop(engine);
        }
    }

    /** L'ultima istruzione della sessione alla consegna della prima pagina e dopo le colonne complete. */
    private record Seen(String atDelivery, String afterFullColumns) {}

    /** La prima pagina e l'ultima istruzione della sessione nel momento in cui è stata consegnata. */
    private record Delivered(ExecutionResult.Rows rows, String last) {}

    private static boolean isCatalog(String sql) {
        return !sql.contains(TABLE) && sql.toLowerCase(Locale.ROOT).contains("pg_catalog");
    }

    private static Seen seen(LiveEngine engine, DatabaseSession watcher, ExecutionOptions options)
            throws Exception {
        // Una sessione nuova: il driver non ha ancora visto la tabella.
        try (DatabaseSession s = engine.open(engine.profile(false))) {
            long id = ((Number) LiveEngine.rows(s, engine.serverSessionIdQuery()).getFirst().getFirst()).longValue();
            String last = engine.lastStatementQuery(id);
            // La coda della sessione resta ferma su un lock tenuto da watcher finché la query non è in coda
            // con chi la guarda: così chi guarda gira sul thread della sessione, appena la pagina è
            // consegnata e prima di qualunque lavoro messo in coda dopo, come la query al catalogo rimandata.
            long key = 188_000 + id;
            LiveEngine.rows(watcher, "SELECT pg_advisory_lock(" + key + ")");
            CompletableFuture<ExecutionResult> gate;
            CompletableFuture<Delivered> delivered;
            try {
                gate = s.execute("SELECT pg_advisory_lock(" + key + ")", ExecutionOptions.DEFAULT);
                delivered = s.execute("SELECT * FROM \"" + TABLE + "\"", options)
                        .thenApply(r -> new Delivered((ExecutionResult.Rows) r,
                                String.valueOf(LiveEngine.rows(watcher, last).getFirst().getFirst())));
            } finally {
                LiveEngine.rows(watcher, "SELECT pg_advisory_unlock(" + key + ")");
            }
            gate.get(30, TimeUnit.SECONDS);
            Delivered d = delivered.get(30, TimeUnit.SECONDS);
            ExecutionResult.Rows r = d.rows();
            assertEquals(3, r.rows().size());
            assertTrue(r.hasMore());
            List<ColumnInfo> full = r.fullColumns().get(30, TimeUnit.SECONDS);
            assertTrue(full.getFirst().sourceTable().endsWith(TABLE), full.getFirst().sourceTable());
            return new Seen(d.last(), String.valueOf(LiveEngine.rows(watcher, last).getFirst().getFirst()));
        }
    }

    /**
     * Le fasi «metadati» e «conversione» di 200 righe per 20 colonne di tipi
     * misti, a freddo (prima esecuzione di una sessione nuova) e a caldo, con
     * i metadati aspettati e rimandati. Il criterio: a caldo
     * metadati più conversione entro 2 ms al p50, su un PostgreSQL locale.
     * Qui il limite verificato è largo, perché la macchina delle prove è
     * condivisa: il numero vero è nella riga {@code MISURA}.
     */
    @Test
    void metadatiEConversioneDiDuecentoRighePerVentiColonne() throws Exception {
        LiveEngine engine = LiveEngine.require();
        prepare(engine);
        PerfTrace.Mode before = PerfTrace.mode();
        PerfTrace.setMode(PerfTrace.Mode.ON);
        try {
            for (boolean defer : new boolean[] {false, true, false, true}) {
                ExecutionOptions options = ExecutionOptions.DEFAULT.withDeferredOrigin(defer);
                try (DatabaseSession s = engine.open()) {
                    double[] cold = timed(s, options);
                    for (int i = 0; i < 300; i++) {
                        timed(s, options);
                    }
                    List<Double> metadata = new ArrayList<>();
                    List<Double> conversion = new ArrayList<>();
                    List<Double> both = new ArrayList<>();
                    for (int i = 0; i < 200; i++) {
                        double[] t = timed(s, options);
                        metadata.add(t[0]);
                        conversion.add(t[1]);
                        both.add(t[0] + t[1]);
                    }
                    System.out.println(String.format(Locale.ROOT, "MISURA metadati-conversione motore=%s "
                            + "rimandati=%s freddo_metadati_ms=%.3f freddo_conversione_ms=%.3f "
                            + "caldo_metadati_p50_ms=%.3f caldo_conversione_p50_ms=%.3f caldo_somma_p50_ms=%.3f "
                            + "caldo_somma_p95_ms=%.3f n=%d", label(engine), defer, cold[0], cold[1],
                            percentile(metadata, 50), percentile(conversion, 50), percentile(both, 50),
                            percentile(both, 95), both.size()));
                    assertTrue(percentile(both, 50) < 20, "metadati e conversione a caldo: " + percentile(both, 50));
                }
            }
        } finally {
            PerfTrace.setMode(before);
            PerfTrace.reset();
            drop(engine);
        }
    }

    /** Un'esecuzione: millisecondi della fase «metadati» e della conversione. */
    private static double[] timed(DatabaseSession s, ExecutionOptions options) throws Exception {
        long id = PerfTrace.begin(PerfTrace.Source.EDITOR);
        ExecutionResult.Rows r = run(s, QUERY, options.withTrace(id));
        assertEquals(200, r.rows().size());
        assertEquals(20, r.columns().size());
        r.fullColumns().get(30, TimeUnit.SECONDS);
        PerfTrace.Execution e = PerfTrace.recent(Duration.ofMinutes(5)).stream().filter(x -> x.id() == id)
                .findFirst().orElseThrow();
        long conversion = e.steps().stream().filter(x -> x.phase() == Phase.CONVERSION).findFirst().orElseThrow()
                .value();
        PerfTrace.reset();
        return new double[] {(e.offset(Phase.RESULT_METADATA) - e.offset(Phase.EXECUTED)) / 1e6, conversion / 1e6};
    }

    private static double percentile(List<Double> values, int p) {
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get(Math.min(sorted.size() - 1, (int) Math.ceil(p / 100.0 * sorted.size()) - 1));
    }

    private static List<List<String>> texts(List<List<Object>> rows) {
        return rows.stream().map(r -> r.stream().map(String::valueOf).toList()).toList();
    }

    private static String describe(ColumnInfo c) {
        return c.typeName() + "/" + (c.sourceTable().isEmpty() ? "-" : c.sourceTable());
    }

    private static String shortened(String sql) {
        String s = sql.replaceAll("\\s+", " ").strip();
        return "«" + (s.length() > 60 ? s.substring(0, 60) + "…" : s) + "»";
    }
}
