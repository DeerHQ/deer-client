package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnDef;
import deer.client.db.DdlWriter;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Informazioni strutturate, modello dello schema, conteggio e DDL, su SQLite. */
class StrutturaTabelleTest {

    private static DatabaseSession open(Path dir) throws Exception {
        var profile = new ConnectionProfile("t", "prova", "sqlite", "", 0, dir.resolve("s.db").toString(), "", "",
                Map.of(), Environment.DEV, "", false, true, false);
        var s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
        for (String sql : List.of(
                "CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome VARCHAR(50) NOT NULL DEFAULT 'anonimo', "
                        + "saldo NUMERIC(10,2))",
                "CREATE TABLE prodotti (codice TEXT NOT NULL, variante INTEGER NOT NULL, prezzo REAL, "
                        + "PRIMARY KEY (codice, variante))",
                "CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER NOT NULL REFERENCES clienti(id) "
                        + "ON DELETE CASCADE, codice TEXT, variante INTEGER, "
                        + "CONSTRAINT ordini_prodotto FOREIGN KEY (codice, variante) "
                        + "REFERENCES prodotti (codice, variante))",
                "CREATE UNIQUE INDEX clienti_nome ON clienti(nome)",
                "CREATE VIEW grandi AS SELECT * FROM clienti WHERE saldo > 100",
                "CREATE TRIGGER clienti_log AFTER INSERT ON clienti BEGIN SELECT 1; END",
                "INSERT INTO clienti (nome, saldo) VALUES ('Ada', 10), ('Bruno', 200), ('Carla', 300)")) {
            s.execute(sql, ExecutionOptions.DEFAULT).join();
        }
        return s;
    }

    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false);
    }

    @Test
    void leInformazioniDiUnaTabellaDiconoColonneChiaviEIndici(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            TableInfo clienti = s.metadata().tableInfo(table("clienti")).join();
            assertEquals(List.of("id", "nome", "saldo"), clienti.columns().stream().map(ColumnDef::name).toList());
            assertEquals(List.of("id"), clienti.primaryKey());
            ColumnDef nome = clienti.column("nome").orElseThrow();
            assertFalse(nome.nullable());
            assertEquals("'anonimo'", nome.defaultValue());
            assertEquals(2, nome.ordinal());
            assertTrue(clienti.indexes().stream().anyMatch(i -> i.name().equals("clienti_nome") && i.unique()
                    && i.columns().equals(List.of("nome"))));

            TableInfo ordini = s.metadata().tableInfo(table("ordini")).join();
            assertEquals(2, ordini.foreignKeys().size());
            ForeignKeyDef composta = ordini.foreignKeys().stream().filter(f -> f.refTable().equals("prodotti"))
                    .findFirst().orElseThrow();
            assertEquals(List.of("codice", "variante"), composta.columns());
            assertEquals(List.of("codice", "variante"), composta.refColumns());
            ForeignKeyDef cliente = ordini.foreignKeys().stream().filter(f -> f.refTable().equals("clienti"))
                    .findFirst().orElseThrow();
            assertEquals(List.of("cliente_id"), cliente.columns());
            assertEquals("CASCADE", cliente.onDelete());

            TableInfo prodotti = s.metadata().tableInfo(table("prodotti")).join();
            assertEquals(List.of("codice", "variante"), prodotti.primaryKey());
        }
    }

    @Test
    void ilModelloDelloSchemaHaTutteLeTabelleSenzaIndici(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            List<TableInfo> model = s.metadata().schemaModel(null, null).join();
            assertEquals(List.of("clienti", "ordini", "prodotti"),
                    model.stream().map(t -> t.table().name()).sorted().toList());
            TableInfo ordini = model.stream().filter(t -> t.table().name().equals("ordini")).findFirst().orElseThrow();
            assertEquals(2, ordini.foreignKeys().size());
            assertEquals(4, ordini.columns().size());
            assertTrue(model.stream().allMatch(t -> t.indexes().isEmpty()));
            TableInfo prodotti = model.stream().filter(t -> t.table().name().equals("prodotti")).findFirst()
                    .orElseThrow();
            assertEquals(List.of("codice", "variante"), prodotti.primaryKey());
        }
    }

    @Test
    void ilConteggioContaLeRighe(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            assertEquals(3L, s.metadata().rowCount(table("clienti")).join());
            assertEquals(0L, s.metadata().rowCount(table("ordini")).join());
        }
    }

    @Test
    void ilDdlDiSqliteEIlTestoOriginaleConIndiciETrigger(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            String ddl = s.metadata().ddl(table("clienti")).join();
            assertTrue(ddl.startsWith("CREATE TABLE clienti (id INTEGER PRIMARY KEY"), ddl);
            assertTrue(ddl.contains("CREATE UNIQUE INDEX clienti_nome ON clienti(nome);"), ddl);
            assertTrue(ddl.contains("CREATE TRIGGER clienti_log"), ddl);

            String view = s.metadata().ddl(new MetaNode(MetaKind.VIEW, "grandi", null, null, null, null, "", false))
                    .join();
            assertEquals("CREATE VIEW grandi AS SELECT * FROM clienti WHERE saldo > 100;\n", view);

            String index = s.metadata().ddl(new MetaNode(MetaKind.INDEX, "clienti_nome", null, null, "clienti",
                    null, "", true)).join();
            assertEquals("CREATE UNIQUE INDEX clienti_nome ON clienti(nome);\n", index);
        }
    }

    @Test
    void unOggettoSenzaDdlRestituisceUnCommento(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            String ddl = s.metadata().ddl(new MetaNode(MetaKind.SEQUENCE, "nessuna", null, null, null, null, "",
                    true)).join();
            assertTrue(ddl.startsWith("-- "), ddl);
            assertTrue(ddl.contains("nessuna"), ddl);
        }
    }

    @Test
    void ilDdlGenericoScriveColonneChiaviEIndici(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            TableInfo ordini = s.metadata().tableInfo(table("ordini")).join();
            String ddl = DdlWriter.createTable(ordini, s.plugin());
            assertTrue(ddl.startsWith("CREATE TABLE \"ordini\" (\n"), ddl);
            assertTrue(ddl.contains("    \"cliente_id\" INTEGER NOT NULL"), ddl);
            assertTrue(ddl.contains("    PRIMARY KEY (\"id\")"), ddl);
            assertTrue(ddl.contains("FOREIGN KEY (\"codice\", \"variante\") REFERENCES \"prodotti\" "
                    + "(\"codice\", \"variante\")"), ddl);
            assertTrue(ddl.contains("REFERENCES \"clienti\" (\"id\") ON DELETE CASCADE"), ddl);

            TableInfo clienti = s.metadata().tableInfo(table("clienti")).join();
            String conIndice = DdlWriter.createTable(clienti, s.plugin());
            assertTrue(conIndice.contains("DEFAULT 'anonimo' NOT NULL"), conIndice);
            assertTrue(conIndice.contains("CREATE UNIQUE INDEX \"clienti_nome\" ON \"clienti\" (\"nome\");"),
                    conIndice);
        }
    }

    @Test
    void laQueryDeiDatiAggiungeFiltroOrdinamentoELimite(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            var plugin = s.plugin();
            assertEquals("SELECT * FROM \"clienti\" LIMIT 10", plugin.previewQuery(table("clienti"), 10));
            assertEquals("SELECT * FROM \"clienti\"\nWHERE saldo > 100\nORDER BY nome DESC\nLIMIT 5",
                    plugin.dataQuery(table("clienti"), "WHERE saldo > 100", "order by nome DESC", 5));
            assertEquals("SELECT * FROM \"clienti\"", plugin.dataQuery(table("clienti"), "", null, 0));
            assertEquals("SELECT COUNT(*) FROM \"clienti\"\nWHERE saldo > 100",
                    plugin.countQuery(table("clienti"), "saldo > 100"));
            String sql = plugin.dataQuery(table("clienti"), "saldo > 100 -- ricchi", "", 1);
            var rows = (deer.client.db.ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
            assertEquals(1, rows.rows().size(), "il commento dell'utente non spegne il limite");
        }
    }
}
