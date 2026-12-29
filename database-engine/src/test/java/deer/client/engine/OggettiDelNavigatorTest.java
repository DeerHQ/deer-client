package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ReferenceDef;
import deer.client.db.TriggerDef;
import deer.client.drivers.DriverLibrary;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le letture e le istruzioni dell'editor degli oggetti e delle azioni del
 * navigator: SQL predefinito dello standard e prove su SQLite.
 */
class OggettiDelNavigatorTest {

    /** Un plugin che usa solo i metodi predefiniti. */
    private static final DatabasePlugin STANDARD = new DatabasePlugin() {
        @Override
        public String id() {
            return "standard";
        }

        @Override
        public String displayName() {
            return "Standard";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return false;
        }

        @Override
        public SqlFlavor flavor() {
            return SqlFlavor.STANDARD;
        }

        @Override
        public DriverSource driverSource() {
            return new DriverSource.Bundled("x.Driver");
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "jdbc:x";
        }
    };

    private static MetaNode node(MetaKind kind, String schema, String name) {
        return new MetaNode(kind, name, null, schema, null, null, "", false);
    }

    private static DatabaseSession open(Path dir) throws Exception {
        var profile = new ConnectionProfile("t", "prova", "sqlite", "", 0, dir.resolve("o.db").toString(), "", "",
                Map.of(), Environment.DEV, "", false, true, false);
        var s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
        for (String sql : List.of(
                "CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT NOT NULL)",
                "CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti(id) "
                        + "ON DELETE CASCADE, importo REAL)",
                "CREATE TABLE note (id INTEGER PRIMARY KEY, cliente INTEGER, CONSTRAINT note_cliente "
                        + "FOREIGN KEY (cliente) REFERENCES clienti(id))",
                "CREATE VIEW grandi AS SELECT * FROM ordini WHERE importo > 100",
                "CREATE TRIGGER clienti_log AFTER INSERT ON clienti BEGIN SELECT 1; END",
                "INSERT INTO clienti (id, nome) VALUES (1, 'Ada'), (2, 'Bruno')")) {
            s.execute(sql, ExecutionOptions.DEFAULT).join();
        }
        return s;
    }

    @Test
    void ilDropPredefinitoUsaIlTipoEIlCascadeSeRichiesto() {
        assertEquals("DROP TABLE \"s\".\"t\" CASCADE;", STANDARD.dropSql(node(MetaKind.TABLE, "s", "t"), true));
        assertEquals("DROP VIEW \"s\".\"v\";", STANDARD.dropSql(node(MetaKind.VIEW, "s", "v"), false));
        assertEquals("DROP SCHEMA \"s\" CASCADE;", STANDARD.dropSql(node(MetaKind.SCHEMA, "s", "s"), true));
        assertEquals("DROP INDEX \"s\".\"i\";", STANDARD.dropSql(new MetaNode(MetaKind.INDEX, "i", null, "s", "t",
                null, "", true), false));
        assertTrue(STANDARD.dropSql(node(MetaKind.COLUMN, "s", "c"), false).startsWith("--"));
    }

    @Test
    void rinominaSvuotaECreaNelloStandard() {
        assertEquals("ALTER TABLE \"s\".\"t\" RENAME TO \"u\";", STANDARD.renameSql(node(MetaKind.TABLE, "s", "t"),
                "u"));
        assertEquals("ALTER TABLE \"s\".\"t\" RENAME COLUMN \"a\" TO \"b\";", STANDARD.renameSql(
                new MetaNode(MetaKind.COLUMN, "a", null, "s", "t", null, "", true), "b"));
        assertTrue(STANDARD.renameSql(node(MetaKind.PROCEDURE, "s", "p"), "q").startsWith("--"));
        assertEquals("TRUNCATE TABLE \"s\".\"t\";", STANDARD.truncateSql(node(MetaKind.TABLE, "s", "t")));
        assertEquals("CREATE SCHEMA \"vendite\";", STANDARD.createSchemaSql("vendite"));
        assertEquals("CREATE VIEW \"s\".\"v\" AS\nSELECT 1;", STANDARD.createViewSql("s", "v", "SELECT 1;"));
        assertEquals("CREATE SEQUENCE \"q\" START WITH 10 INCREMENT BY 5;", STANDARD.createSequenceSql(null, "q",
                10, 5));
    }

    @Test
    void ilMergeStandardAggiornaLeColonneFuoriDallaChiave() {
        String sql = STANDARD.mergeSql(node(MetaKind.TABLE, null, "t"), List.of("id", "nome"), List.of("id"),
                List.of(":id", ":nome"));
        assertEquals("""
                MERGE INTO "t" AS t
                USING (VALUES (:id, :nome)) AS s ("id", "nome")
                ON t."id" = s."id"
                WHEN MATCHED THEN UPDATE SET "nome" = s."nome"
                WHEN NOT MATCHED THEN INSERT ("id", "nome")
                  VALUES (s."id", s."nome");""", sql);
        assertEquals("""
                INSERT INTO "t" ("id", "nome")
                VALUES (1, 'x')
                ON CONFLICT ("id") DO UPDATE SET "nome" = EXCLUDED."nome";""",
                STANDARD.onConflictUpsertSql(node(MetaKind.TABLE, null, "t"), List.of("id", "nome"), List.of("id"),
                        List.of("1", "'x'")));
    }

    @Test
    void ilSorgenteSalvatoDiventaCreateOrReplace() {
        MetaNode view = node(MetaKind.VIEW, "s", "v");
        assertEquals("CREATE OR REPLACE VIEW v AS SELECT 1", STANDARD.replaceSourceSql(view,
                "create VIEW v AS SELECT 1"));
        assertEquals("-- nota\nCREATE OR REPLACE VIEW v AS SELECT 1", STANDARD.replaceSourceSql(view,
                "-- nota\nCREATE VIEW v AS SELECT 1"));
        assertEquals("CREATE OR REPLACE FUNCTION f() ...", STANDARD.replaceSourceSql(node(MetaKind.FUNCTION, "s",
                "f"), "CREATE OR REPLACE FUNCTION f() ..."));
        assertEquals("CREATE OR ALTER VIEW v AS SELECT 1", DatabasePlugin.orReplace("CREATE VIEW v AS SELECT 1",
                "CREATE OR ALTER"));
    }

    @Test
    void iRiferimentiDiconoChiPuntaAllaTabella(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            List<ReferenceDef> refs = s.metadata().references(node(MetaKind.TABLE, null, "clienti")).join();
            assertEquals(List.of("note", "ordini"), refs.stream().map(ReferenceDef::table).toList());
            ReferenceDef ordini = refs.get(1);
            assertEquals(List.of("cliente_id"), ordini.key().columns());
            assertEquals(List.of("id"), ordini.key().refColumns());
            assertEquals("clienti", ordini.key().refTable());
            assertEquals("CASCADE", ordini.key().onDelete());
            assertEquals(List.of(), s.metadata().references(node(MetaKind.TABLE, null, "ordini")).join());
        }
    }

    @Test
    void iTriggerDiSqliteHannoIlTesto(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            List<TriggerDef> triggers = s.metadata().triggers(node(MetaKind.TABLE, null, "clienti")).join();
            assertEquals(1, triggers.size());
            assertEquals("clienti_log", triggers.getFirst().name());
            assertTrue(triggers.getFirst().source().startsWith("CREATE TRIGGER clienti_log"));
            assertEquals(List.of(), s.metadata().triggers(node(MetaKind.TABLE, null, "ordini")).join());
            // Senza query delle dipendenze né dello spazio le liste sono vuote, non errori.
            assertEquals(List.of(), s.metadata().dependencies(node(MetaKind.TABLE, null, "clienti")).join());
            assertTrue(s.metadata().tableSize(node(MetaKind.TABLE, null, "clienti")).join().isEmpty());
            s.metadata().grants(node(MetaKind.TABLE, null, "clienti")).join();
        }
    }

    @Test
    void ilSorgenteDiUnaVistaSiSostituisceInSqlite(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            MetaNode grandi = node(MetaKind.VIEW, null, "grandi");
            String source = s.metadata().source(grandi).join();
            assertTrue(source.startsWith("CREATE VIEW grandi AS"), source);
            String sql = s.plugin().replaceSourceSql(grandi, "CREATE VIEW grandi AS SELECT * FROM ordini "
                    + "WHERE importo > 500;");
            assertEquals("DROP VIEW IF EXISTS \"grandi\";\nCREATE VIEW grandi AS SELECT * FROM ordini "
                    + "WHERE importo > 500;", sql);
            for (String st : sql.split(";\n")) {
                s.execute(st, ExecutionOptions.DEFAULT.confirm()).join();
            }
            assertTrue(s.metadata().source(grandi).join().contains("500"));
        }
    }

    @Test
    void laVistaSegueLaRinominaNonConfermataAncheInAnteprima(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            MetaNode view = node(MetaKind.VIEW, null, "grandi");
            var options = ExecutionOptions.DEFAULT.confirm();
            var original = s.sourceDefinition(view).join();
            s.setAutoCommit(false).join();
            s.execute("ALTER TABLE ordini RENAME TO acquisti", options).join();
            var preview = s.sourceDefinition(view).join();
            assertTrue(preview.text().contains("acquisti"));
            var swap = s.plugin().sourceSwap(view, preview.text().replace("100", "500"), preview).orElseThrow();
            StatementRun.replace(swap, options).start(CompletableFuture.completedFuture(s)).join();
            assertTrue(s.sourceDefinition(view).join().text().contains("500"));
            assertTrue(s.transactionPending());
            s.rollback().join();
            assertEquals(original, s.sourceDefinition(view).join());
        }
    }

    @Test
    void salvareUnaVistaSqliteConservaITriggerEVerificaLAnteprima(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            MetaNode view = node(MetaKind.VIEW, null, "grandi");
            var options = ExecutionOptions.DEFAULT.confirm();
            s.execute("CREATE TRIGGER aggiungi INSTEAD OF INSERT ON grandi BEGIN "
                    + "INSERT INTO ordini VALUES (NEW.id, NEW.cliente_id, NEW.importo); END", options).join();
            String source = "CREATE VIEW grandi AS SELECT * FROM ordini WHERE importo > 500;";
            var definition = s.metadata().definition(view).join();
            var swap = s.plugin().sourceSwap(view, source, definition).orElseThrow();
            assertTrue(swap.script().contains("CREATE TRIGGER aggiungi"));
            assertEquals(3, StatementRun.replace(swap, options).start(CompletableFuture.completedFuture(s)).join());
            assertEquals(definition.complete(), s.metadata().definition(view).join().complete());
            s.execute("INSERT INTO grandi VALUES (1, 1, 600)", options).join();
            assertTrue(s.metadata().source(view).join().contains("500"));

            var stale = s.plugin().sourceSwap(view, source.replace("500", "900"),
                    s.metadata().definition(view).join()).orElseThrow();
            s.execute("CREATE TRIGGER togli INSTEAD OF DELETE ON grandi BEGIN "
                    + "DELETE FROM ordini WHERE id = OLD.id; END", options).join();
            assertThrows(CompletionException.class,
                    () -> StatementRun.replace(stale, options).start(CompletableFuture.completedFuture(s)).join());
            assertEquals(2, s.metadata().definition(view).join().complete().size());
            assertTrue(s.metadata().source(view).join().contains("500"));
        }
    }

    @Test
    void rinominaSvuotaUpsertEEliminaGiranoSuSqlite(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            DatabasePlugin p = s.plugin();
            MetaNode clienti = node(MetaKind.TABLE, null, "clienti");
            s.execute(DatabasePlugin.stripTerminator(p.mergeSql(clienti, List.of("id", "nome"), List.of("id"),
                    List.of("1", "'Ada Lovelace'"))), ExecutionOptions.DEFAULT).join();
            var r = (ExecutionResult.Rows) s.execute("SELECT nome FROM clienti WHERE id = 1",
                    ExecutionOptions.DEFAULT).join();
            assertEquals("Ada Lovelace", r.rows().getFirst().getFirst());
            s.execute(DatabasePlugin.stripTerminator(p.truncateSql(node(MetaKind.TABLE, null, "ordini"))),
                    ExecutionOptions.DEFAULT.confirm()).join();
            s.execute(DatabasePlugin.stripTerminator(p.renameSql(node(MetaKind.TABLE, null, "note"), "appunti")),
                    ExecutionOptions.DEFAULT.confirm()).join();
            s.execute(DatabasePlugin.stripTerminator(p.dropSql(node(MetaKind.VIEW, null, "grandi"), true)),
                    ExecutionOptions.DEFAULT.confirm()).join();
            List<String> tables = s.metadata().children(MetaNode.folder(MetaKind.TABLE, "Tabelle", null, null, null))
                    .join().stream().map(MetaNode::name).toList();
            assertTrue(tables.contains("appunti") && !tables.contains("note"), tables.toString());
            assertTrue(p.createSequenceSql(null, "q", 1, 1).startsWith("--"));
        }
    }
}
