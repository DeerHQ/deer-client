package deer.client.driver.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TriggerDef;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Trigger, riferimenti e istruzioni del navigator su H2. */
class H2OggettiTest {
    private static DatabaseSession open(Path dir) throws Exception {
        var profile = new ConnectionProfile("id-o", "prova", "h2", "", 0, dir.resolve("o.mv.db").toString(), "sa",
                "", Map.of(), Environment.DEV, "", false, true, false);
        var s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
        for (String sql : List.of("CREATE TABLE CLIENTI (ID INTEGER PRIMARY KEY, NOME VARCHAR(50))",
                "CREATE TABLE ORDINI (ID INTEGER PRIMARY KEY, CLIENTE_ID INTEGER REFERENCES CLIENTI(ID))",
                "CREATE VIEW TUTTI AS SELECT * FROM CLIENTI",
                "CREATE TRIGGER CLIENTI_T BEFORE INSERT ON CLIENTI FOR EACH ROW AS $$org.h2.api.Trigger create() { "
                        + "return new org.h2.api.Trigger() { public void fire(java.sql.Connection c, Object[] a, "
                        + "Object[] b) { } }; } $$")) {
            s.execute(sql, ExecutionOptions.DEFAULT).join();
        }
        return s;
    }

    private static MetaNode node(MetaKind kind, String name) {
        return new MetaNode(kind, name, null, "PUBLIC", null, null, "", false);
    }

    @Test
    void iTriggerLeDipendenzeEIRiferimentiSiLeggono(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            var md = s.metadata();
            List<TriggerDef> triggers = md.triggers(node(MetaKind.TABLE, "CLIENTI")).join();
            assertEquals(1, triggers.size());
            assertEquals("CLIENTI_T", triggers.getFirst().name());
            assertEquals("BEFORE", triggers.getFirst().timing());
            assertEquals("INSERT", triggers.getFirst().event());
            assertEquals(List.of("ORDINI"), md.references(node(MetaKind.TABLE, "CLIENTI")).join().stream()
                    .map(r -> r.table()).toList());
            // H2 non ha INFORMATION_SCHEMA.VIEW_TABLE_USAGE: niente dipendenze, senza errori.
            assertEquals(List.of(), md.dependencies(node(MetaKind.TABLE, "CLIENTI")).join());
        }
    }

    /** Due nomi che cambiano solo per le maiuscole sono due trigger. */
    @Test
    void ilSorgenteDiUnTriggerNonHaQuelloConLeMaiuscoleDiverse(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            s.execute("CREATE TRIGGER \"clienti_t\" BEFORE UPDATE ON CLIENTI FOR EACH ROW AS "
                    + "$$org.h2.api.Trigger create() { return new org.h2.api.Trigger() { public void "
                    + "fire(java.sql.Connection c, Object[] a, Object[] b) { } }; } $$",
                    ExecutionOptions.DEFAULT).join();
            String lower = s.metadata().source(node(MetaKind.TRIGGER, "clienti_t")).join();
            assertTrue(lower.contains("\"clienti_t\" BEFORE UPDATE"), lower);
            assertFalse(lower.contains("CLIENTI_T"), lower);
            String upper = s.metadata().source(node(MetaKind.TRIGGER, "CLIENTI_T")).join();
            assertTrue(upper.contains("\"CLIENTI_T\" BEFORE INSERT"), upper);
            assertFalse(upper.contains("clienti_t"), upper);
        }
    }

    @Test
    void creaRinominaUpsertEEliminaGiranoSuH2(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            DatabasePlugin p = s.plugin();
            ExecutionOptions ok = ExecutionOptions.DEFAULT.confirm();
            for (String sql : List.of(p.createSchemaSql("VENDITE"), p.createSequenceSql("VENDITE", "NUMERI", 10, 2),
                    p.createViewSql("PUBLIC", "PICCOLI", "SELECT ID FROM CLIENTI WHERE ID < 10"),
                    p.mergeSql(node(MetaKind.TABLE, "CLIENTI"), List.of("ID", "NOME"), List.of("ID"),
                            List.of("1", "'Ada'")),
                    p.mergeSql(node(MetaKind.TABLE, "CLIENTI"), List.of("ID", "NOME"), List.of("ID"),
                            List.of("1", "'Ada L.'")),
                    p.renameSql(node(MetaKind.VIEW, "PICCOLI"), "MINIMI"),
                    p.truncateSql(node(MetaKind.TABLE, "ORDINI")),
                    p.dropSql(node(MetaKind.TABLE, "ORDINI"), true))) {
                s.execute(DatabasePlugin.stripTerminator(sql), ok).join();
            }
            var r = (deer.client.db.ExecutionResult.Rows) s.execute("SELECT NOME FROM CLIENTI WHERE ID = 1",
                    ExecutionOptions.DEFAULT).join();
            assertEquals("Ada L.", r.rows().getFirst().getFirst());
            String sql = p.replaceSourceSql(node(MetaKind.VIEW, "MINIMI"), "CREATE VIEW PUBLIC.MINIMI AS SELECT 1 X");
            assertEquals("CREATE OR REPLACE VIEW PUBLIC.MINIMI AS SELECT 1 X", sql);
            s.execute(sql, ok).join();
        }
    }

    @Test
    void ilCommentoScrittoDallAssistenteSiSalvaSullaTabella(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            DatabasePlugin plugin = s.plugin();
            MetaNode clienti = node(MetaKind.TABLE, "CLIENTI");
            String sql = plugin.commentSql(clienti, "I clienti dell'anagrafica").orElseThrow();
            s.execute(sql, ExecutionOptions.DEFAULT).join();
            assertEquals("I clienti dell'anagrafica", s.metadata().tableInfo(clienti).join().comment());
            assertEquals(java.util.Optional.empty(), plugin.commentSql(node(MetaKind.SEQUENCE, "S"), "x"));
        }
    }
}
