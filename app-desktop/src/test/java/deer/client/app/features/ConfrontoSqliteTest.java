package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.features.SchemaComparison.Options;
import deer.client.app.features.SchemaComparison.Result;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La migrazione tra due file SQLite: dopo lo script le tabelle sono uguali a quelle di partenza. */
class ConfrontoSqliteTest {
    private static final SchemaRef MAIN = new SchemaRef(null, null);

    @TempDir
    private Path dir;

    /** Una chiave primaria di SQLite accetta {@code NULL} se {@code NOT NULL} non è scritto. */
    @Test
    void laChiavePrimariaRestaFacoltativaSeLoEraNellaSorgente() throws Exception {
        try (DatabaseSession source = open("sorgente"); DatabaseSession target = open("destinazione")) {
            run(source, "CREATE TABLE sedi(id INTEGER PRIMARY KEY, citta TEXT)");
            run(source, "CREATE TABLE reparti(codice TEXT PRIMARY KEY, valore TEXT)");
            run(source, "CREATE TABLE mappa(a TEXT, b INTEGER, PRIMARY KEY(a,b))");
            run(source, "CREATE TABLE ruoli(codice TEXT NOT NULL PRIMARY KEY)");

            List<String> script = migrate(source, target);

            assertFalse(script.toString().contains("\"b\" INTEGER NOT NULL"), script.toString());
            assertTrue(script.toString().contains("\"codice\" TEXT NOT NULL"), script.toString());
            assertEquals(List.of(), compare(source, target).differences());
            run(target, "INSERT INTO reparti VALUES (NULL,'A')");
            run(target, "INSERT INTO mappa VALUES ('x',NULL)");
        }
    }

    @Test
    void ilDropNonCancellaLeRigheDelleTabelleCheRestano() throws Exception {
        try (DatabaseSession source = open("origine"); DatabaseSession target = open("destino")) {
            run(source, "CREATE TABLE ordini(id INTEGER PRIMARY KEY, cliente INTEGER)");
            run(target, "PRAGMA foreign_keys=ON");
            run(target, "CREATE TABLE paesi(id INTEGER PRIMARY KEY)");
            run(target, "CREATE TABLE clienti(id INTEGER PRIMARY KEY, paese INTEGER REFERENCES paesi ON DELETE CASCADE)");
            run(target, "CREATE TABLE ordini(id INTEGER PRIMARY KEY, cliente INTEGER REFERENCES clienti ON DELETE CASCADE)");
            run(target, "CREATE TABLE archivio(id INTEGER PRIMARY KEY)");
            run(target, "INSERT INTO paesi VALUES (2)");
            run(target, "INSERT INTO clienti VALUES (1, 2)");
            run(target, "INSERT INTO ordini VALUES (7, 1)");

            String script = DdlScript.join(SchemaComparison.migration(compare(source, target),
                    new PluginDdlDialect(target.plugin()), null, null, null, true));
            new SqlScriptSplitter(SqlFlavor.SQLITE).split(script).forEach(s -> run(target, s.text()));
            var ordini = (ExecutionResult.Rows) target.execute("SELECT id || ':' || cliente FROM ordini",
                    ExecutionOptions.DEFAULT).join();
            assertEquals(List.of(List.of("7:1")), ordini.rows(), script);
            assertTrue(script.contains("-- DROP TABLE \"clienti\";") && script.contains("-- DROP TABLE \"paesi\";"), script);
            assertTrue(script.lines().anyMatch(s -> s.startsWith("--") && s.contains("ON DELETE CASCADE")), script);
            assertTrue(script.lines().anyMatch(s -> s.equals("DROP TABLE \"archivio\";")), script);
        }
    }

    private static List<String> migrate(DatabaseSession source, DatabaseSession target) throws Exception {
        List<String> script = SchemaComparison.migration(compare(source, target),
                new PluginDdlDialect(target.plugin()), null, null, null, false);
        script.forEach(sql -> run(target, sql));
        return script;
    }

    private static Result compare(DatabaseSession source, DatabaseSession target) throws Exception {
        return SchemaComparison.compare(SchemaCompareView.tables(source.metadata(), MAIN, true).join(),
                SchemaCompareView.tables(target.metadata(), MAIN, true).join(), Options.DEFAULT);
    }

    private DatabaseSession open(String name) throws Exception {
        ConnectionProfile profile = new ConnectionProfile(name, name, "sqlite", "", 0,
                dir.resolve(name + ".db").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false, null);
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}
