package deer.client.driver.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.BoundStatement;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.engine.RowChange;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Una riga nuova della griglia su SQLite: la chiave la dà il database. */
class SqliteRigaNuovaTest {
    @TempDir
    Path dir;

    private static List<String> filled(DatabaseSession s, String table) throws Exception {
        TableInfo info = info(s, table);
        DataEditor editor = new DataEditor(new SqlitePlugin(), info);
        return info.columns().stream().filter(editor::filledByDatabase).map(c -> c.name()).toList();
    }

    private static TableInfo info(DatabaseSession s, String table) throws Exception {
        return s.metadata().tableInfo(new MetaNode(MetaKind.TABLE, table, null, null, null, null, "", false)).join();
    }

    @Test
    void laChiaveInteraELeColonneCalcolateLeDaIlDatabase() throws Exception {
        ConnectionProfile profile = new ConnectionProfile("t", "prova", "sqlite", "", 0,
                dir.resolve("righe.db").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
        try (DatabaseSession s = new ConnectionFactory(PluginRegistry.load(),
                new DriverLibrary(dir.resolve("drivers"))).open(profile, null)) {
            for (String sql : List.of("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT NOT NULL, "
                    + "citta TEXT DEFAULT 'Roma', lungo INTEGER AS (length(nome)) STORED)",
                    "CREATE TABLE contata (id INTEGER PRIMARY KEY AUTOINCREMENT, v TEXT)",
                    "CREATE TABLE intera (id INT PRIMARY KEY, v TEXT)",
                    "CREATE TABLE doppia (a INTEGER, b INTEGER, PRIMARY KEY (a, b))")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            assertEquals(List.of("id", "lungo"), filled(s, "clienti"));
            assertEquals(List.of("id"), filled(s, "contata"));
            assertEquals(List.of(), filled(s, "intera"), "con INT SQLite non assegna il valore");
            assertEquals(List.of(), filled(s, "doppia"));
            assertTrue(info(s, "clienti").column("lungo").orElseThrow().generated());
            assertFalse(info(s, "clienti").column("id").orElseThrow().generated());

            DataEditor editor = new DataEditor(s.plugin(), info(s, "clienti"));
            List<BoundStatement> inserts = editor.statements(List.of(
                    new RowChange.Insert(Map.of("id", DataEditor.DEFAULT_MARKER, "nome", "Ada", "citta",
                            DataEditor.DEFAULT_MARKER, "lungo", DataEditor.DEFAULT_MARKER)),
                    new RowChange.Insert(Map.of("id", "7", "nome", "Alan", "citta", "Londra"))));
            assertEquals("INSERT INTO \"clienti\" (\"nome\") VALUES (?)", inserts.getFirst().sql());
            assertEquals(2, s.apply(inserts, ExecutionOptions.DEFAULT).join());
            List<BoundStatement> alone = new DataEditor(s.plugin(), info(s, "contata")).statements(List.of(
                    new RowChange.Insert(Map.of("id", DataEditor.DEFAULT_MARKER))));
            assertEquals(1, s.apply(alone, ExecutionOptions.DEFAULT).join());
            var rows = (ExecutionResult.Rows) s.execute("SELECT id || nome || citta || lungo FROM clienti ORDER BY id",
                    ExecutionOptions.DEFAULT).join();
            assertEquals(List.of(List.of("1AdaRoma3"), List.of("7AlanLondra4")), rows.rows());
        }
    }

    @Test
    void soloUnaChiaveCheValeComeRowidSiCompilaDaSola() throws Exception {
        ConnectionProfile profile = new ConnectionProfile("t", "prova", "sqlite", "", 0,
                dir.resolve("chiavi.db").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false, null);
        try (DatabaseSession s = new ConnectionFactory(PluginRegistry.load(),
                new DriverLibrary(dir.resolve("drivers"))).open(profile, null)) {
            for (String ddl : List.of(
                    "CREATE TABLE senza_rowid (id INTEGER PRIMARY KEY, nome TEXT) WITHOUT ROWID",
                    "CREATE TABLE discendente (id INTEGER PRIMARY KEY DESC, nome TEXT)",
                    "CREATE TABLE normale (id INTEGER PRIMARY KEY UNIQUE, nome TEXT)",
                    "CREATE TABLE vincolo (id INTEGER, nome TEXT, PRIMARY KEY (id DESC))")) {
                s.execute(ddl, ExecutionOptions.DEFAULT).join();
            }
            for (String table : List.of("senza_rowid", "discendente")) {
                assertEquals(List.of(), filled(s, table), table);
                var editor = new DataEditor(s.plugin(), info(s, table));
                var inserts = editor.statements(List.of(new RowChange.Insert(Map.of("id", "42", "nome", "Ada"))));
                assertEquals(1, s.apply(inserts, ExecutionOptions.DEFAULT).join());
                var rows = (ExecutionResult.Rows) s.execute("SELECT id || ':' || typeof(id) FROM " + table,
                        ExecutionOptions.DEFAULT).join();
                assertEquals(List.of(List.of("42:integer")), rows.rows());
            }
            assertEquals(List.of("id"), filled(s, "normale"));
            assertEquals(List.of("id"), filled(s, "vincolo"));
        }
    }
}
