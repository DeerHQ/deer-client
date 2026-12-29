package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.InstanceComparison.Verdict;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La stessa query su più istanze: esecuzione, errori di una sola, annullamento e confronto. */
class QuerySuPiuIstanzeTest {
    /** Conta fino a un numero che SQLite non raggiunge in tempi ragionevoli. */
    private static final String ENDLESS = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n) "
            + "SELECT count(*) FROM n";

    private static DatabaseSession sqlite(Path dir, String name) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(TransazioniSmartTest.sqlite(dir.resolve(name), true, ConnectionOptions.DEFAULTS), null);
    }

    private static void run(DatabaseSession s, String... sql) {
        for (String st : sql) {
            s.execute(st, ExecutionOptions.DEFAULT).join();
        }
    }

    private static InstanceQuery.Rows rows(boolean more, List<String> columns, Object[]... rows) {
        List<List<Object>> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(Arrays.asList(r));
        }
        return new InstanceQuery.Rows(columns.stream().map(c -> new ColumnInfo(c, "", Types.OTHER)).toList(), out,
                more, Duration.ZERO);
    }

    private static Object[] row(Object... values) {
        return values;
    }

    @Test
    void unIstanzaLentaOInErroreNonFermaLeAltre(@TempDir Path dir) throws Exception {
        try (var a = sqlite(dir, "a.db"); var b = sqlite(dir, "b.db"); var c = sqlite(dir, "c.db")) {
            run(a, "CREATE TABLE t (id INTEGER)", "INSERT INTO t VALUES (1), (2)");
            run(b, "CREATE TABLE t (id INTEGER)", "INSERT INTO t VALUES (2), (1)");
            InstanceQuery slow = new InstanceQuery(ENDLESS, null, 10);
            var waiting = slow.run(a);
            var first = new InstanceQuery("SELECT id FROM t", null, 10).run(a);
            var second = new InstanceQuery("SELECT id FROM t", null, 10).run(b);
            var broken = new InstanceQuery("SELECT id FROM t", null, 10).run(c);
            assertEquals(2, first.get(20, TimeUnit.SECONDS).rows().size());
            assertEquals(Verdict.EQUAL, InstanceComparison.of(first.join(), second.get(20, TimeUnit.SECONDS)).verdict(),
                    "le stesse righe in un altro ordine");
            var error = assertThrows(CompletionException.class, broken::join);
            assertTrue(error.getCause().getMessage().contains("t"), error.getCause().getMessage());
            assertFalse(waiting.isDone(), "quella lenta gira ancora");
            slow.cancel();
            assertThrows(CompletionException.class, waiting::join);
            for (int i = 0; i < 200 && a.sideConnectionsLent() > 0; i++) {
                Thread.sleep(50);
            }
            assertEquals(0, a.sideConnectionsLent(), "il server ha smesso davvero e la connessione è tornata");
        }
    }

    /** Nomi tra virgolette che cambiano solo nelle maiuscole sono colonne diverse, anche in un altro ordine. */
    @Test
    void leColonneDistinteSoloPerMaiuscoleSiConfrontanoPerNome() {
        var reference = rows(false, List.of("m", "M"), row(1, 2));
        assertEquals(Verdict.DIFFERENT, InstanceComparison.of(reference,
                rows(false, List.of("M", "m"), row(1, 2))).verdict());
        assertEquals(Verdict.EQUAL, InstanceComparison.of(reference,
                rows(false, List.of("M", "m"), row(2, 1))).verdict());
        var single = InstanceComparison.of(reference, rows(false, List.of("M"), row(2)));
        assertEquals(Verdict.EQUAL, single.verdict());
        assertEquals(List.of("M"), single.common());
        assertEquals(List.of("m"), single.onlyReferenceColumns());
        assertEquals(Verdict.EQUAL, InstanceComparison.of(reference,
                rows(false, List.of("X", "m"), row(9, 1))).verdict());
    }

    /** Un {@code timestamptz} di PostgreSQL e un {@code TIMESTAMP} di MySQL: solo il primo ha lo scostamento. */
    @Test
    void loScostamentoContaSoloSeLoDiconoTutteEDueLeIstanze() {
        var summer = rows(false, List.of("quando"), row("2024-10-27 02:30:00.5+02:00"), row("infinity"));
        var winter = rows(false, List.of("quando"), row("2024-10-27 02:30:00.5+01:00"), row("infinity"));
        var local = rows(false, List.of("quando"), row("2024-10-27 02:30:00.50"), row("infinity"));
        assertEquals(Verdict.EQUAL, InstanceComparison.of(summer, local).verdict());
        assertEquals(Verdict.EQUAL, InstanceComparison.of(local, winter).verdict());
        assertEquals(Verdict.EQUAL, InstanceComparison.of(summer, summer).verdict());
        assertEquals(Verdict.DIFFERENT, InstanceComparison.of(summer, winter).verdict());
    }

    @Test
    void annullataPrimaDiPartireNonLegge(@TempDir Path dir) throws Exception {
        try (var a = sqlite(dir, "a.db")) {
            InstanceQuery q = new InstanceQuery(ENDLESS, null, 10);
            q.cancel();
            assertThrows(CompletionException.class, () -> q.run(a).join());
            for (int i = 0; i < 100 && a.sideConnectionsLent() > 0; i++) {
                Thread.sleep(50);
            }
            assertEquals(0, a.sideConnectionsLent());
        }
    }

    @Test
    void cioCheNonEUnaLetturaNonParte(@TempDir Path dir) throws Exception {
        try (var a = sqlite(dir, "a.db")) {
            run(a, "CREATE TABLE t (id INTEGER)");
            for (String sql : List.of("INSERT INTO t VALUES (1)", "DELETE FROM t WHERE id = 1", "DROP TABLE t",
                    "SELECT * INTO copia FROM t", "EXPLAIN ANALYZE DELETE FROM t", "COMMIT", "CALL fai()", " ")) {
                assertFalse(InstanceQuery.accepts(sql), sql);
                assertThrows(CompletionException.class, () -> new InstanceQuery(sql, null, 10).run(a).join(), sql);
            }
            assertEquals(0, a.sideConnectionsOpen(), "nessuna connessione aperta per un'istruzione rifiutata");
            assertTrue(InstanceQuery.accepts("SELECT 1"));
            assertTrue(InstanceQuery.accepts("WITH x AS (SELECT 1) SELECT * FROM x"));
        }
    }

    @Test
    void laTransazioneDellEditorRestaComEra(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        try (var s = factory.open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            run(s, "CREATE TABLE t (id INT)", "INSERT INTO t VALUES (1)");
            s.setAutoCommit(false).join();
            run(s, "INSERT INTO t VALUES (2)");
            assertTrue(s.transactionPending());
            assertEquals(1, new InstanceQuery("SELECT * FROM t", null, 10).run(s).get(20, TimeUnit.SECONDS).rows()
                    .size(), "la modifica non confermata non si vede");
            assertTrue(s.transactionPending(), "la transazione è ancora aperta");
            var mine = (ExecutionResult.Rows) s.execute("SELECT * FROM t", ExecutionOptions.DEFAULT).join();
            assertEquals(2, mine.rows().size());
            s.rollback().join();
        }
    }

    /** Una connessione H2 in memoria che ricorda la sola lettura, come fa pgjdbc, e può non saperla togliere. */
    private static Connection remembering(List<Boolean> calls, boolean before, boolean stuck) throws SQLException {
        Connection real = DriverManager.getConnection("jdbc:h2:mem:");
        boolean[] readOnly = {before};
        return (Connection) Proxy.newProxyInstance(QuerySuPiuIstanzeTest.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("isReadOnly")) {
                        return readOnly[0];
                    }
                    if (method.getName().equals("setReadOnly")) {
                        calls.add((Boolean) args[0]);
                        if (stuck && !(Boolean) args[0]) {
                            throw new SQLException("non si può");
                        }
                        readOnly[0] = (Boolean) args[0];
                        return null;
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /** Le chiamate a setReadOnly di due letture di fila, e quante connessioni laterali sono servite. */
    private static List<Object> readTwice(Path dir, boolean before, boolean stuck) throws Exception {
        List<Boolean> calls = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger opened = new AtomicInteger();
        var plugin = PluginRegistry.load().byId("h2").orElseThrow();
        try (var s = new DatabaseSession(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), plugin,
                DriverManager.getConnection("jdbc:h2:mem:"), () -> {
                    opened.incrementAndGet();
                    try {
                        return remembering(calls, before, stuck);
                    } catch (SQLException e) {
                        throw new IllegalStateException(e);
                    }
                })) {
            for (int i = 0; i < 2; i++) {
                assertEquals(1, new InstanceQuery("SELECT 1", null, 10).run(s).get(20, TimeUnit.SECONDS).rows()
                        .size());
            }
        }
        return List.of(List.copyOf(calls), opened.get());
    }

    @Test
    void leggeInSolaLetturaELaTogliePrimaDiRestituireLaConnessione(@TempDir Path dir) throws Exception {
        assertEquals(List.of(List.of(true, false, true, false), 1), readTwice(dir, false, false));
        assertEquals(List.of(List.of(), 1), readTwice(dir, true, false), "quella del profilo non si tocca");
        assertEquals(List.of(List.of(true, false, true, false), 2), readTwice(dir, false, true),
                "se non si toglie la connessione non si riusa");
    }

    @Test
    void loSchemaSceltoValeSoloPerQuellaLettura(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        try (var s = factory.open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            run(s, "CREATE TABLE t (nome VARCHAR(20))", "INSERT INTO t VALUES ('predefinito')", "CREATE SCHEMA altro",
                    "CREATE TABLE altro.t (nome VARCHAR(20))", "INSERT INTO altro.t VALUES ('altro')");
            String schema = s.plugin().setSchemaSql("ALTRO").orElseThrow();
            assertEquals(List.of(List.of("altro")), new InstanceQuery("SELECT nome FROM t", schema, 10).run(s)
                    .get(20, TimeUnit.SECONDS).rows());
            assertEquals(List.of(List.of("predefinito")), new InstanceQuery("SELECT nome FROM t", null, 10).run(s)
                    .get(20, TimeUnit.SECONDS).rows());
            var both = new DataCompare().run(new DataCompare.Source(s, "SELECT nome FROM t ORDER BY nome", schema),
                    new DataCompare.Source(s, "SELECT nome FROM t ORDER BY nome"), List.of("nome")).join();
            assertEquals(1, both.onlyLeft());
            assertEquals(1, both.onlyRight());
        }
    }

    @Test
    void oltreIlLimiteDiceCheCeNeSonoAltre(@TempDir Path dir) throws Exception {
        try (var a = sqlite(dir, "a.db")) {
            run(a, "CREATE TABLE t (id INTEGER)", "INSERT INTO t VALUES (1), (2), (3)");
            var part = new InstanceQuery("SELECT id FROM t ORDER BY id", null, 2).run(a).get(20, TimeUnit.SECONDS);
            assertEquals(2, part.rows().size());
            assertTrue(part.more());
            var whole = new InstanceQuery("SELECT id FROM t ORDER BY id", null, 3).run(a).get(20, TimeUnit.SECONDS);
            assertEquals(3, whole.rows().size());
            assertFalse(whole.more(), "una pagina piena non vuol dire altre righe");
        }
    }

    @Test
    void ilConfrontoContaLeRigheEDistingueCioCheNonHaLetto() {
        List<String> cols = List.of("id", "prezzo");
        var reference = rows(false, cols, row(1, new java.math.BigDecimal("1.50")), row(2, null), row(2, null));
        assertEquals(Verdict.EQUAL, InstanceComparison.of(reference, rows(false, List.of("ID", "Prezzo"),
                row(2L, null), row(1L, 1.5), row(2L, null))).verdict(), "1.50 e 1.5 sono lo stesso numero");
        var fewer = InstanceComparison.of(reference, rows(false, cols, row(1, 1.5), row(2, null), row(3, 0)));
        assertEquals(Verdict.DIFFERENT, fewer.verdict());
        assertEquals(2, fewer.equal());
        assertEquals(1, fewer.onlyReference(), "una riga ripetuta conta quante volte c'è");
        assertEquals(1, fewer.onlyInstance());

        var part = rows(true, cols, row(1, 1.5));
        assertEquals(Verdict.EQUAL_AS_READ, InstanceComparison.of(part, part).verdict());
        assertEquals(Verdict.UNDECIDED, InstanceComparison.of(part, rows(true, cols, row(9, 1))).verdict());
        assertEquals(Verdict.DIFFERENT, InstanceComparison.of(part, rows(false, cols, row(1, 1.5))).verdict(),
                "una finisce e l'altra no");
    }

    @Test
    void leColonneDiverseEIValoriLettiInParteSiDicono() {
        var reference = rows(false, List.of("id", "nome"), row(1, "Ada"));
        var extra = InstanceComparison.of(reference, rows(false, List.of("id", "citta"), row(1, "Roma")));
        assertEquals(Verdict.EQUAL, extra.verdict());
        assertEquals(List.of("id"), extra.common());
        assertEquals(List.of("nome"), extra.onlyReferenceColumns());
        assertEquals(List.of("citta"), extra.onlyInstanceColumns());
        assertTrue(extra.skippedColumns());
        assertEquals(Verdict.NO_COMMON_COLUMNS, InstanceComparison.of(reference,
                rows(false, List.of("altro"), row(1))).verdict());

        String cut = "x".repeat(ValueFormatter.LOB_PREVIEW) + "…";
        var preview = rows(false, List.of("testo"), row(cut));
        assertEquals(Verdict.EQUAL_AS_READ, InstanceComparison.of(preview, preview).verdict());
        var bytes = rows(false, List.of("b"), row(new ValueFormatter.Binary(new byte[] {1, 2}, 2)));
        assertEquals(Verdict.EQUAL, InstanceComparison.of(bytes, rows(false, List.of("b"),
                row(new ValueFormatter.Binary(new byte[] {1, 2}, 2)))).verdict());
        assertEquals(Verdict.DIFFERENT, InstanceComparison.of(bytes, rows(false, List.of("b"),
                row(new ValueFormatter.Binary(new byte[] {1, 3}, 2)))).verdict());
        // Due colonne con lo stesso nome si accoppiano nell'ordine, non con la prima due volte.
        var join = rows(false, List.of("id", "id"), row(1, 2));
        assertEquals(Verdict.DIFFERENT, InstanceComparison.of(join, rows(false, List.of("id", "id"), row(1, 3)))
                .verdict());
    }
}
