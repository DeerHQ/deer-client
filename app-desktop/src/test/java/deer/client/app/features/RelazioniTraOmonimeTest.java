package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnDef;
import deer.client.db.ExecutionResult;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Una relazione disegnata fra due tabelle di uno schema, quando nello schema corrente della sessione
 * c'è una tabella con lo stesso nome del padre: il vincolo va sul padre scelto nel diagramma.
 */
class RelazioniTraOmonimeTest {
    static final String SCHEMA = "dcrelazioni_vendite";
    private static final String S = "\"" + SCHEMA + "\".";
    static final String USERS = "dcrelazioni_utenti";
    static final String PRODUCTS = "dcrelazioni_prodotti";
    static final String REQUESTS = "dcrelazioni_richieste";
    static final String LINES = "dcrelazioni_righe";

    @Test
    void laRelazioneVaSulPadreSceltoENonSullOmonima(@TempDir Path dir) throws Exception {
        var p = new ConnectionProfile("h2", "prova", "h2", "", 0, dir.resolve("omonime").toString(), "", "", Map.of(),
                Environment.DEV, "", false, true, false);
        try (DatabaseSession s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir)).open(p, null)) {
            prepare(s);
            relate(s);
            checkParents(s);
        }
    }

    /** Senza schema una chiave esterna punta allo schema della sua tabella, qualunque sia quello corrente. */
    @Test
    void senzaSchemaLaChiaveEsternaPuntaAlloSchemaDellaTabella() throws Exception {
        MetaNode child = new MetaNode(MetaKind.TABLE, "richieste", null, "vendite", null, null, "", false);
        ForeignKeyDef key = new ForeignKeyDef("fk", List.of("utenti_id"), null, "utenti", List.of("id"), "NO ACTION",
                "NO ACTION");
        for (String id : List.of("postgresql", "sqlserver", "oracle", "h2")) {
            String sql = PluginRegistry.load().byId(id).orElseThrow().addForeignKeySql(child, key);
            assertTrue(sql.contains("REFERENCES \"vendite\".\"utenti\"") || sql.contains(
                    "REFERENCES [vendite].[utenti]"), id + ": " + sql);
        }
        // In MySQL il riferimento senza database è già quello della tabella; SQLite non ammette il nome del file.
        String mysql = PluginRegistry.load().byId("mysql").orElseThrow().addForeignKeySql(new MetaNode(MetaKind.TABLE,
                "richieste", "vendite", null, null, null, "", false), key);
        assertTrue(mysql.contains("REFERENCES `utenti`"), mysql);
        var table = new deer.client.db.TableInfo(new MetaNode(MetaKind.TABLE, "richieste", null, "main", null, null,
                "", false), List.of(new ColumnDef("utenti_id", "INTEGER", java.sql.Types.INTEGER, 0, 0, true, null,
                        false, null, 1)), List.of(), List.of(key), List.<IndexDef>of(), "");
        String sqlite = PluginRegistry.load().byId("sqlite").orElseThrow().createTableSql(table);
        assertTrue(sqlite.contains("REFERENCES \"utenti\""), sqlite);
    }

    // ------------------------------------------------------------ lo scenario, anche su un server vero

    /** Padri omonimi nello schema del diagramma e in quello corrente, con righe diverse. */
    static void prepare(DatabaseSession s) {
        run(s, "CREATE SCHEMA \"" + SCHEMA + "\"");
        for (String schema : List.of(S, "")) {
            run(s, "CREATE TABLE " + schema + q(USERS) + " (\"id\" int PRIMARY KEY)");
            run(s, "CREATE TABLE " + schema + q(PRODUCTS)
                    + " (\"marca\" int, \"codice\" int, PRIMARY KEY (\"marca\", \"codice\"))");
            run(s, "INSERT INTO " + schema + q(USERS) + " VALUES (1)");
            run(s, "INSERT INTO " + schema + q(PRODUCTS) + " VALUES (5, 6)");
        }
        run(s, "INSERT INTO " + S + q(USERS) + " VALUES (2)");
        run(s, "INSERT INTO " + q(USERS) + " VALUES (3)");
        run(s, "CREATE TABLE " + S + q(REQUESTS) + " (\"id\" int PRIMARY KEY, \"utenti_id\" int)");
        run(s, "INSERT INTO " + S + q(REQUESTS) + " VALUES (7, 1)");
    }

    /** Come nel diagramma: una relazione su una tabella che c'è e una, composta, su una tabella nuova. */
    static void relate(DatabaseSession s) throws Exception {
        ErChangeSet changes = new ErChangeSet(s.metadata().schemaModel(null, SCHEMA).join());
        changes.addRelation(key(REQUESTS), List.of("utenti_id"), key(USERS), List.of("id"), "fk_richieste_utenti",
                "CASCADE");
        String lines = changes.addTable(new TableSpec(new TableRef(null, SCHEMA, LINES), List.of(
                new ColumnSpec(null, "id", "INTEGER", 0, 0, true, "", true, false, "")), List.of(), List.of(), ""));
        List<String> product = List.of("marca", "codice");
        changes.addRelation(lines, product, key(PRODUCTS), product, "fk_righe_prodotti", "CASCADE");
        List<String> ddl = changes.statements(new PluginDdlDialect(s.plugin()));
        assertEquals(2, ddl.stream().filter(sql -> sql.contains("REFERENCES " + S)).count(), String.join("\n", ddl));
        ddl.forEach(sql -> run(s, sql));
        run(s, "INSERT INTO " + S + q(LINES) + " VALUES (70, 5, 6)");
    }

    /** I controlli: gli inserimenti, e le cancellazioni nella tabella omonima. */
    static void checkParents(DatabaseSession s) {
        run(s, "INSERT INTO " + S + q(REQUESTS) + " VALUES (8, 2)");
        assertThrows(CompletionException.class, () -> run(s, "INSERT INTO " + S + q(REQUESTS) + " VALUES (9, 3)"));
        run(s, "DELETE FROM " + q(USERS) + " WHERE \"id\" = 1");
        run(s, "DELETE FROM " + q(PRODUCTS));
        assertEquals("2", count(s, S + q(REQUESTS)), "la tabella omonima ha cancellato una richiesta");
        assertEquals("1", count(s, S + q(LINES)), "la tabella omonima ha cancellato una riga");
        run(s, "DELETE FROM " + S + q(USERS) + " WHERE \"id\" = 1");
        run(s, "DELETE FROM " + S + q(PRODUCTS));
        assertEquals("1", count(s, S + q(REQUESTS)), "il padre giusto non cancella a cascata");
        assertEquals("0", count(s, S + q(LINES)), "il padre composto giusto non cancella a cascata");
    }

    private static String key(String table) {
        return ErChangeSet.key(new TableRef(null, SCHEMA, table));
    }

    private static String q(String name) {
        return "\"" + name + "\"";
    }

    private static String count(DatabaseSession s, String table) {
        return ((ExecutionResult.Rows) run(s, "SELECT COUNT(*) FROM " + table)).rows().getFirst().getFirst()
                .toString();
    }

    static ExecutionResult run(DatabaseSession s, String sql) {
        return s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}
