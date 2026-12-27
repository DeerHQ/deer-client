package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.RowSink;
import deer.client.drivers.DriverLibrary;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Editor dati, piano di esecuzione, esportazione in streaming e importazione, su SQLite. */
class ModificheDatiTest {
    private static final MetaNode CLIENTI = new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "",
            false);

    private static ConnectionProfile sqlite(Path file, boolean autoCommit, boolean readOnly, Environment env) {
        return new ConnectionProfile("t", "prova", "sqlite", "", 0, file.toString(), "", "", Map.of(), env, "",
                readOnly, autoCommit, false);
    }

    private static DatabaseSession open(Path dir, boolean autoCommit, boolean readOnly, Environment env)
            throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(sqlite(dir.resolve("m.db"), autoCommit, readOnly, env), null);
    }

    private static void prepare(Path dir) throws Exception {
        try (var s = open(dir, true, false, Environment.DEV)) {
            s.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT NOT NULL, nato DATE, saldo NUMERIC)",
                    ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO clienti VALUES (1, 'Ada', '1990-01-01', 10), (2, 'Bruno', NULL, 20)",
                    ExecutionOptions.DEFAULT).join();
        }
    }

    private static List<List<Object>> rows(DatabaseSession s, String sql) {
        return ((ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join()).rows();
    }

    private static Throwable failure(Runnable r) {
        try {
            r.run();
        } catch (CompletionException e) {
            return e.getCause();
        }
        throw new AssertionError("doveva fallire");
    }

    private static long count(DatabaseSession s, String sql) {
        return ((Number) rows(s, sql).getFirst().getFirst()).longValue();
    }

    private static DataEditor editor(DatabaseSession s) throws DatabaseException {
        return new DataEditor(s.plugin(), s.metadata().tableInfo(CLIENTI).join());
    }

    @Test
    void leModificheDellaGrigliaSiApplicanoInUnaTransazione(@TempDir Path dir) throws Exception {
        prepare(dir);
        try (var s = open(dir, true, false, Environment.DEV)) {
            DataEditor e = editor(s);
            var statements = e.statements(List.of(
                    new RowChange.Update(Map.of("id", 1), Map.of("nome", "Ada L.", "nato", "1991-02-03")),
                    new RowChange.Delete(Map.of("id", 2)),
                    new RowChange.Insert(Map.of("id", "3", "nome", "Carla", "saldo", "30.5"))));
            assertEquals(3, s.apply(statements, ExecutionOptions.DEFAULT).join());
            assertFalse(s.transactionPending());
            assertTrue(s.isAutoCommit());
            assertEquals(List.of(List.of(1, "Ada L.", "1991-02-03"), List.of(3, "Carla", "")),
                    rows(s, "SELECT id, nome, COALESCE(nato, '') FROM clienti ORDER BY id"));
        }
    }

    @Test
    void unaRigaCheNonCePiuAnnullaTutteLeModifiche(@TempDir Path dir) throws Exception {
        prepare(dir);
        try (var s = open(dir, true, false, Environment.DEV)) {
            DataEditor e = editor(s);
            var statements = e.statements(List.of(
                    new RowChange.Update(Map.of("id", 1), Map.of("nome", "cambiato")),
                    new RowChange.Delete(Map.of("id", 99))));
            Throwable t = failure(() -> s.apply(statements, ExecutionOptions.DEFAULT).join());
            assertInstanceOf(DatabaseException.class, t);
            assertTrue(t.getMessage().contains("n. 2"), t.getMessage());
            assertTrue(t.getMessage().contains("\"id\" = 99"), t.getMessage());
            assertEquals(List.of(List.of("Ada")), rows(s, "SELECT nome FROM clienti WHERE id = 1"));
            assertTrue(s.isAutoCommit());
        }
    }

    @Test
    void inTransazioneManualeLeModificheRestanoDaConfermare(@TempDir Path dir) throws Exception {
        prepare(dir);
        try (var s = open(dir, false, false, Environment.DEV)) {
            s.execute("INSERT INTO clienti VALUES (5, 'prima', NULL, 0)", ExecutionOptions.DEFAULT).join();
            DataEditor e = editor(s);
            var ok = e.statements(List.of(new RowChange.Update(Map.of("id", 1), Map.of("nome", "manuale"))));
            assertEquals(1, s.apply(ok, ExecutionOptions.DEFAULT).join());
            assertTrue(s.transactionPending());
            var ko = e.statements(List.of(new RowChange.Update(Map.of("id", 2), Map.of("nome", "x")),
                    new RowChange.Delete(Map.of("id", 42))));
            failure(() -> s.apply(ko, ExecutionOptions.DEFAULT).join());
            assertTrue(s.transactionPending(), "il lavoro precedente resta nella transazione");
            assertEquals(List.of(List.of("manuale"), List.of("Bruno"), List.of("prima")),
                    rows(s, "SELECT nome FROM clienti ORDER BY id"));
            s.rollback().join();
            assertEquals(List.of(List.of("Ada"), List.of("Bruno")), rows(s, "SELECT nome FROM clienti ORDER BY id"));
        }
    }

    @Test
    void inSolaLetturaEInProduzioneLeModificheSiFermano(@TempDir Path dir) throws Exception {
        prepare(dir);
        List<BoundStatement> update;
        try (var s = open(dir, true, false, Environment.DEV)) {
            update = editor(s).statements(List.of(new RowChange.Update(Map.of("id", 1), Map.of("nome", "P"))));
        }
        try (var s = open(dir, true, true, Environment.DEV)) {
            Throwable t = failure(() -> s.apply(update, ExecutionOptions.DEFAULT).join());
            assertTrue(t.getMessage().contains("sola lettura"), t.getMessage());
            Throwable i = failure(() -> s.insertBatch(CLIENTI, List.of("nome"),
                    List.<List<Object>>of(List.of("x")).iterator(), 10, ExecutionOptions.DEFAULT).join());
            assertTrue(i.getMessage().contains("sola lettura"), i.getMessage());
        }
        try (var s = open(dir, true, false, Environment.PROD)) {
            assertInstanceOf(ConfirmationRequiredException.class,
                    failure(() -> s.apply(update, ExecutionOptions.DEFAULT).join()));
            assertEquals(1, s.apply(update, ExecutionOptions.DEFAULT.confirm()).join());
            assertEquals(List.of(List.of("P")), rows(s, "SELECT nome FROM clienti WHERE id = 1"));
        }
    }

    @Test
    void ilPianoDiEsecuzioneDiSqliteRestituisceRighe(@TempDir Path dir) throws Exception {
        prepare(dir);
        try (var s = open(dir, true, false, Environment.DEV)) {
            ExecutionResult.Rows plan = s.explain("SELECT * FROM clienti WHERE id = 1;", false,
                    ExecutionOptions.DEFAULT).join();
            assertTrue(plan.sql().startsWith("EXPLAIN QUERY PLAN SELECT"), plan.sql());
            assertFalse(plan.rows().isEmpty());
            assertTrue(plan.columns().stream().anyMatch(c -> c.label().equals("detail")));
            // SQLite non esegue l'istruzione per il piano: ANALYZE si ignora e nulla cambia.
            s.explain("DELETE FROM clienti", true, ExecutionOptions.DEFAULT).join();
            assertEquals(2, rows(s, "SELECT id FROM clienti").size());
        }
    }

    @Test
    void lEsportazioneLeggeLeRigheUnaAllaVolta(@TempDir Path dir) throws Exception {
        prepare(dir);
        try (var s = open(dir, true, false, Environment.DEV)) {
            List<String> events = new ArrayList<>();
            RowSink sink = new RowSink() {
                @Override
                public void start(List<ColumnInfo> columns) {
                    events.add("start " + columns.stream().map(ColumnInfo::label).toList());
                }

                @Override
                public void row(List<Object> values) {
                    events.add("row " + values);
                }

                @Override
                public void end() {
                    events.add("end");
                }
            };
            long n = s.stream("SELECT id, nome FROM clienti ORDER BY id", new ExecutionOptions(1, 1, false), sink)
                    .join();
            assertEquals(2, n);
            assertEquals(List.of("start [id, nome]", "row [1, Ada]", "row [2, Bruno]", "end"), events);
            assertTrue(s.isAutoCommit());
        }
    }

    @Test
    void unErroreDiScritturaFermaLEsportazioneSenzaChiamareEnd(@TempDir Path dir) throws Exception {
        prepare(dir);
        try (var s = open(dir, true, false, Environment.DEV)) {
            List<String> events = new ArrayList<>();
            RowSink sink = new RowSink() {
                @Override
                public void start(List<ColumnInfo> columns) {}

                @Override
                public void row(List<Object> values) throws IOException {
                    throw new IOException("disco pieno");
                }

                @Override
                public void end() {
                    events.add("end");
                }
            };
            Throwable t = failure(() -> s.stream("SELECT * FROM clienti", ExecutionOptions.DEFAULT, sink).join());
            assertTrue(t.getMessage().contains("disco pieno"), t.getMessage());
            assertTrue(events.isEmpty());
            assertEquals(2, rows(s, "SELECT id FROM clienti").size(), "la sessione resta usabile");
        }
    }

    @Test
    void lImportazioneInserisceABatchEConverteIlTesto(@TempDir Path dir) throws Exception {
        prepare(dir);
        try (var s = open(dir, true, false, Environment.DEV)) {
            List<List<Object>> data = new ArrayList<>();
            for (int i = 10; i < 25; i++) {
                data.add(Arrays.asList(String.valueOf(i), "n" + i, i % 2 == 0 ? "" : "2020-01-0" + (i % 9 + 1)));
            }
            long n = s.insertBatch(CLIENTI, List.of("id", "nome", "nato"), data.iterator(), 4,
                    ExecutionOptions.DEFAULT).join();
            assertEquals(15, n);
            assertEquals(17, count(s, "SELECT count(*) FROM clienti"));
            assertEquals(List.of(List.of("integer")), rows(s, "SELECT typeof(id) FROM clienti WHERE id = 11"));
            assertEquals(8, count(s, "SELECT count(*) FROM clienti WHERE id >= 10 AND nato IS NULL"));
        }
    }

    @Test
    void unaRigaSbagliataAnnullaTuttaLImportazione(@TempDir Path dir) throws Exception {
        prepare(dir);
        try (var s = open(dir, true, false, Environment.DEV)) {
            List<List<Object>> data = List.of(List.of("10", "ok"), List.of("undici", "no"));
            Throwable t = failure(() -> s.insertBatch(CLIENTI, List.of("id", "nome"), data.iterator(), 1,
                    ExecutionOptions.DEFAULT).join());
            assertTrue(t.getMessage().contains("Riga 2"), t.getMessage());
            assertEquals(2, count(s, "SELECT count(*) FROM clienti"));
        }
    }
}
