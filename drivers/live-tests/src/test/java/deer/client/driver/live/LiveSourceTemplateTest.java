package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import deer.client.sql.CodeStructure;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** I modelli di routine e trigger si compilano sul server, e le opzioni di compilazione si rileggono. */
@Tag(LiveEngine.TAG)
class LiveSourceTemplateTest {
    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void iModelliSiCompilanoELeOpzioniRestano() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle") || engine.id().equals("sqlserver"), "modelli di due motori");
        boolean oracle = engine.id().equals("oracle");
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin plugin = s.plugin();
            exec(s, "CREATE TABLE dc_code_t (id int)");
            try {
                for (MetaKind kind : List.of(MetaKind.PROCEDURE, MetaKind.FUNCTION, MetaKind.TRIGGER)) {
                    String name = "dc_code_" + kind.name().toLowerCase(java.util.Locale.ROOT);
                    String code = plugin.sourceTemplate(kind, null, name, oracle ? "DC_CODE_T" : "dc_code_t")
                            .orElseThrow();
                    ScriptRunner.statements(CodeStructure.renamed(code, name, plugin.flavor()), plugin.flavor())
                            .forEach(sql -> exec(s, sql));
                }
                if (oracle) {
                    var node = engine.node(MetaKind.PROCEDURE, "DC_CODE_PROCEDURE");
                    var chosen = new DatabasePlugin.CompileOptions(1, false, false, true, true);
                    exec(s, plugin.compileSql(node, chosen).replace(";", ""));
                    assertEquals(chosen, s.metadata().compileSettings(node).join().orElseThrow());
                }
            } finally {
                for (String drop : List.of("DROP PROCEDURE dc_code_procedure", "DROP FUNCTION dc_code_function",
                        "DROP TABLE dc_code_t")) {
                    try {
                        exec(s, drop);
                    } catch (RuntimeException e) {
                        // La creazione non era arrivata fin qui.
                    }
                }
            }
        }
    }
}
