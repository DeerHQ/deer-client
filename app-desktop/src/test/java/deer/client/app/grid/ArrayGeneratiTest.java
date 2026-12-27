package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.RowWriter;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L'SQL generato o esportato da una tabella di H2 con degli array, rieseguito, ridà gli stessi array. */
class ArrayGeneratiTest {
    /** Un {@code DELETE} senza {@code WHERE} vuole una conferma. */
    private static final ExecutionOptions CONFIRMED = new ExecutionOptions(200, 200, true);

    private static final String SAME = "SELECT count(*) FROM liste l JOIN copia c ON c.id = l.id "
            + "AND c.colori IS NOT DISTINCT FROM l.colori AND c.interi IS NOT DISTINCT FROM l.interi "
            + "AND c.doppi IS NOT DISTINCT FROM l.doppi AND c.istanti IS NOT DISTINCT FROM l.istanti";

    private static DatabaseSession open(Path dir) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(new ConnectionProfile("id-1", "prova", "h2", "", 0, dir.resolve("db").toString(), "sa", "",
                        Map.of(), Environment.DEV, "", false, true, false), null);
    }

    private static DatabaseSession lists(Path dir) throws Exception {
        DatabaseSession s = open(dir);
        String columns = "(id INT PRIMARY KEY, colori VARCHAR ARRAY, interi INT ARRAY, doppi INT ARRAY ARRAY, "
                + "istanti TIMESTAMP(9) WITH TIME ZONE ARRAY)";
        run(s, "CREATE TABLE liste" + columns);
        run(s, "CREATE TABLE copia" + columns);
        run(s, "INSERT INTO liste VALUES (51, ARRAY['giallo','blu','nero'], NULL, ARRAY[ARRAY[1,2],ARRAY[]], NULL), "
                + "(52, ARRAY[], NULL, NULL, ARRAY[TIMESTAMP WITH TIME ZONE '2026-01-02 03:04:05.123456789+02',NULL]), "
                + "(53, NULL, ARRAY[10,20,NULL,30], NULL, NULL), "
                + "(54, ARRAY['','NULL',NULL,'l''oro','a,b','c\\d','x\"y','{z}'], NULL, NULL, NULL)");
        run(s, "INSERT INTO liste(id, colori) VALUES (55, ARRAY[REPEAT('a', 70000), 'fine'])");
        return s;
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, CONFIRMED).join();
    }

    private static ExecutionResult.Rows rows(DatabaseSession s, String sql) {
        return (ExecutionResult.Rows) s.execute(sql, CONFIRMED).join();
    }

    private static SqlGenerator generator(DatabasePlugin plugin, String table, List<ColumnInfo> columns,
            List<String> keys) {
        return new SqlGenerator(table, columns, keys, plugin::quoteIdentifier, SqlLiterals.Dialect.of(plugin))
                .withColumnLiterals(plugin::columnLiteral);
    }

    private static String export(DatabasePlugin plugin, ExecutionResult.Rows read) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(ExportFormat.SQL_INSERT, out, ExportOptions.defaults().withBom(false)
                .withTableName("COPIA").withQuoteIdentifier(plugin::quoteIdentifier)
                .withColumnLiteral(plugin::columnLiteral).withBatchSize(100))) {
            w.start(read.columns());
            for (List<Object> row : read.rows()) {
                w.row(row);
            }
            w.end();
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static void runScript(DatabaseSession s, String script) {
        for (String sql : script.split(";\n")) {
            run(s, sql);
        }
    }

    private static void same(DatabaseSession s, String how) {
        assertEquals(List.of(List.of(5L)), rows(s, SAME).rows(), how);
    }

    @Test
    void lSqlGeneratoRieseguitoRidaGliStessiArray(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = lists(dir)) {
            ExecutionResult.Rows read = rows(s, "SELECT * FROM liste ORDER BY id");
            SqlGenerator copy = generator(s.plugin(), "copia", read.columns(), List.of("ID"));

            runScript(s, copy.generate(SqlGenerator.Kind.INSERT, read.rows()));
            same(s, "INSERT");

            run(s, "UPDATE copia SET colori = NULL, interi = NULL, doppi = NULL, istanti = NULL");
            runScript(s, copy.generate(SqlGenerator.Kind.UPDATE, read.rows()));
            same(s, "UPDATE");

            // Senza una chiave la riga si ritrova dai suoi array, se non contengono NULL: in SQL non è uguale a NULL.
            String select = generator(s.plugin(), "copia", read.columns(), List.of())
                    .generate(SqlGenerator.Kind.SELECT, read.rows());
            assertEquals(List.of(51, 55), rows(s, select.strip().replaceAll(";$", "")).rows().stream()
                    .map(List::getFirst).toList(), "SELECT");
        }
    }

    @Test
    void lEsportazioneInInsertSiRicarica(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = lists(dir)) {
            runScript(s, export(s.plugin(), rows(s, "SELECT * FROM liste ORDER BY id")));
            same(s, "export");
        }
    }

    @Test
    void unArrayCheNonSiRicostruisceSiRifiuta(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            for (String value : List.of("ARRAY[X'01ab']", "ARRAY[CAST('a' AS CLOB)]", "ARRAY[JSON '{\"a\":1}']",
                    "ARRAY[ROW(1, 'a')]")) {
                ExecutionResult.Rows read = rows(s, "SELECT 1 AS id, " + value + " AS valori");
                IllegalArgumentException generated = assertThrows(IllegalArgumentException.class,
                        () -> generator(s.plugin(), "copia", read.columns(), List.of())
                                .generate(SqlGenerator.Kind.INSERT, read.rows()), value);
                assertTrue(generated.getMessage().contains("VALORI"), generated.getMessage());
                assertThrows(IllegalArgumentException.class, () -> export(s.plugin(), read), value);
                // Una colonna sensibile esce mascherata: non è più un array, e l'esportazione non si ferma.
                assertEquals("'•••'", s.plugin().columnLiteral("•••", read.columns().get(1)));
            }
        }
    }
}
