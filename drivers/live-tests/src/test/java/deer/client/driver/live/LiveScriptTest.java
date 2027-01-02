package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.Explanation;
import deer.client.db.ScriptDialect;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import deer.client.engine.script.ScriptInterpreter;
import deer.client.engine.script.ScriptProgram;
import java.nio.file.Files;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Gli script di SQL*Plus e di sqlcmd sui motori veri: errori, transazione e ripetizioni di GO. */
@Tag(LiveEngine.TAG)
class LiveScriptTest {
    private static final String TABLE = "DC_SCRIPT";

    private static void run(DatabaseSession s, String script) throws Exception {
        var program = ScriptProgram.parse(script, new ScriptProgram.Options(s.plugin().scriptDialect(),
                s.plugin().flavor(), true, null, Files::readString));
        new ScriptInterpreter(program, s, Map.of(), false, ExecutionOptions.DEFAULT.confirm(),
                new ScriptInterpreter.Host() {
                    @Override
                    public DatabaseSession connect(String name) {
                        return s;
                    }

                    @Override
                    public void step(ScriptRunner.Step step) {}

                    @Override
                    public void message(String text) {}

                    @Override
                    public void message(Explanation reason) {}
                }).run();
    }

    private static String count(DatabaseSession s) {
        return String.valueOf(LiveEngine.rows(s, "SELECT COUNT(*) FROM " + TABLE).getFirst().getFirst());
    }

    @Test
    void oracleAnnullaASqlerrorESqlServerRipeteIlLotto() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle") || engine.id().equals("sqlserver"), "solo Oracle e SQL Server");
        try (DatabaseSession s = engine.open()) {
            var style = s.plugin().scriptDialect().style();
            LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            s.execute("CREATE TABLE " + TABLE + " (n INT)", ExecutionOptions.DEFAULT.confirm()).join();
            if (style == ScriptDialect.Style.SQLPLUS) {
                run(s, "WHENEVER SQLERROR EXIT ROLLBACK\nDEFINE v = 1\nINSERT INTO " + TABLE
                        + " VALUES (&v);\nSELECT * FROM non_esiste;\nINSERT INTO " + TABLE + " VALUES (2);");
                assertEquals("0", count(s));
            } else {
                run(s, ":on error exit\n:setvar v 1\nINSERT INTO " + TABLE + " VALUES ($(v));\nGO 5\n"
                        + "SELECT * FROM non_esiste;\nGO\nINSERT INTO " + TABLE + " VALUES (2);");
                assertEquals("5", count(s));
            }
            LiveEngine.attempt(s, "DROP TABLE " + TABLE);
        }
    }
}
