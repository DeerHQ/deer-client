package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Le pagine per chiave della scheda Dati: poche righe per richiesta,
 * tutte le righe una volta sola, nell'ordine della chiave.
 */
class KeysetPagingTest {

    private static final MetaNode T = new MetaNode(MetaKind.TABLE, "t", null, null, null, null, "", false);

    private static DatabaseSession open(Path dir) throws Exception {
        var profile = new ConnectionProfile("t", "prova", "sqlite", "", 0, dir.resolve("k.db").toString(), "", "",
                Map.of(), Environment.DEV, "", false, true, false);
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        return factory.open(profile, null);
    }

    private static ColumnDef col(String name, String type, int jdbc, int ordinal) {
        return new ColumnDef(name, type, jdbc, 0, 0, false, null, false, "", ordinal);
    }

    private static TableInfo info(List<ColumnDef> columns, List<String> key) {
        return new TableInfo(T, columns, key, List.of(), List.of(), "");
    }

    private static TableInfo simple() {
        return info(List.of(col("id", "INTEGER", Types.INTEGER, 1), col("nome", "TEXT", Types.VARCHAR, 2)),
                List.of("id"));
    }

    /** Legge tutte le pagine come la scheda Dati e restituisce le righe in ordine. */
    private static List<List<Object>> all(DatabaseSession s, KeysetPaging paging, int size) throws Exception {
        List<List<Object>> out = new ArrayList<>();
        ExecutionResult.Rows page = s.query(paging.first(size), size).join();
        out.addAll(page.rows());
        int requests = 1;
        while (page.hasMore()) {
            page = s.query(paging.after(page.columns(), out.getLast(), size), size).join();
            assertFalse(page.rows().isEmpty(), "una pagina annunciata non è mai vuota");
            assertTrue(page.rows().size() <= size);
            out.addAll(page.rows());
            requests++;
        }
        assertEquals(Math.max(1, (out.size() + size - 1) / size), requests, "nessuna richiesta in più");
        return out;
    }

    @ParameterizedTest(name = "{0} righe")
    @ValueSource(ints = {0, 1, 199, 200, 201, 399, 400, 401, 5000})
    void lePaginePerChiaveDannoTutteLeRigheUnaVoltaNellOrdineDellaChiave(int count, @TempDir Path dir)
            throws Exception {
        try (var s = open(dir)) {
            s.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, nome TEXT)", ExecutionOptions.DEFAULT).join();
            if (count > 0) {
                // Inserite in ordine sparso: l'ordine delle pagine viene dalla chiave, non dall'inserimento.
                s.execute("INSERT INTO t (id, nome) WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c "
                        + "WHERE x < " + count + ") SELECT (x * 7919) % 1000003, 'n' || x FROM c",
                        ExecutionOptions.DEFAULT).join();
            }
            KeysetPaging paging = KeysetPaging.of(s.plugin(), simple(), "", "").orElseThrow();
            List<List<Object>> rows = all(s, paging, 200);
            assertEquals(count, rows.size());
            List<Long> ids = rows.stream().map(r -> ((Number) r.getFirst()).longValue()).toList();
            assertEquals(ids.stream().sorted().distinct().toList(), ids, "ordinate per chiave, senza duplicati");
        }
    }

    @Test
    void laPrimaPaginaChiedeSoloUnaRigaInPiu(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            KeysetPaging paging = KeysetPaging.of(s.plugin(), simple(), "", "").orElseThrow();
            String sql = paging.first(200).sql();
            assertTrue(sql.endsWith("LIMIT 201"), sql);
            assertTrue(sql.contains("ORDER BY"), sql);
        }
    }

    @Test
    void unaChiaveCompostaETestualeScorreSenzaBuchi(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            s.execute("CREATE TABLE t (a TEXT NOT NULL, b INTEGER NOT NULL, v TEXT, PRIMARY KEY (a, b))",
                    ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t (a, b, v) WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c "
                    + "WHERE x < 650) SELECT 'k' || (x % 7), x, 'v' || x FROM c", ExecutionOptions.DEFAULT).join();
            TableInfo composite = info(List.of(col("a", "TEXT", Types.VARCHAR, 1),
                    col("b", "INTEGER", Types.INTEGER, 2), col("v", "TEXT", Types.VARCHAR, 3)), List.of("a", "b"));
            KeysetPaging paging = KeysetPaging.of(s.plugin(), composite, "", "").orElseThrow();
            List<List<Object>> rows = all(s, paging, 100);
            assertEquals(650, rows.size());
            List<String> keys = rows.stream().map(r -> r.get(0) + "/" + r.get(1)).toList();
            assertEquals(650, keys.stream().distinct().count());
            for (int i = 1; i < rows.size(); i++) {
                String a0 = (String) rows.get(i - 1).get(0);
                String a1 = (String) rows.get(i).get(0);
                long b0 = ((Number) rows.get(i - 1).get(1)).longValue();
                long b1 = ((Number) rows.get(i).get(1)).longValue();
                assertTrue(a0.compareTo(a1) < 0 || a0.equals(a1) && b0 < b1, "ordine della chiave alla riga " + i);
            }
        }
    }

    @Test
    void ilFiltroDellUtenteValeSuTutteLePagine(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            s.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, nome TEXT)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t (id, nome) WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c "
                    + "WHERE x < 1000) SELECT x, 'n' || x FROM c", ExecutionOptions.DEFAULT).join();
            // Un OR nel filtro: senza parentesi la condizione della chiave lo romperebbe.
            KeysetPaging paging = KeysetPaging.of(s.plugin(), simple(), "WHERE id % 3 = 0 OR id < 5", "")
                    .orElseThrow();
            List<List<Object>> rows = all(s, paging, 50);
            long expected = java.util.stream.LongStream.rangeClosed(1, 1000).filter(i -> i % 3 == 0 || i < 5).count();
            assertEquals(expected, rows.size());
        }
    }

    @Test
    void senzaChiaveOConUnOrdineSceltoSiRestaAlModoDiPrima() {
        DatabasePlugin plugin = PluginRegistry.load().byId("sqlite").orElseThrow();
        assertTrue(KeysetPaging.of(plugin, null, "", "").isEmpty(), "struttura non ancora nota");
        assertTrue(KeysetPaging.of(plugin, simple(), "", "nome DESC").isEmpty(), "ordine scelto dall'utente");
        assertTrue(KeysetPaging.of(plugin, info(simple().columns(), List.of()), "", "").isEmpty(), "senza chiave");
        TableInfo real = info(List.of(col("x", "REAL", Types.DOUBLE, 1)), List.of("x"));
        assertTrue(KeysetPaging.of(plugin, real, "", "").isEmpty(), "chiave in virgola mobile");
        TableInfo date = info(List.of(col("d", "TIMESTAMP", Types.TIMESTAMP, 1)), List.of("d"));
        assertTrue(KeysetPaging.of(plugin, date, "", "").isEmpty(), "chiave temporale");
        MetaNode view = new MetaNode(MetaKind.VIEW, "v", null, null, null, null, "", false);
        TableInfo onView = new TableInfo(view, simple().columns(), List.of("id"), List.of(), List.of(), "");
        assertTrue(KeysetPaging.of(plugin, onView, "", "").isEmpty(), "una vista");
    }

    @Test
    void unaQueryConParametriNonChiudeIlCursoreDellEditor(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            s.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, nome TEXT)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t (id, nome) WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c "
                    + "WHERE x < 450) SELECT x, 'n' || x FROM c", ExecutionOptions.DEFAULT).join();
            var editor = (ExecutionResult.Rows) s.execute("SELECT id FROM t ORDER BY id",
                    new ExecutionOptions(500, 200, false)).join();
            assertTrue(editor.hasMore());
            KeysetPaging paging = KeysetPaging.of(s.plugin(), simple(), "", "").orElseThrow();
            s.query(paging.first(10), 10).join();
            var next = s.fetchMore(200).join();
            assertEquals(200, next.rows().size());
            assertEquals(201L, ((Number) next.rows().getFirst().getFirst()).longValue());
        }
    }
}
