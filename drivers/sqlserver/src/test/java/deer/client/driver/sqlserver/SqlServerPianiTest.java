package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.admin.ServerPlan;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlServerPianiTest {
    private final SqlServerPlanStore store = new SqlServerPlanStore();

    @Test
    void leLettureNonModificanoNulla() {
        for (String sql : List.of(store.precheckSql(), store.plansSql("x"), store.plansOfSql("1"), store.forcedSql(),
                store.hintsSql(), store.guidesSql(), store.recommendationsSql(), store.autoCorrectionSql())) {
            assertTrue(sql.startsWith("SELECT "), sql);
            assertTrue(!sql.contains(";") && !sql.contains("EXEC") && !sql.contains("ALTER "), sql);
        }
    }

    @Test
    void identificatoriETestiNonEsconoDalLoroPosto() {
        assertThrows(IllegalArgumentException.class, () -> store.force("1; DROP TABLE t", "2"));
        assertEquals("EXEC sys.sp_query_store_set_hints @query_id = 7, @query_hints = N'OPTION (MAXDOP 1)';",
                store.setHint("7", "MAXDOP 1").getFirst().sql());
        assertTrue(store.createGuide("l'una", "SELECT 'a'", "OPTION (RECOMPILE)").getFirst().sql()
                .contains("@name = N'l''una', @stmt = N'SELECT ''a'''"));
        assertTrue(store.plansSql("50%").contains("N'%50~%%' ESCAPE '~'"));
    }

    @Test
    void ilPianoEseguitoEIlPiuRecente() {
        ServerPlan old = ServerPlan.of(List.of("1", "2", "1", "MANUAL", "2026-01-01 10:00:00.000"));
        ServerPlan recent = ServerPlan.of(List.of("1", "3", "0", "", "2026-02-01 10:00:00.000"));
        assertEquals("3", ServerPlan.lastExecuted(List.of(old, recent), "1").orElseThrow().planId());
    }
}
