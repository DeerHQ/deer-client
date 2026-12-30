package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.advisor.AdvisorReport;
import deer.client.db.advisor.HypotheticalPlan;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryAdvice;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il consigliere su un PostgreSQL vero, con una query lenta nota: una
 * tabella di 100 000 movimenti senza indice sul cliente, letta tutta per
 * trovare i cinque movimenti di un cliente. Gira solo con
 * {@code DEER_CLIENT_TEST_PG}, come {@link PostgresIntegrationTest}; lavora in
 * uno schema suo, che toglie alla fine.
 *
 * <p>La prova ipotetica gira solo se il server ha l'estensione
 * {@code hypopg} disponibile: il test la accende e alla fine la toglie.
 */
class PostgresConsigliereIntegrationTest {
    private static final String SCHEMA = "consigliere_prova";
    private static final String SLOW = "SELECT * FROM " + SCHEMA + ".movimenti WHERE cliente_id = 4242";
    private final DatabasePlugin plugin = new PostgresPlugin();

    private static ConnectionProfile profile() {
        URI u = PostgresIntegrationTest.server();
        return PostgresIntegrationTest.profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(),
                true);
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static long number(DatabaseSession s, String sql) {
        var rows = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
        return ((Number) rows.rows().getFirst().getFirst()).longValue();
    }

    private static void prepare(DatabaseSession s) {
        run(s, "DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        run(s, "CREATE SCHEMA " + SCHEMA);
        run(s, "CREATE TABLE " + SCHEMA + ".movimenti (id integer PRIMARY KEY, cliente_id integer NOT NULL, "
                + "importo numeric(12,2), nota text)");
        run(s, "INSERT INTO " + SCHEMA + ".movimenti SELECT i, i % 20000, i / 7.0, repeat('x', 60) "
                + "FROM generate_series(1, 100000) i");
        run(s, "CREATE TABLE " + SCHEMA + ".clienti (id integer PRIMARY KEY, nome text)");
        run(s, "INSERT INTO " + SCHEMA + ".clienti SELECT i, 'cliente ' || i FROM generate_series(0, 19999) i");
        run(s, "ANALYZE " + SCHEMA + ".movimenti");
        run(s, "ANALYZE " + SCHEMA + ".clienti");
    }

    private AdvisorReport advise(DatabaseSession s, String sql, boolean measure) throws Exception {
        return s.metadata().read(conn -> AdvisorReport.of(conn, plugin, sql, measure)).join();
    }

    private static boolean usesIndex(PlanStep step, String index) {
        return step.index().equals(index) || step.children().stream().anyMatch(c -> usesIndex(c, index));
    }

    @Test
    void perLaQueryLentaProponeLIndiceGiustoEConLIndiceIlPianoMigliora(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            prepare(s);
            try {
                AdvisorReport before = advise(s, SLOW, false);
                assertFalse(before.measured());
                assertEquals(1, before.findings().size(), before.findings().toString());
                QueryAdvice a = before.findings().getFirst().advice();
                assertEquals(QueryAdvice.Kind.FULL_SCAN, a.kind());
                assertEquals("movimenti", a.table().name());
                assertEquals(100_000, a.tableRows());
                assertEquals(List.of("cliente_id"), a.columns());
                assertEquals("CREATE INDEX \"movimenti_cliente_id_idx\" ON \"" + SCHEMA
                        + "\".\"movimenti\" (\"cliente_id\");", a.script());

                // Il consigliere propone e basta: l'indice lo crea chi legge, qui il test.
                assertEquals(0, number(s, "SELECT count(*) FROM pg_indexes WHERE schemaname = '" + SCHEMA
                        + "' AND indexname = 'movimenti_cliente_id_idx'"));
                run(s, a.script());

                AdvisorReport after = advise(s, SLOW, false);
                assertTrue(after.findings().isEmpty(), after.findings().toString());
                assertTrue(usesIndex(after.plan(), "movimenti_cliente_id_idx"), after.plan().toString());
                assertTrue(after.plan().cost() < before.plan().cost() / 10,
                        before.plan().cost() + " -> " + after.plan().cost());
            } finally {
                run(s, "DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            }
        }
    }

    /** «offerte» e «Offerte» sono due tabelle, «id» e «ID» due colonne. */
    @Test
    void lIndiceVaSullaTabellaESullaColonnaConLeMaiuscoleDelFiltro(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            run(s, "DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            run(s, "CREATE SCHEMA " + SCHEMA);
            try {
                for (String table : List.of(SCHEMA + ".offerte", SCHEMA + ".\"Offerte\"")) {
                    run(s, "CREATE TABLE " + table + " (id int, \"ID\" int)");
                    run(s, "INSERT INTO " + table + " SELECT i, i FROM generate_series(1, 20000) i");
                    run(s, "CREATE INDEX ON " + table + " (id)");
                    run(s, "ANALYZE " + table);
                }
                AdvisorReport before = advise(s, "SELECT * FROM " + SCHEMA + ".offerte UNION ALL SELECT * FROM "
                        + SCHEMA + ".\"Offerte\" WHERE \"ID\" = 42", false);
                assertEquals(1, before.findings().size(), before.findings().toString());
                QueryAdvice a = before.findings().getFirst().advice();
                assertEquals("CREATE INDEX \"offerte_id_idx\" ON \"" + SCHEMA + "\".\"Offerte\" (\"ID\");",
                        a.script());
                // Con lo stesso alias a meno delle maiuscole, la condizione resta della sua tabella.
                QueryAdvice b = advise(s, "SELECT * FROM " + SCHEMA + ".offerte o CROSS JOIN " + SCHEMA
                        + ".\"Offerte\" \"O\" WHERE \"O\".\"ID\" = 42 AND o.id = 7", false).findings().getFirst()
                        .advice();
                assertEquals("Offerte", b.table().name());
                assertEquals(List.of("ID"), b.columns());
            } finally {
                run(s, "DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            }
        }
    }

    @Test
    void misurareEsegueLaQueryENonLasciaModificheNeTransazioniAperte(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            prepare(s);
            try {
                AdvisorReport measured = advise(s, SLOW, true);
                assertTrue(measured.measured());
                QueryAdvice a = measured.findings().getFirst().advice();
                assertEquals(QueryAdvice.Kind.FULL_SCAN, a.kind());
                assertEquals(5, a.rowsOut());
                assertEquals(99_995, measured.plan().removedRows() * Math.max(measured.plan().loops(), 1)
                        + sumRemoved(measured.plan().children()));

                // Una modifica misurata viene annullata, se la connessione dei metadati la lascia passare.
                String delete = "DELETE FROM " + SCHEMA + ".movimenti WHERE cliente_id = 4242";
                try {
                    advise(s, delete, true);
                } catch (CompletionException readOnly) {
                    assertTrue(readOnly.getCause().getMessage().toLowerCase().contains("read-only"),
                            readOnly.getCause().getMessage());
                }
                assertEquals(100_000, number(s, "SELECT count(*) FROM " + SCHEMA + ".movimenti"));

                // Dopo un errore la connessione resta buona.
                assertThrows(CompletionException.class, () -> advise(s, "SELECT * FROM " + SCHEMA + ".non_esiste",
                        false));
                assertEquals(1, advise(s, SLOW, false).findings().size());
            } finally {
                run(s, "DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            }
        }
    }

    private static double sumRemoved(List<PlanStep> steps) {
        double sum = 0;
        for (PlanStep c : steps) {
            sum += Math.max(c.removedRows(), 0) * Math.max(c.loops(), 1) + sumRemoved(c.children());
        }
        return sum;
    }

    @Test
    void unaQueryConISegnapostoDelleStatisticheSiSpiegaSenzaValori(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            prepare(s);
            try {
                String sql = "SELECT * FROM " + SCHEMA + ".movimenti WHERE cliente_id = $1";
                AdvisorReport r = advise(s, sql, false);
                assertEquals(List.of("cliente_id"), r.findings().getFirst().advice().columns());
                assertEquals(1, advise(s, sql + " AND importo > $2 AND nota = $3", false).findings().size());
                // L'istruzione preparata per leggere il piano non resta nella connessione.
                assertEquals(0L, s.metadata().read(conn -> {
                    try (var st = conn.createStatement();
                            var rs = st.executeQuery("SELECT count(*) FROM pg_prepared_statements "
                                    + "WHERE name LIKE 'deer_client%'")) {
                        rs.next();
                        return rs.getLong(1);
                    }
                }).join());
                CompletionException e = assertThrows(CompletionException.class, () -> advise(s, sql, true));
                assertTrue(e.getCause().getMessage().contains("segnaposto"), e.getCause().getMessage());
            } finally {
                run(s, "DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            }
        }
    }

    @Test
    void conHypopgLIndiceSiProvaSenzaCrearlo(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            boolean installed = number(s, "SELECT count(*) FROM pg_extension WHERE extname = 'hypopg'") > 0;
            if (!installed) {
                // Senza l'estensione il consiglio c'è lo stesso, senza la prova.
                prepare(s);
                try {
                    AdvisorReport r = advise(s, SLOW, false);
                    assertTrue(r.findings().getFirst().advice().createsIndex());
                    assertFalse(r.hypotheticalTried());
                    assertEquals("", r.hypotheticalProblem());
                } finally {
                    run(s, "DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
                }
            }
            assumeTrue(number(s, "SELECT count(*) FROM pg_available_extensions WHERE name = 'hypopg'") > 0,
                    "hypopg non è disponibile su questo server");
            prepare(s);
            try {
                if (!installed) {
                    run(s, "CREATE EXTENSION hypopg");
                }
                AdvisorReport r = advise(s, SLOW, false);
                assertTrue(r.hypotheticalTried(), r.hypotheticalProblem());
                HypotheticalPlan trial = r.findings().getFirst().hypothetical().orElseThrow();
                assertTrue(trial.used(), trial.plan().toString());
                assertTrue(trial.plan().cost() < r.plan().cost() / 10, r.plan().cost() + " -> " + trial.plan().cost());
                assertTrue(trial.indexBytes() > 0);

                // Nulla è stato creato, né per davvero né per finta.
                assertEquals(0, number(s, "SELECT count(*) FROM pg_indexes WHERE schemaname = '" + SCHEMA
                        + "' AND indexname = 'movimenti_cliente_id_idx'"));
                long left = s.metadata().read(conn -> {
                    try (var st = conn.createStatement();
                            var rs = st.executeQuery("SELECT count(*) FROM hypopg_list_indexes")) {
                        rs.next();
                        return rs.getLong(1);
                    }
                }).join();
                assertEquals(0, left);
                assertEquals(r.plan().cost(), advise(s, SLOW, false).plan().cost());
            } finally {
                if (!installed) {
                    run(s, "DROP EXTENSION IF EXISTS hypopg");
                }
                run(s, "DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            }
        }
    }

    /** Le versioni proposte dall'assistente si provano senza eseguirle: la sequenza chiamata da una non si muove. */
    @Test
    void unaVersioneSiProvaSenzaEseguirla(@TempDir Path dir) throws Exception {
        assumeTrue(System.getenv("DEER_CLIENT_TEST_PG") != null);
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            prepare(s);
            try {
                run(s, "CREATE SEQUENCE " + SCHEMA + ".conta");
                String schema = plugin.setSchemaSql(SCHEMA).orElseThrow();
                var original = deer.client.engine.QueryCheck.run(s, SLOW, null).join();
                var same = deer.client.engine.QueryCheck.run(s, "SELECT id, cliente_id, importo, nota FROM movimenti "
                        + "WHERE cliente_id = 4242", schema).join();
                assertEquals(original.columns().orElseThrow().stream().map(c -> c.label() + c.typeName()).toList(),
                        same.columns().orElseThrow().stream().map(c -> c.label() + c.typeName()).toList());
                assertTrue(String.valueOf(same.plan()).contains("cost="), same.plan().toString());
                deer.client.engine.QueryCheck.run(s, "SELECT nextval('conta')", schema).join();
                assertThrows(CompletionException.class, deer.client.engine.QueryCheck.run(s,
                        "WITH d AS (DELETE FROM movimenti RETURNING *) SELECT * FROM d", schema)::join);
                assertThrows(CompletionException.class, deer.client.engine.QueryCheck.run(s,
                        "SELECT manca FROM movimenti", schema)::join);
                // «begin» usato come alias confonde chi divide lo script: il DO dopo partirebbe davvero.
                assertThrows(CompletionException.class, deer.client.engine.QueryCheck.run(s,
                        "SELECT 1 AS begin, 2; DO $x$ BEGIN DELETE FROM movimenti; END $x$; COMMIT", schema)::join);
                // Per il server «€» fa parte del nome, quindi «$$» non apre un testo.
                assertThrows(CompletionException.class, deer.client.engine.QueryCheck.run(s,
                        "SELECT 1 AS a€$$; DELETE FROM movimenti; COMMIT; --$$", schema)::join);
                assertEquals(1, number(s, "SELECT nextval('" + SCHEMA + ".conta')"), "la sequenza non è andata avanti");
                assertEquals(100_000, number(s, "SELECT count(*) FROM " + SCHEMA + ".movimenti"));
            } finally {
                run(s, "DROP SCHEMA " + SCHEMA + " CASCADE");
            }
        }
    }

    @Test
    void iTempiDelleVersioniSiMisuranoEseguendole(@TempDir Path dir) throws Exception {
        assumeTrue(System.getenv("DEER_CLIENT_TEST_PG") != null);
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            prepare(s);
            try {
                run(s, "CREATE FUNCTION " + SCHEMA + ".svuota() RETURNS int LANGUAGE sql AS "
                        + "'DELETE FROM " + SCHEMA + ".movimenti; SELECT 1'");
                String schema = plugin.setSchemaSql(SCHEMA).orElseThrow();
                var all = new deer.client.engine.QueryTrial(List.of(
                        "SELECT id, pg_sleep(0.3)::text AS p FROM movimenti WHERE id <= 2",
                        "SELECT id, ''::text AS p FROM movimenti WHERE id <= 2",
                        "SELECT id, ''::text AS p FROM movimenti WHERE id <= 3",
                        "SELECT id, pg_sleep(30)::text AS p FROM movimenti WHERE id <= 2",
                        "SELECT svuota() AS id"), schema, 3, java.time.Duration.ofSeconds(3), m -> {}).run(s).join();
                assertEquals("[MEASURED, MEASURED, MEASURED, TIMED_OUT, FAILED]",
                        all.stream().map(m -> m.state()).toList().toString(), all.toString());
                assertEquals(deer.client.engine.QueryTrial.Result.EQUAL, all.get(1).result());
                assertEquals(deer.client.engine.QueryTrial.Result.DIFFERENT, all.get(2).result());
                assertTrue(all.get(0).median().orElseThrow().compareTo(all.get(1).median().orElseThrow()) > 0,
                        all.toString());
                assertEquals(100_000, number(s, "SELECT count(*) FROM " + SCHEMA + ".movimenti"));
                assertEquals(0, number(s, "SELECT count(*) FROM pg_stat_activity WHERE state = 'active' "
                        + "AND query LIKE '%pg_sleep(30)%' AND pid <> pg_backend_pid()"));
            } finally {
                run(s, "DROP SCHEMA " + SCHEMA + " CASCADE");
            }
        }
    }

    @Test
    void perPiuQueryLenteLIndiceComuneSiProponeUnaVoltaSola(@TempDir Path dir) throws Exception {
        assumeTrue(System.getenv("DEER_CLIENT_TEST_PG") != null);
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            prepare(s);
            try {
                String t = SCHEMA + ".movimenti";
                var slow = deer.client.engine.SlowQueryAnalysis.read(new deer.client.engine.TextRows(
                        List.of("q", "n", "t", "m", "r"), List.of(
                        List.of("SELECT * FROM " + t + " WHERE cliente_id = $1", "10", "900.5", "90", "50"),
                        List.of("SELECT count(*) FROM " + t + " WHERE cliente_id = 7", "1", "500", "500", "1"),
                        List.of("DELETE FROM " + t + " WHERE cliente_id = 7", "1", "700", "700", "5"),
                        List.of("BEGIN", "5", "300", "1", "0"),
                        List.of("SELECT manca FROM " + t, "1", "200", "200", "0"),
                        List.of("SELECT 1 AS begin, 2; DELETE FROM " + t, "1", "100", "100", "0"))));
                assertEquals(900.5, slow.getFirst().totalMillis());
                var all = new deer.client.engine.SlowQueryAnalysis(slow, r -> {}).run(s).join();
                assertEquals("[DONE, DONE, DONE, NO_PLAN, FAILED, NO_PLAN]",
                        all.stream().map(a -> a.state()).toList().toString(), all.toString());
                var indexes = deer.client.engine.SlowQueryAnalysis.indexes(all, plugin);
                assertEquals(1, indexes.size(), indexes.toString());
                assertEquals(List.of("cliente_id"), indexes.getFirst().columns());
                assertEquals(List.of(0, 1, 2), indexes.getFirst().queries());
                assertEquals(100_000, number(s, "SELECT count(*) FROM " + t), "una query è stata eseguita");
            } finally {
                run(s, "DROP SCHEMA " + SCHEMA + " CASCADE");
            }
        }
    }

    /** L'effetto di un indice su più query: con hypopg i costi, senza le sole query che può aiutare. Non resta niente. */
    @Test
    void lEffettoDiUnIndiceSuPiuQueryNonLasciaIndici(@TempDir Path dir) throws Exception {
        assumeTrue(System.getenv("DEER_CLIENT_TEST_PG") != null);
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            prepare(s);
            boolean installed = number(s, "SELECT count(*) FROM pg_extension WHERE extname = 'hypopg'") > 0;
            boolean available = number(s, "SELECT count(*) FROM pg_available_extensions WHERE name = 'hypopg'") > 0;
            try {
                String t = SCHEMA + ".movimenti";
                var slow = java.util.stream.Stream.of("SELECT * FROM " + t + " WHERE cliente_id = $1",
                        "SELECT * FROM " + t + " WHERE id = 7",
                        "INSERT INTO " + t + " SELECT 200000, 1, 1, 'x'",
                        "BEGIN").map(q -> new deer.client.engine.SlowQueryAnalysis.Slow(q, "", 1, 100)).toList();
                var all = new deer.client.engine.SlowQueryAnalysis(slow, r -> {}).run(s).join();
                var index = deer.client.engine.SlowQueryAnalysis.indexes(all, plugin).getFirst();
                if (!installed) {
                    assertEquals("[MAY_HELP, NOT_PROPOSED, NOT_PROPOSED, NO_PLAN]", outcomes(s, index, all));
                    if (available) {
                        run(s, "CREATE EXTENSION hypopg");
                    }
                }
                if (installed || available) {
                    assertEquals("[BETTER, SAME, SAME, NO_PLAN]", outcomes(s, index, all));
                    var effects = new deer.client.engine.IndexEffect(plugin, index, all, e -> {}).run(s).join();
                    assertTrue(effects.getFirst().after() < effects.getFirst().before() / 10, effects.toString());
                    assertTrue(effects.getFirst().indexBytes() > 0, effects.toString());
                    assertEquals(List.of(false, false, true, false), effects.stream().map(e -> e.writes()).toList());
                    assertEquals(0, hypothetical(s), "è rimasto un indice ipotetico");

                    // Se la connessione cade a metà prova, l'indice ipotetico sparisce con lei.
                    try (DatabaseSession other = PostgresIntegrationTest.open(profile(), pw, dir)) {
                        long pid = other.metadata().read(conn -> {
                            try (var st = conn.createStatement();
                                    var rs = st.executeQuery("SELECT pg_backend_pid() FROM hypopg_create_index('"
                                            + "CREATE INDEX ON " + t + " (nota)')")) {
                                rs.next();
                                return rs.getLong(1);
                            }
                        }).join();
                        assertEquals(1, number(s, "SELECT pg_terminate_backend(" + pid + ")::int"));
                    }
                    try (DatabaseSession again = PostgresIntegrationTest.open(profile(), pw, dir)) {
                        assertEquals(0, hypothetical(again));
                    }
                }
                assertEquals(1, number(s, "SELECT count(*) FROM pg_indexes WHERE schemaname = '" + SCHEMA
                        + "' AND tablename = 'movimenti'"), "resta solo la chiave primaria");
                assertEquals(100_000, number(s, "SELECT count(*) FROM " + t), "una query è stata eseguita");
            } finally {
                if (!installed) {
                    run(s, "DROP EXTENSION IF EXISTS hypopg");
                }
                run(s, "DROP SCHEMA " + SCHEMA + " CASCADE");
            }
        }
    }

    private String outcomes(DatabaseSession s, deer.client.db.advisor.IndexProposal index,
            List<deer.client.engine.SlowQueryAnalysis.Analyzed> all) {
        return new deer.client.engine.IndexEffect(plugin, index, all, e -> {}).run(s).join().stream()
                .map(e -> e.outcome()).toList().toString();
    }

    private static long hypothetical(DatabaseSession s) throws Exception {
        return s.metadata().read(conn -> {
            try (var st = conn.createStatement();
                    var rs = st.executeQuery("SELECT count(*) FROM hypopg_list_indexes")) {
                rs.next();
                return rs.getLong(1);
            }
        }).join();
    }
}
