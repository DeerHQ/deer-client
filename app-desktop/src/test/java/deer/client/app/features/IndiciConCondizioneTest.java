package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.SchemaComparison.Change;
import deer.client.app.features.SchemaComparison.ItemDifference;
import deer.client.app.features.SchemaComparison.Options;
import deer.client.app.features.SchemaComparison.Result;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.IndexDef;
import deer.client.db.IndexDetail;
import deer.client.db.TableInfo;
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
 * Un indice unico con una condizione passa da «Confronta schemi» e dal progettista di tabelle senza perderla:
 * senza, la destinazione rifiuterebbe righe che la sorgente accetta, o il contrario.
 */
class IndiciConCondizioneTest {
    private static final String TABLE = "CREATE TABLE codici (id INTEGER NOT NULL PRIMARY KEY, zona VARCHAR(20), "
            + "attivo INTEGER)";

    @TempDir
    private Path dir;

    @Test
    void loScriptPortaLaCondizioneSuUnaTabellaNuovaESuUnaCheCE() throws Exception {
        try (DatabaseSession source = open("sqlite", "sorgente"); DatabaseSession empty = open("sqlite", "vuota");
                DatabaseSession opposite = open("sqlite", "opposta")) {
            run(source, TABLE);
            run(source, "CREATE UNIQUE INDEX solo_attivi ON codici (zona) WHERE attivo = 1");
            run(opposite, TABLE);
            run(opposite, "CREATE UNIQUE INDEX solo_attivi ON codici (zona) WHERE attivo <> 1");
            for (DatabaseSession target : List.of(empty, opposite)) {
                migrate(source, null, target, null);
                run(target, "INSERT INTO codici VALUES (1, 'Roma', 1), (2, 'Roma', 0), (3, 'Roma', 0)");
                assertThrows(CompletionException.class, () -> run(target, "INSERT INTO codici VALUES (4, 'Roma', 1)"));
            }
        }
    }

    @Test
    void unMotoreCheNonHaLaCondizioneTieneLIndiceCheCEELoDice() throws Exception {
        try (DatabaseSession source = open("sqlite", "sorgente"); DatabaseSession target = open("h2", "destinazione")) {
            run(source, "CREATE TABLE \"codici\" (\"id\" INTEGER PRIMARY KEY, \"zona\" VARCHAR(20), "
                    + "\"attivo\" INTEGER)");
            run(source, "CREATE UNIQUE INDEX \"solo_attivi\" ON \"codici\" (\"zona\") WHERE \"attivo\" = 1");
            Result added = SchemaComparison.compare(tables(source, null), List.of(), Options.DEFAULT);
            List<String> create = SchemaComparison.migration(added, new PluginDdlDialect(target.plugin()), null, null,
                    "PUBLIC", false);
            assertTrue(create.stream().noneMatch(s -> s.contains("CREATE UNIQUE INDEX")), create.toString());
            assertTrue(create.stream().anyMatch(s -> s.startsWith("-- ") && s.contains("solo_attivi")
                    && s.contains("WHERE \"attivo\" = 1")), create.toString());

            run(target, create.getFirst());
            run(target, "CREATE UNIQUE INDEX \"solo_attivi\" ON \"codici\" (\"zona\")");
            Result changed = SchemaComparison.compare(tables(source, null), tables(target, "PUBLIC"), Options.DEFAULT);
            List<ItemDifference> items = changed.tables().getFirst().items();
            assertTrue(items.contains(new ItemDifference(SchemaComparison.ItemType.INDEX, "solo_attivi",
                    Change.CHANGED, "UNIQUE (zona) WHERE \"attivo\" = 1", "UNIQUE (zona)")), items.toString());
            List<String> alter = SchemaComparison.migration(changed, new PluginDdlDialect(target.plugin()), null, null,
                    "PUBLIC", false);
            assertTrue(alter.stream().noneMatch(s -> s.contains("DROP INDEX")), alter.toString());
            assertTrue(alter.stream().anyMatch(s -> s.startsWith("-- ") && s.contains("solo_attivi")),
                    alter.toString());
        }
    }

    @Test
    void ilProgettistaTieneLaCondizioneCheNonMostraFraLeColonne() {
        IndexDetail partial = new IndexDetail("postgresql", "", "USING btree (zona DESC)", "attivo");
        var row = new TableDesigner.IndexRow(new IndexSpec("solo_attivi", true, List.of("zona"), partial));
        assertEquals("USING btree (zona DESC) WHERE attivo", row.more());
        row.rename("zona", "area");
        assertEquals(new IndexSpec("solo_attivi", true, List.of("area"), partial), row.toSpec());
        row.columns.set("area, id");
        assertEquals(new IndexSpec("solo_attivi", true, List.of("area", "id"),
                new IndexDetail("postgresql", "", "", "attivo")), row.toSpec());

        var expression = new IndexSpec("minuscole", false, List.of("concat(a, b)"),
                new IndexDetail("postgresql", "", "USING btree (concat(a, b))", ""));
        assertEquals(expression, new TableDesigner.IndexRow(expression).toSpec());
    }

    @Test
    void rinominareUnaColonnaECambiareIlSuoIndiceInsiemeNonLoPerde() throws Exception {
        try (DatabaseSession s = open("sqlite", "insieme")) {
            run(s, TABLE);
            run(s, "CREATE INDEX solo_attivi ON codici (zona) WHERE attivo = 1");
            renameAndChange(s, null);
            run(s, "INSERT INTO codici VALUES (1, 'Roma', 1), (2, 'Roma', 0), (3, 'Roma', 0)");
            assertThrows(CompletionException.class, () -> run(s, "INSERT INTO codici VALUES (4, 'Roma', 1)"));
        }
    }

    /** Un'istruzione sola non può nominare insieme la colonna di prima e quella nuova: ci si ferma prima. */
    @Test
    void unIndiceConUnaColonnaNuovaEUnaCheCambiaNomeSiCambiaInDueVolte() {
        IndexDetail partial = new IndexDetail("sqlite", "", "", "Attivo = 1");
        TableSpec before = new TableSpec(new TableRef(null, null, "codici"),
                List.of(column("zona", "zona"), column("attivo", "attivo")),
                List.of(new IndexSpec("i", true, List.of("zona"), partial)), List.of(), "");
        List<ColumnSpec> renamed = List.of(column("zona", "zona"), column("attivo", "valido"), column(null, "via"));
        assertEquals(List.of(), problems(before, before.withColumns(renamed)));
        var withNew = List.of(new IndexSpec("i", true, List.of("zona", "via"), partial));
        assertEquals(1, problems(before, before.withColumns(renamed).withIndexes(withNew)).size());
        assertEquals(List.of(), problems(before, before.withColumns(renamed).withIndexes(
                List.of(new IndexSpec("i", true, List.of("zona", "valido"), partial)))));
        assertEquals(List.of(), problems(before, before.withColumns(List.of(column("zona", "zona"),
                column("attivo", "attivo"), column(null, "via"))).withIndexes(withNew)));
        // «att» sta dentro «attivo», ma è un'altra colonna.
        TableSpec inside = before.withColumns(List.of(column("zona", "zona"), column("att", "att")));
        assertEquals(List.of(), problems(inside, inside.withColumns(List.of(column("zona", "zona"),
                column("att", "atto"), column(null, "via"))).withIndexes(withNew)));
    }

    /** L'indice non cambia, ma la colonna calcolata che usa si rifà, e lui con lei. */
    @Test
    void unIndiceSuUnaColonnaCheSiRifaSiCambiaInDueVolte() {
        IndexDetail partial = new IndexDetail("postgresql", "", "", "(attivo > totale)");
        TableSpec before = new TableSpec(new TableRef(null, null, "codici"), List.of(column("attivo", "attivo"),
                column("totale", "totale").withValue("(1 + 1)", "", true)),
                List.of(new IndexSpec("i", true, List.of("attivo"), partial)), List.of(), "");
        ColumnSpec changed = column("totale", "totale").withValue("(1 + 2)", "", true);
        var postgres = new PluginDdlDialect(PluginRegistry.load().byId("postgresql").orElseThrow());
        assertEquals(1, TableDiff.problems(before, before.withColumns(List.of(column("attivo", "valido"), changed))
                .withIndexes(List.of(new IndexSpec("i", true, List.of("valido"), partial))), postgres).size());
        assertEquals(List.of(), TableDiff.problems(before,
                before.withColumns(List.of(column("attivo", "attivo"), changed)), postgres));
    }

    private static List<String> problems(TableSpec before, TableSpec after) {
        return TableDiff.problems(before, after, new GenericDdlDialect());
    }

    private static ColumnSpec column(String original, String name) {
        return new ColumnSpec(original, name, "INTEGER", 0, 0, false, "", false, false, "");
    }

    /** Come nel progettista: «attivo» diventa «valido» e nella stessa volta l'unico indice diventa unico. */
    static void renameAndChange(DatabaseSession s, String schema) throws Exception {
        TableSpec before = TableSpec.fromTableInfo(tables(s, schema).getFirst());
        IndexSpec index = before.indexes().getFirst();
        TableSpec after = before.withColumns(before.columns().stream().map(c -> c.name().equals("attivo")
                ? new ColumnSpec("attivo", "valido", c.type(), c.length(), c.scale(), c.notNull(), c.defaultValue(),
                        c.primaryKey(), c.autoIncrement(), c.comment()) : c).toList())
                .withIndexes(List.of(new IndexSpec(index.name(), true, index.columns(), index.detail())));
        DdlDialect dialect = new PluginDdlDialect(s.plugin());
        assertEquals(List.of(), TableDiff.problems(before, after, dialect));
        for (String sql : TableDiff.alterStatements(before, after, dialect)) {
            run(s, sql);
        }
        List<IndexDef> now = tables(s, schema).getFirst().indexes();
        assertTrue(now.stream().anyMatch(i -> i.name().equals(index.name()) && i.unique()
                && i.description().contains("valido")), now.toString());
    }

    /** Porta {@code target} a {@code source} e controlla che un secondo confronto non trovi più niente. */
    static void migrate(DatabaseSession source, String from, DatabaseSession target, String to) throws Exception {
        Result r = SchemaComparison.compare(tables(source, from), tables(target, to), Options.DEFAULT);
        assertFalse(r.differences().isEmpty());
        for (String sql : SchemaComparison.migration(r, new PluginDdlDialect(target.plugin()), from, null, to, false)) {
            run(target, sql);
        }
        assertEquals(tables(source, from).getFirst().indexes().stream().map(IndexDef::name).toList(),
                tables(target, to).getFirst().indexes().stream().map(IndexDef::name).toList());
        assertEquals(List.of(), SchemaComparison.compare(tables(source, from), tables(target, to), Options.DEFAULT)
                .differences());
    }

    static List<TableInfo> tables(DatabaseSession s, String schema) throws Exception {
        List<TableInfo> out = new java.util.ArrayList<>();
        for (TableInfo t : s.metadata().schemaModel(null, schema).join()) {
            out.add(s.metadata().tableInfo(t.table()).join());
        }
        return out;
    }

    static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private DatabaseSession open(String engine, String name) throws Exception {
        ConnectionProfile profile = new ConnectionProfile(name, name, engine, "", 0,
                dir.resolve(name).toString(), engine.equals("h2") ? "prova" : "", "", Map.of(), Environment.DEV, "",
                false, true, false);
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
    }
}
