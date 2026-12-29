package deer.client.driver.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.CopiedValue;
import deer.client.engine.DataEditor;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.engine.RowChange;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Una riga duplicata su H2 tiene i valori che il driver dà in una forma sua, come il JSON. */
class H2DuplicaTest {
    private static final ExecutionOptions CONFIRMED = new ExecutionOptions(100, 100, true);
    private static final List<String> COLUMNS = List.of("DATO", "BIN", "ATTESA");

    @Test
    void laCopiaHaLoStessoDocumentoJson(@TempDir Path dir) throws Exception {
        try (var s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(new ConnectionProfile("id-1", "prova", "h2", "", 0, dir.resolve("db").toString(), "sa", "",
                        Map.of(), Environment.DEV, "", false, true, false, null), null)) {
            s.execute("CREATE TABLE misure(id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY, dato JSON, "
                    + "bin VARBINARY(20), attesa INTERVAL DAY TO SECOND(9))", CONFIRMED).join();
            String[] documents = {"{\"forma\":[true,null,89]}", "[1,\"è\"]", "\"testo\"", "12.50", "null"};
            for (String d : documents) {
                s.execute("INSERT INTO misure(dato, bin, attesa) VALUES (JSON '" + d + "', X'00ff', "
                        + "INTERVAL '90 01:02:03.123456789' DAY TO SECOND(9))", CONFIRMED).join();
            }
            s.execute("INSERT INTO misure(dato) VALUES (NULL)", CONFIRMED).join();
            List<RowChange> copies = new ArrayList<>();
            for (List<Object> row : ((ExecutionResult.Rows) s.execute("SELECT dato, bin, attesa FROM misure ORDER BY id",
                    CONFIRMED).join()).rows()) {
                Map<String, Object> copy = new LinkedHashMap<>();
                for (int c = 0; c < COLUMNS.size(); c++) {
                    copy.put(COLUMNS.get(c), row.get(c) == null ? null : new CopiedValue(row.get(c)));
                }
                copies.add(new RowChange.Insert(copy));
            }
            var statements = new DataEditor(s.plugin(), s.metadata().tableInfo(new MetaNode(MetaKind.TABLE, "MISURE",
                    null, "PUBLIC", null, null, "", false)).join()).statements(copies);
            int count = documents.length + 1;
            assertEquals(count, s.apply(statements, CONFIRMED).join());
            String same = "SELECT COUNT(*) FROM misure a JOIN misure b ON b.id = a.id + " + count + " WHERE "
                    + "CAST(a.dato AS VARCHAR) IS NOT DISTINCT FROM CAST(b.dato AS VARCHAR) "
                    + "AND (a.dato IS JSON OBJECT) IS NOT DISTINCT FROM (b.dato IS JSON OBJECT) "
                    + "AND a.bin IS NOT DISTINCT FROM b.bin AND a.attesa IS NOT DISTINCT FROM b.attesa";
            assertEquals("[[" + count + "]]", rows(s.execute(same, CONFIRMED).join()));
            // Lo script di «Mostra SQL» scrive gli stessi valori.
            s.execute("DELETE FROM misure WHERE id > " + count, CONFIRMED).join();
            s.execute("ALTER TABLE misure ALTER COLUMN id RESTART WITH " + (count + 1), CONFIRMED).join();
            for (String sql : DataEditor.preview(statements, s.plugin()::shownLiteral).split(";\n")) {
                s.execute(sql, CONFIRMED).join();
            }
            assertEquals("[[" + count + "]]", rows(s.execute(same, CONFIRMED).join()));
        }
    }

    private static String rows(ExecutionResult result) {
        return ((ExecutionResult.Rows) result).rows().toString();
    }
}
