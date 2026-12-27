package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.driver.live.LiveEngine.SpecialColumn;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import deer.client.engine.testing.PluginConformanceTest.Capability;
import deer.client.transfer.ConvertedRows;
import deer.client.transfer.CsvImportPlan;
import deer.client.transfer.CsvReader;
import deer.client.transfer.ImportOptions;
import deer.client.transfer.ImportType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Gli editor dei tipi speciali sul motore vero: per ogni tipo che il motore
 * ha (JSON, UUID, array, intervallo) il plugin riconosce il genere dalla
 * colonna del risultato, e il testo scritto in una cella si inserisce e si
 * cambia con l'editor dati, come dalla griglia.
 */
@Tag(LiveEngine.TAG)
class LiveTypesTest {
    private static final String TABLE = "dc_tipi";

    private static ExecutionResult.Rows read(DatabaseSession s, DatabasePlugin p, MetaNode table) {
        return (ExecutionResult.Rows) s.execute(p.dataQuery(table, "", p.quoteIdentifier("id"), 10),
                ExecutionOptions.DEFAULT).join();
    }

    @Test
    void iTipiSpecialiSiRiconosconoSiInserisconoESiCambianoDallEditor() throws Exception {
        LiveEngine engine = LiveEngine.require();
        List<SpecialColumn> special = engine.specialColumns();
        assumeTrue(!special.isEmpty(), engine.id() + ": nessun tipo speciale da provare");
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            StringBuilder ddl = new StringBuilder("CREATE TABLE \"" + TABLE + "\" (\"id\" INTEGER PRIMARY KEY");
            for (SpecialColumn c : special) {
                ddl.append(", \"").append(c.name()).append("\" ").append(c.type());
            }
            s.execute(engine.ddl(ddl.append(")").toString()), ExecutionOptions.DEFAULT).join();
            try {
                MetaNode table = engine.node(MetaKind.TABLE, TABLE);
                TableInfo info = s.metadata().tableInfo(table).join();
                DataEditor editor = new DataEditor(p, info);

                if (engine.editorWritesSpecialTypes()) {
                    Map<String, Object> insert = new LinkedHashMap<>();
                    insert.put("id", "1");
                    special.forEach(c -> insert.put(c.name(), c.text()));
                    assertEquals(1, s.apply(editor.statements(List.of(new RowChange.Insert(insert))),
                            ExecutionOptions.DEFAULT).join());
                } else {
                    // L'editor qui non scrive questi tipi: la riga entra con i letterali, per provare la lettura.
                    StringBuilder insert = new StringBuilder("INSERT INTO \"" + TABLE + "\" VALUES (1");
                    special.forEach(c -> insert.append(", ").append(c.literal()));
                    s.execute(insert.append(")").toString(), ExecutionOptions.DEFAULT).join();
                }

                ExecutionResult.Rows first = read(s, p, table);
                assertEquals(1, first.rows().size());
                for (int i = 0; i < special.size(); i++) {
                    ColumnInfo column = first.columns().get(i + 1);
                    assertEquals(special.get(i).kind(), p.valueKind(column.jdbcType(), column.typeName()),
                            special.get(i).name() + ": tipo " + column.typeName() + " (" + column.jdbcType() + ")");
                    assertNotNull(first.rows().getFirst().get(i + 1), special.get(i).name());
                }

                assumeTrue(engine.editorWritesSpecialTypes(),
                        engine.id() + ": l'editor non scrive i tipi speciali, provata solo la lettura");
                assumeTrue(engine.has(Capability.ROW_CHANGES), engine.id() + " non cambia una riga");
                Map<String, Object> update = new LinkedHashMap<>();
                special.forEach(c -> update.put(c.name(), c.edited()));
                assertEquals(1, s.apply(editor.statements(List.of(new RowChange.Update(Map.of("id", 1), update))),
                        ExecutionOptions.DEFAULT).join());
                ExecutionResult.Rows second = read(s, p, table);
                for (int i = 0; i < special.size(); i++) {
                    assertNotEquals(String.valueOf(first.rows().getFirst().get(i + 1)),
                            String.valueOf(second.rows().getFirst().get(i + 1)), special.get(i).name());
                }
            } finally {
                LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            }
        }
    }

    /**
     * Gli array di PostgreSQL letti come li scrive il server: la riga duplicata o
     * modificata con il testo della griglia ha gli stessi elementi.
     */
    @Test
    void gliArraySiDuplicanoESiModificanoUguali() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "gli array di PostgreSQL");
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            LiveEngine.attempt(s, "DROP TABLE dc_array");
            s.execute("CREATE TABLE dc_array (id integer PRIMARY KEY, tag text[], griglia integer[], "
                    + "parole text[], spostato integer[], binari bytea[], quando timestamp[], importi numeric[])",
                    ExecutionOptions.DEFAULT).join();
            try {
                s.execute("INSERT INTO dc_array VALUES (1, ARRAY['a,b','null',NULL,'','a b','a\\b','q\"t','{x}','sì'], "
                        + "ARRAY[[1,2],[3,4]], ARRAY[['a,b','null'],['','}']], '[0:1]={7,8}', "
                        + "ARRAY['\\xdead'::bytea], ARRAY[timestamp '2024-01-02 03:04:05'], ARRAY[1.50,NULL])",
                        ExecutionOptions.DEFAULT).join();
                MetaNode table = engine.node(MetaKind.TABLE, "dc_array");
                TableInfo info = s.metadata().tableInfo(table).join();
                List<Object> row = read(s, p, table).rows().getFirst();
                assertEquals(List.of(1, "{\"a,b\",\"null\",NULL,\"\",\"a b\",\"a\\\\b\",\"q\\\"t\",\"{x}\",sì}",
                        "{{1,2},{3,4}}", "{{\"a,b\",\"null\"},{\"\",\"}\"}}", "[0:1]={7,8}", "{\"\\\\xdead\"}",
                        "{\"2024-01-02 03:04:05\"}", "{1.50,NULL}"), row);

                Map<String, Object> copy = new LinkedHashMap<>();
                Map<String, Object> edit = new LinkedHashMap<>();
                for (int i = 1; i < row.size(); i++) {
                    copy.put(info.columns().get(i).name(), row.get(i));
                    edit.put(info.columns().get(i).name(), row.get(i));
                }
                copy.put("id", 2);
                s.execute("INSERT INTO dc_array (id) VALUES (3)", ExecutionOptions.DEFAULT).join();
                DataEditor editor = new DataEditor(p, info);
                s.apply(editor.statements(List.of(new RowChange.Insert(copy),
                        new RowChange.Update(Map.of("id", 3), edit))), ExecutionOptions.DEFAULT).join();
                String same = "(SELECT count(*) FROM dc_array b WHERE (b.tag, b.griglia, b.parole, b.spostato, b.binari, "
                        + "b.quando, b.importi) = (SELECT tag, griglia, parole, spostato, binari, quando, importi "
                        + "FROM dc_array WHERE id = 1))";
                assertEquals("3", String.valueOf(LiveEngine.rows(s, "SELECT " + same).getFirst().getFirst()));

                // Dalla quinta volta pgJDBC prepara l'istruzione sul server e riceve gli array in binario.
                for (int i = 0; i < 8; i++) {
                    assertEquals(row.get(1), s.query(editor.valueQuery("tag", Map.of("id", 1)), 1).join()
                            .rows().getFirst().getFirst(), "lettura " + i);
                    assertEquals("{{1,2},{3,4}}", s.query(editor.valueQuery("griglia", Map.of("id", 1)), 1).join()
                            .rows().getFirst().getFirst(), "lettura " + i);
                }
            } finally {
                LiveEngine.attempt(s, "DROP TABLE dc_array");
            }
        }
    }

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    /** I tipi definiti dall'utente e l'importazione di enumerati, binari e array JSON. */
    @Test
    void gliEnumeratiSiModificanoEBinariEArrayJsonSiImportano(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "gli enumerati di PostgreSQL");
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            String drop = "DROP TABLE IF EXISTS dc_enum; DROP DOMAIN IF EXISTS dc_dom, dc_domenum; "
                    + "DROP TYPE IF EXISTS dc_enumerato; DROP SCHEMA IF EXISTS dc_altro CASCADE";
            for (String sql : drop.split("; ")) {
                exec(s, sql);
            }
            try {
                exec(s, "CREATE TYPE dc_enumerato AS ENUM ('triste', 'ok', 'felice')");
                exec(s, "CREATE SCHEMA dc_altro");
                exec(s, "CREATE TYPE dc_altro.dc_u2 AS ENUM ('a', 'b c')");
                exec(s, "CREATE DOMAIN dc_dom AS varchar(5)");
                exec(s, "CREATE DOMAIN dc_domenum AS dc_enumerato");
                exec(s, "CREATE TABLE dc_enum (u dc_enumerato PRIMARY KEY, u2 dc_altro.dc_u2, d dc_dom, de dc_domenum, "
                        + "v varchar(9), t text, b bytea, tag text[], n integer[], us dc_enumerato[])");
                MetaNode table = engine.node(MetaKind.TABLE, "dc_enum");
                TableInfo info = s.metadata().tableInfo(table).join();
                DataEditor editor = new DataEditor(p, info);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("u", "ok");
                row.put("u2", "b c");
                row.put("d", "x");
                row.put("de", "felice");
                row.put("v", "1");
                row.put("t", "2");
                Map<String, Object> other = new LinkedHashMap<>(row);
                other.put("u", "triste");
                Map<String, Object> edit = new LinkedHashMap<>();
                edit.put("u", "felice");
                edit.put("u2", null);
                edit.put("d", null);
                edit.put("de", null);
                edit.put("v", "3");
                s.apply(editor.statements(List.of(new RowChange.Insert(row), new RowChange.Insert(other),
                        new RowChange.Update(Map.of("u", "ok"), edit))), ExecutionOptions.DEFAULT).join();
                String all = "SELECT u, u2, d, de, v, t FROM dc_enum ORDER BY u";
                assertEquals("[[triste, b c, x, felice, 1, 2], [felice, null, null, null, 3, 2]]",
                        LiveEngine.rows(s, all).toString());

                Map<String, Object> wrong = Map.of("u2", "manca");
                var refused = assertThrows(CompletionException.class, () -> s.apply(editor.statements(List.of(
                        new RowChange.Update(Map.of("u", "triste"), wrong))), ExecutionOptions.DEFAULT).join());
                assertTrue(refused.getMessage().contains("invalid input value for enum"), refused.getMessage());

                s.apply(editor.statements(List.of(new RowChange.Delete(Map.of("u", "triste")),
                        new RowChange.Delete(Map.of("u", "felice")))), ExecutionOptions.DEFAULT).join();
                Path csv = dir.resolve("enum.csv");
                Files.writeString(csv, """
                        u,u2,d,de,b,tag,n,us
                        ok,a,x,triste,\\xdead,"[""a"",""b,c"",null]","[[1,2],[3,4]]","[""ok"",""felice""]"
                        felice,,,,0xBEEF,"{a,""b,c"",NULL}","{{1,2},{3,4}}","{ok,felice}"
                        triste,,,,,,,
                        """);
                try (CsvReader reader = CsvReader.open(csv, StandardCharsets.UTF_8, null)) {
                    CsvImportPlan plan = CsvImportPlan.propose(reader.next(),
                            info.columns().stream().map(ColumnDef::name).toList());
                    ConvertedRows rows = plan.convert(reader, info.columns().stream().map(c ->
                            c.typeName().startsWith("_") ? ImportType.ARRAY : ImportType.TEXT).toList(),
                            ImportOptions.defaults());
                    assertEquals(3L, s.insertBatch(table, rows.columns(), rows, 500, ExecutionOptions.DEFAULT).join());
                }
                assertEquals("[[triste, null, null, null, null, null, null, null], "
                        + "[ok, a, x, triste, dead, {a,\"b,c\",NULL}, {{1,2},{3,4}}, {ok,felice}], "
                        + "[felice, null, null, null, beef, {a,\"b,c\",NULL}, {{1,2},{3,4}}, {ok,felice}]]",
                        LiveEngine.rows(s, "SELECT u, u2, d, de, encode(b, 'hex'), tag::text, n::text, us::text "
                                + "FROM dc_enum ORDER BY u").toString());
                var bad = assertThrows(CompletionException.class, () -> s.insertBatch(table, List.of("u", "u2"),
                        List.<List<Object>>of(List.of("nessuno", "a")).iterator(), 500, ExecutionOptions.DEFAULT)
                        .join());
                assertTrue(bad.getMessage().contains("invalid input value for enum"), bad.getMessage());
            } finally {
                for (String sql : drop.split("; ")) {
                    LiveEngine.attempt(s, sql);
                }
            }
        }
    }
}
