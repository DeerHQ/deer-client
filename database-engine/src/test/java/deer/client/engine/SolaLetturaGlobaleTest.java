package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.ReadOnlyMode;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminStatement;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * L'interruttore globale «Solo lettura»: con l'interruttore acceso nessuna
 * strada della sessione porta una scrittura al database, su una connessione
 * che di suo scriverebbe; le letture continuano.
 */
class SolaLetturaGlobaleTest {

    @AfterEach
    void spegni() {
        ReadOnlyMode.reset();
    }

    private static ConnectionFactory factory(Path dir) {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }

    private static ConnectionProfile sqlite(Path file) {
        return new ConnectionProfile("t", "prova", "sqlite", "", 0, file.toString(), "", "", Map.of(),
                Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS);
    }

    private static DatabaseSession prepared(Path dir) throws Exception {
        DatabaseSession s = factory(dir).open(sqlite(dir.resolve("a.db")), null);
        s.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, v INTEGER)", ExecutionOptions.DEFAULT).join();
        s.execute("INSERT INTO t VALUES (1, 10), (2, 20)", ExecutionOptions.DEFAULT).join();
        return s;
    }

    private static long count(DatabaseSession s, String sql) {
        var r = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return ((Number) r.rows().getFirst().getFirst()).longValue();
    }

    private static void refused(CompletableFuture<?> f) {
        try {
            f.join();
        } catch (CompletionException e) {
            ReadOnlyModeException ro = assertInstanceOf(ReadOnlyModeException.class, e.getCause());
            assertTrue(ro.getMessage().contains("Solo lettura"), ro.getMessage());
            return;
        }
        throw new AssertionError("l'azione doveva essere rifiutata");
    }

    @Test
    void conLInterruttoreAccesoNessunaScritturaArrivaAlDatabase(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = prepared(dir)) {
            ReadOnlyMode.set(true);
            ExecutionOptions yes = ExecutionOptions.DEFAULT.confirm();
            refused(s.execute("UPDATE t SET v = 0 WHERE id = 1", yes));
            refused(s.execute("DELETE FROM t", yes));
            refused(s.execute("CREATE TABLE u (a INTEGER)", yes));
            refused(s.execute("DROP TABLE t", yes));
            refused(s.execute("SELECT * INTO copia FROM t", yes));
            refused(s.executeHeld("UPDATE t SET v = 0 WHERE id = 1", yes));
            refused(s.apply(List.of(new BoundStatement("UPDATE t SET v = ? WHERE id = ?", List.of(0, 1))), yes));
            MetaNode t = new MetaNode(MetaKind.TABLE, "t", null, null, null, null, "", false);
            refused(s.insertBatch(t, List.of("id", "v"), List.<List<Object>>of(List.of(3, 30)).iterator(), 10, yes));
            refused(s.stream("DELETE FROM t WHERE id = 1", yes, new deer.client.db.RowSink() {
                @Override
                public void start(List<deer.client.db.ColumnInfo> columns) {}

                @Override
                public void row(List<Object> values) {}

                @Override
                public void end() {}
            }));
            refused(s.admin().run(AdminStatement.of(List.of("VACUUM")), true, line -> { }));
            assertTrue(DryRun.refusal(s.plugin(), s.profile(), List.of("UPDATE t SET v = 1 WHERE id = 1"))
                    .orElseThrow().message().contains("Solo lettura"));
            // Le letture continuano.
            assertEquals(2, count(s, "SELECT COUNT(*) FROM t"));
            assertEquals(30, count(s, "SELECT SUM(v) FROM t"));
            ReadOnlyMode.set(false);
            assertEquals(30, count(s, "SELECT SUM(v) FROM t"), "niente è cambiato");
            assertEquals(1, count(s, "SELECT COUNT(*) FROM sqlite_master WHERE name = 't'"));
            assertEquals(0, count(s, "SELECT COUNT(*) FROM sqlite_master WHERE name IN ('u', 'copia')"));
        }
    }

    @Test
    void spentoLeScrittureTornanoPossibili(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = prepared(dir)) {
            ReadOnlyMode.set(true);
            refused(s.execute("UPDATE t SET v = 0 WHERE id = 1", ExecutionOptions.DEFAULT));
            ReadOnlyMode.set(false);
            s.execute("UPDATE t SET v = 0 WHERE id = 1", ExecutionOptions.DEFAULT).join();
            assertEquals(20, count(s, "SELECT SUM(v) FROM t"));
        }
    }

    @Test
    void leTransazioniEIMetadatiRestano(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = prepared(dir)) {
            ReadOnlyMode.set(true);
            s.execute("BEGIN", ExecutionOptions.DEFAULT).join();
            s.execute("ROLLBACK", ExecutionOptions.DEFAULT).join();
            var rows = s.metadata().query("SELECT COUNT(*) FROM t", 10).join();
            assertEquals("2", rows.rows().getFirst().getFirst());
            refused(s.metadata().query("DELETE FROM t", 10));
        }
    }
}
