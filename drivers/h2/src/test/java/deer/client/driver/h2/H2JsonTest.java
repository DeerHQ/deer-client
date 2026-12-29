package deer.client.driver.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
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
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Un documento scritto in una colonna JSON di H2 resta un documento, non una stringa che lo contiene. */
class H2JsonTest {
    private static final MetaNode TABLE = new MetaNode(MetaKind.TABLE, "SCHEDE", null, "PUBLIC", null, null, "", false);
    private static final ExecutionOptions OPTIONS = ExecutionOptions.DEFAULT;
    private static final String DOCUMENT = "{\"k\":\"è l'ora\",\"n\":[1,null]}";

    private static DatabaseSession open(Path dir) throws Exception {
        DatabaseSession s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(new ConnectionProfile("id-1", "prova", "h2", "", 0, dir.resolve("db").toString(), "sa", "",
                        Map.of(), Environment.DEV, "", false, true, false, null), null);
        s.execute("CREATE TABLE schede(id INT PRIMARY KEY, dati JSON)", OPTIONS).join();
        return s;
    }

    private static List<List<Object>> rows(DatabaseSession s, String sql) {
        return ((ExecutionResult.Rows) s.execute(sql, OPTIONS).join()).rows();
    }

    private static final String READ = "SELECT id, dati IS JSON OBJECT, CAST(dati AS VARCHAR) FROM schede ORDER BY id";

    @Test
    void unOggettoImportatoRestaUnOggettoEUnNullRestaNull(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            s.insertBatch(TABLE, List.of("ID", "DATI"), List.of(List.<Object>of(1, DOCUMENT),
                    Arrays.<Object>asList(2, null)).iterator(), 500, OPTIONS).join();
            assertEquals(List.of(Arrays.<Object>asList(1, true, DOCUMENT), Arrays.<Object>asList(2, null, null)),
                    rows(s, READ));
        }
    }

    @Test
    void unTestoCheNonEJsonFermaLImportazione(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            assertThrows(CompletionException.class, () -> s.insertBatch(TABLE, List.of("ID", "DATI"),
                    List.of(List.<Object>of(1, "{\"k\":1}"), List.<Object>of(2, "Roma")).iterator(), 500, OPTIONS)
                    .join());
            assertEquals(List.of(), rows(s, READ));
        }
    }

    /** «Mostra SQL» e «Salva» scrivono lo stesso documento. */
    @Test
    void laGrigliaScriveIlDocumentoELoStessoFaLoScriptMostrato(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            DataEditor editor = new DataEditor(s.plugin(), s.metadata().tableInfo(TABLE).join());
            List<BoundStatement> insert = editor.statements(List.of(
                    new RowChange.Insert(Map.of("ID", 1, "DATI", DOCUMENT))));
            s.apply(insert, OPTIONS).join();
            String shown = DataEditor.preview(insert, s.plugin()::valueLiteral);
            s.execute(shown.replace("(1,", "(2,").replace(";", ""), OPTIONS).join();
            assertEquals(List.of(List.<Object>of(1, true, DOCUMENT), List.<Object>of(2, true, DOCUMENT)),
                    rows(s, READ), shown);
        }
    }
}
