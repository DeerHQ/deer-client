package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le chiavi esterne nella griglia del progettista: ciò che non si tocca resta com'è. */
class ChiaviEsterneProgettistaTest {
    @Test
    void cambiareIlCommentoNonToccaLaChiaveVersoUnaTabellaConIlPunto(@TempDir Path dir) throws Exception {
        var h2 = PluginRegistry.load().byId("h2").orElseThrow();
        try (var db = DriverManager.getConnection("jdbc:h2:file:" + dir.resolve("prova"), "sa", "");
                var s = db.createStatement()) {
            s.execute("CREATE TABLE \"Clienti.Ue\"(ID INTEGER PRIMARY KEY)");
            s.execute("CREATE TABLE ORDINI(ID INTEGER PRIMARY KEY, CLIENTE INTEGER, "
                    + "CONSTRAINT FK_UE FOREIGN KEY(CLIENTE) REFERENCES \"Clienti.Ue\"(ID))");
            var node = new MetaNode(MetaKind.TABLE, "ORDINI", null, "PUBLIC", null, null, "", false);
            var before = TableSpec.fromTableInfo(h2.tableInfo(db, node));
            var after = before.withComment("Prova").withForeignKeys(before.foreignKeys().stream()
                    .map(fk -> new TableDesigner.ForeignKeyRow(fk).toSpec()).toList());
            var script = TableDiff.alterStatements(before, after, new PluginDdlDialect(h2));
            assertEquals(1, script.size(), script.toString());
            s.execute(script.getFirst());
            assertEquals("Prova", h2.tableInfo(db, node).comment());
            assertThrows(SQLException.class, () -> s.execute("INSERT INTO ORDINI VALUES(6, 99)"));
        }
    }

    @Test
    void iNomiConPuntiEVirgoleRestanoSeSiCambiaAltro() {
        var row = new TableDesigner.ForeignKeyRow(key("a.b", "c.d", "cognome, nome"));
        assertEquals("\"a.b\".\"c.d\"", row.refTable.get());
        row.onDelete.set("CASCADE");
        assertEquals(new ForeignKeySpec("fk", List.of("cognome, nome"), "a.b", "c.d", List.of("cognome, nome"), null,
                "CASCADE"), row.toSpec());
        row.rename("cognome, nome", "chi", new TableRef(null, "altro", "c.d"));
        assertEquals(List.of("chi"), row.toSpec().columns());
        assertEquals(List.of("cognome, nome"), row.toSpec().refColumns());
    }

    @Test
    void laChiaveAutoreferenteRicreataPuntaAllaColonnaRinominata() {
        var ref = new TableRef(null, "app", "persone");
        var id = new ColumnSpec("id", "id", "INTEGER", 0, 0, true, "", true, false, "");
        var parent = new ColumnSpec("padre", "padre", "INTEGER", 0, 0, false, "", false, false, "");
        var key = new ForeignKeySpec("fk_self", List.of("padre"), "app", "persone", List.of("id"), null, null);
        var before = new TableSpec(ref, List.of(id, parent), List.of(), List.of(key), "");
        var row = new TableDesigner.ForeignKeyRow(key);
        row.rename("id", "codice", ref);
        var renamed = before.withColumns(List.of(id.withName("codice"), parent))
                .withForeignKeys(List.of(row.toSpec()));
        var dialect = new PluginDdlDialect(PluginRegistry.load().byId("postgresql").orElseThrow());
        assertEquals(List.of("ALTER TABLE \"app\".\"persone\" RENAME COLUMN \"id\" TO \"codice\""),
                TableDiff.alterStatements(before, renamed, dialect));

        row.onDelete.set("CASCADE");
        var script = TableDiff.alterStatements(before, renamed.withForeignKeys(List.of(row.toSpec())), dialect);
        assertEquals(3, script.size(), script.toString());
        assertTrue(script.getLast().contains("REFERENCES \"app\".\"persone\" (\"codice\") ON DELETE CASCADE"),
                script.toString());
    }

    @Test
    void laTabellaPuntataSiScriveConOSenzaVirgolette() {
        var row = new TableDesigner.ForeignKeyRow(key("app", "clienti", "id"));
        assertEquals("app.clienti", row.refTable.get());
        assertTarget(row, "altro.fornitori", "altro", "fornitori");
        assertTarget(row, "fornitori", null, "fornitori");
        assertTarget(row, "app.\"Clienti.Ue\"", "app", "Clienti.Ue");
        assertTarget(row, "\"Clienti.Ue\"", null, "Clienti.Ue");
        assertTarget(row, "\"a \"\"b\"\".c\".t", "a \"b\".c", "t");
    }

    private static void assertTarget(TableDesigner.ForeignKeyRow row, String text, String schema, String table) {
        row.refTable.set(text);
        assertEquals(schema, row.toSpec().refSchema(), text);
        assertEquals(table, row.toSpec().refTable(), text);
    }

    private static ForeignKeySpec key(String schema, String table, String column) {
        return new ForeignKeySpec("fk", List.of(column), schema, table, List.of(column), null, null);
    }
}
