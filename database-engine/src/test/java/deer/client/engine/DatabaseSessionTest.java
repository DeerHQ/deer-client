package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseSessionTest {

    private static ConnectionProfile sqlite(Path file, boolean autoCommit, boolean readOnly, Environment env) {
        return new ConnectionProfile("t", "prova", "sqlite", "", 0, file.toString(), "", "", Map.of(), env, "",
                readOnly, autoCommit, false);
    }

    private static ConnectionFactory factory(Path dir) {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }

    private static Throwable failure(Runnable r) {
        try {
            r.run();
        } catch (CompletionException e) {
            return e.getCause();
        }
        throw new AssertionError("doveva fallire");
    }

    @Test
    void unaQueryRestituisceLeRigheAPagine(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("a.db"), true, false, Environment.DEV), null)) {
            s.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, nome TEXT, dato BLOB)", ExecutionOptions.DEFAULT).join();
            for (int i = 0; i < 5; i++) {
                s.execute("INSERT INTO t (nome) VALUES ('n" + i + "')", ExecutionOptions.DEFAULT).join();
            }
            var first = (ExecutionResult.Rows) s.execute("SELECT id, nome, dato FROM t ORDER BY id",
                    new ExecutionOptions(2, 2, false)).join();
            assertEquals(List.of("id", "nome", "dato"), first.columns().stream().map(c -> c.label()).toList());
            assertEquals(2, first.rows().size());
            assertTrue(first.hasMore());
            assertEquals(null, first.rows().getFirst().get(2), "NULL resta null");
            var second = s.fetchMore(2).join();
            var third = s.fetchMore(2).join();
            assertEquals(2, second.rows().size());
            assertEquals(1, third.rows().size());
            assertFalse(third.hasMore());
        }
    }

    @Test
    void conCommitManualeIlRollbackAnnullaLeModifiche(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("b.db");
        try (var s = factory(dir).open(sqlite(file, true, false, Environment.DEV), null)) {
            s.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT).join();
        }
        try (var s = factory(dir).open(sqlite(file, false, false, Environment.DEV), null)) {
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).join();
            assertTrue(s.transactionPending());
            s.rollback().join();
            assertFalse(s.transactionPending());
            s.execute("INSERT INTO t VALUES (2)", ExecutionOptions.DEFAULT).join();
            s.commit().join();
            var rows = (ExecutionResult.Rows) s.execute("SELECT id FROM t", ExecutionOptions.DEFAULT).join();
            assertEquals(List.of(List.<Object>of(2)), rows.rows());
        }
    }

    @Test
    void unaConnessioneInSolaLetturaRifiutaLeModifiche(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("c.db");
        try (var s = factory(dir).open(sqlite(file, true, false, Environment.DEV), null)) {
            s.execute("CREATE TABLE y (a int)", ExecutionOptions.DEFAULT).join();
        }
        try (var s = factory(dir).open(sqlite(file, true, true, Environment.DEV), null)) {
            assertInstanceOf(ExecutionResult.Rows.class, s.execute("SELECT * FROM y", ExecutionOptions.DEFAULT).join());
            Throwable e = failure(() -> s.execute("CREATE TABLE x (a int)", ExecutionOptions.DEFAULT).join());
            assertInstanceOf(DatabaseException.class, e);
            assertTrue(e.getMessage().contains("sola lettura"));
        }
    }

    @Test
    void unDropChiedeConfermaEPoiParte(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("d.db"), true, false, Environment.DEV), null)) {
            s.execute("CREATE TABLE x (a int)", ExecutionOptions.DEFAULT).join();
            Throwable e = failure(() -> s.execute("DROP TABLE x", ExecutionOptions.DEFAULT).join());
            assertInstanceOf(ConfirmationRequiredException.class, e);
            s.execute("DROP TABLE x", ExecutionOptions.DEFAULT.confirm()).join();
        }
    }

    /** L'istruzione da sola non dice dove finisce: chi conferma legge connessione, ambiente e database. */
    @Test
    void laConfermaDistruttivaDiceConnessioneEDatabase(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("destinazione.db");
        try (var s = factory(dir).open(sqlite(file, true, false, Environment.PROD), null)) {
            Throwable e = failure(() -> s.execute("DROP TABLE x", ExecutionOptions.DEFAULT).join());
            assertTrue(e.getMessage().startsWith("Connessione «prova» (PROD), database «" + file + "»."),
                    e.getMessage());
        }
    }

    @Test
    void conUnUrlScrittoAManoIlDatabaseLoDiceIlDriver(@TempDir Path dir) throws Exception {
        var p = new ConnectionProfile("t", "prova", "h2", "", 0, "", "", "jdbc:h2:mem:negozio", Map.of(),
                Environment.DEV, "", false, true, false);
        try (var s = factory(dir).open(p, null)) {
            s.execute("SELECT 1", ExecutionOptions.DEFAULT).join();
            assertEquals("NEGOZIO", s.databaseName());
        }
    }

    @Test
    void inProduzioneOgniModificaChiedeConferma(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("e.db"), true, false, Environment.PROD), null)) {
            Throwable e = failure(() -> s.execute("CREATE TABLE x (a int)", ExecutionOptions.DEFAULT).join());
            assertInstanceOf(ConfirmationRequiredException.class, e);
            assertInstanceOf(ExecutionResult.Rows.class, s.execute("SELECT 1", ExecutionOptions.DEFAULT).join());
        }
    }

    @Test
    void unErroreSqlArrivaComeDatabaseException(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("f.db"), true, false, Environment.DEV), null)) {
            Throwable e = failure(() -> s.execute("SELECT * FROM non_esiste", ExecutionOptions.DEFAULT).join());
            assertInstanceOf(DatabaseException.class, e);
            assertTrue(e.getMessage().contains("non_esiste"));
        }
    }

    @Test
    void ilNavigatorMostraTabelleColonneEIndici(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("g.db"), true, false, Environment.DEV), null)) {
            s.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT NOT NULL)", ExecutionOptions.DEFAULT).join();
            s.execute("CREATE INDEX clienti_nome ON clienti(nome)", ExecutionOptions.DEFAULT).join();
            s.execute("CREATE VIEW v AS SELECT nome FROM clienti", ExecutionOptions.DEFAULT).join();
            var md = s.metadata();
            List<MetaNode> roots = md.roots().join();
            MetaNode tables = roots.stream().filter(n -> n.folderOf() == MetaKind.TABLE).findFirst().orElseThrow();
            MetaNode clienti = md.children(tables).join().stream().filter(n -> n.name().equals("clienti"))
                    .findFirst().orElseThrow();
            List<MetaNode> folders = md.children(clienti).join();
            List<String> columns = md.children(folders.get(0)).join().stream().map(MetaNode::name).toList();
            assertEquals(List.of("id", "nome"), columns);
            List<String> indexes = md.children(folders.get(3)).join().stream().map(MetaNode::name).toList();
            assertTrue(indexes.contains("clienti_nome"));
            MetaNode views = roots.stream().filter(n -> n.folderOf() == MetaKind.VIEW).findFirst().orElseThrow();
            assertEquals(List.of("v"), md.children(views).join().stream().map(MetaNode::name).toList());
        }
    }
}
