package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RuleProbeRun;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** La prova di un predicato riconosce quello che non lascia righe. */
@Tag(LiveEngine.TAG)
class LiveSqlServerRuleProbeTest {

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void ilPredicatoCheNonLasciaRigheSiRiconosce() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "Predicati di SQL Server");
        try (DatabaseSession s = engine.open()) {
            List<String> clean = List.of("DROP FUNCTION IF EXISTS dbo.dc_nessuna",
                    "DROP FUNCTION IF EXISTS dbo.dc_tutte", "DROP TABLE IF EXISTS dbo.dc_predicato");
            clean.forEach(sql -> exec(s, sql));
            try {
                exec(s, "CREATE TABLE dbo.dc_predicato (a int)");
                exec(s, "INSERT INTO dbo.dc_predicato VALUES (1), (2)");
                exec(s, "CREATE FUNCTION dbo.dc_nessuna(@a int) RETURNS TABLE WITH SCHEMABINDING "
                        + "AS RETURN SELECT 1 AS ok WHERE @a < 0");
                exec(s, "CREATE FUNCTION dbo.dc_tutte(@a int) RETURNS TABLE WITH SCHEMABINDING "
                        + "AS RETURN SELECT 1 AS ok WHERE @a > 0");
                var admin = s.plugin().admin();
                for (String function : List.of("dc_nessuna", "dc_tutte")) {
                    var probe = admin.ruleProbe("rls.create", Map.of(),
                            List.of("dbo", "dc_regola", "dbo." + function, "a", "dc_predicato")).orElseThrow();
                    boolean blocks = s.readAside(c -> RuleProbeRun.blocksAll(c, probe, 15)).join();
                    if (function.equals("dc_nessuna")) {
                        assertTrue(blocks);
                    } else {
                        assertFalse(blocks);
                    }
                }
            } finally {
                clean.forEach(sql -> exec(s, sql));
            }
        }
    }
}
