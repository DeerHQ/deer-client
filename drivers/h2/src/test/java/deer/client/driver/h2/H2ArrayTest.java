package deer.client.driver.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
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

/** Gli array di H2 scritti dalla griglia e dall'importazione restano array, con gli stessi elementi. */
class H2ArrayTest {
    private static final MetaNode TABLE = new MetaNode(MetaKind.TABLE, "LISTE", null, "PUBLIC", null, null, "", false);

    /** Un {@code UPDATE} senza {@code WHERE} e un {@code DROP} vogliono una conferma. */
    private static final ExecutionOptions CONFIRMED = new ExecutionOptions(100, 100, true);

    private static DatabaseSession open(Path dir, String... statements) throws Exception {
        DatabaseSession s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(new ConnectionProfile("id-1", "prova", "h2", "", 0, dir.resolve("db").toString(), "sa", "",
                        Map.of(), Environment.DEV, "", false, true, false), null);
        for (String sql : statements) {
            s.execute(sql, CONFIRMED).join();
        }
        return s;
    }

    private static List<List<Object>> rows(DatabaseSession s, String sql) {
        return ((ExecutionResult.Rows) s.execute(sql, CONFIRMED).join()).rows();
    }

    private static DataEditor editor(DatabaseSession s) throws DatabaseException {
        return new DataEditor(s.plugin(), s.metadata().tableInfo(TABLE).join());
    }

    private static void same(DatabaseSession s, String column, int a, int b) {
        String value = "(SELECT " + column + " FROM liste WHERE id = ";
        assertEquals(List.of(List.of(true)), rows(s, "SELECT " + value + a + ") IS NOT DISTINCT FROM " + value + b
                + ")"), column + " di " + a + " e " + b);
    }

    @Test
    void laModificaDiUnElementoLasciaGliAltri(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir, "CREATE TABLE liste(id INT PRIMARY KEY, colori VARCHAR ARRAY, "
                + "interi INT ARRAY)", "INSERT INTO liste VALUES (51, ARRAY['giallo','blu','nero'], NULL), "
                + "(53, NULL, ARRAY[10,20,NULL,30])")) {
            assertEquals("{giallo,blu,nero}", rows(s, "SELECT colori FROM liste WHERE id = 51").getFirst().getFirst());
            List<BoundStatement> edits = editor(s).statements(List.of(
                    new RowChange.Update(Map.of("ID", 51), Map.of("COLORI", "{giallo,azzurro,nero}")),
                    new RowChange.Update(Map.of("ID", 53), Map.of("INTERI", "{10,22,NULL,30}"))));
            assertEquals(2, s.apply(edits, CONFIRMED).join());
            assertEquals(List.of(List.of(true, true)), rows(s, "SELECT "
                    + "(SELECT colori FROM liste WHERE id = 51) = ARRAY['giallo','azzurro','nero'], "
                    + "(SELECT interi FROM liste WHERE id = 53) IS NOT DISTINCT FROM ARRAY[10,22,NULL,30]"));
            // «Mostra SQL» si può rieseguire, e scrive lo stesso valore.
            String shown = DataEditor.preview(edits.subList(0, 1), s.plugin()::valueLiteral);
            assertTrue(shown.contains("ARRAY['giallo', 'azzurro', 'nero']"), shown);
            s.execute("UPDATE liste SET colori = NULL", CONFIRMED).join();
            s.execute(shown.strip().replaceAll(";$", ""), CONFIRMED).join();
            assertEquals(List.of(List.of(3)), rows(s, "SELECT CARDINALITY(colori) FROM liste WHERE id = 51"));
        }
    }

    @Test
    void laCopiaDiUnaRigaTieneOgniElementoDiOgniTipo(@TempDir Path dir) throws Exception {
        Map<String, String> types = Map.ofEntries(
                Map.entry("testi", "VARCHAR ARRAY | ARRAY['','NULL',NULL,'l''oro','a,b','c\\d','x\"y','{z}',' s ']"),
                Map.entry("vuoto", "VARCHAR ARRAY | ARRAY[]"),
                Map.entry("numeri", "DECIMAL(20,5) ARRAY | ARRAY[1.5,NULL,-2]"),
                Map.entry("doppi", "INT ARRAY ARRAY | ARRAY[ARRAY[1,2],ARRAY[3],ARRAY[]]"),
                Map.entry("istanti", "TIMESTAMP(9) ARRAY | ARRAY[TIMESTAMP '2026-01-02 03:04:05.123456789']"),
                Map.entry("zone", "TIMESTAMP WITH TIME ZONE ARRAY | "
                        + "ARRAY[TIMESTAMP WITH TIME ZONE '2026-01-02 03:04:05.123456+02']"),
                Map.entry("giorni", "DATE ARRAY | ARRAY[DATE '2026-01-02']"),
                Map.entry("ore", "TIME ARRAY | ARRAY[TIME '03:04:05']"),
                Map.entry("chiavi", "UUID ARRAY | ARRAY[RANDOM_UUID()]"),
                Map.entry("veri", "BOOLEAN ARRAY | ARRAY[TRUE,FALSE,NULL]"));
        for (var e : types.entrySet()) {
            String name = e.getKey();
            String[] t = e.getValue().split(" \\| ");
            try (DatabaseSession s = open(dir, "DROP TABLE IF EXISTS liste", "CREATE TABLE liste(id INT PRIMARY KEY, "
                    + name + " " + t[0] + ")", "INSERT INTO liste VALUES (54, " + t[1] + ")")) {
                Object text = rows(s, "SELECT " + name + " FROM liste").getFirst().getFirst();
                String column = name.toUpperCase(java.util.Locale.ROOT);
                s.apply(editor(s).statements(List.of(new RowChange.Insert(Map.of("ID", 55, column, text)))),
                        CONFIRMED).join();
                same(s, name, 54, 55);
                s.insertBatch(TABLE, List.of("ID", column), List.of(List.of((Object) 56, text)).iterator(), 10,
                        CONFIRMED).join();
                same(s, name, 54, 56);
            }
        }
    }

    @Test
    void doveIlTestoNonBastaLaScritturaSiRifiuta(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir, "CREATE TABLE liste(id INT PRIMARY KEY, byte VARBINARY ARRAY, "
                + "doc JSON ARRAY, lungo CLOB ARRAY, colori VARCHAR ARRAY)")) {
            DataEditor editor = editor(s);
            for (String column : List.of("BYTE", "DOC", "LUNGO")) {
                assertThrows(DatabaseException.class, () -> editor.statement(
                        new RowChange.Insert(Map.of("ID", 1, column, "{a}"))), column);
            }
            for (String broken : List.of("blu", "{blu", "{a,}", "{a}b", "{\"a}", "")) {
                assertThrows(DatabaseException.class, () -> editor.statement(
                        new RowChange.Insert(Map.of("ID", 1, "COLORI", broken))), broken);
            }
        }
    }
}
