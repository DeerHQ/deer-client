package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.PlanStore;
import deer.client.db.admin.ServerPlan;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Un piano fissato nel Query Store si usa, senza indice risulta non applicabile, tolto non vincola più. */
@Tag(LiveEngine.TAG)
class LivePlanStoreTest {
    @Test
    void fissareVerificareETogliere() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "solo SQL Server");
        String table = "dc_piani_" + System.nanoTime();
        // La sottoquery evita la parametrizzazione semplice: il Query Store terrebbe un testo riscritto,
        // senza il commento con cui il piano viene cercato.
        String query = "SELECT /* " + table + " */ nome FROM " + table + " WHERE gruppo = 7 AND 1 = (SELECT 1)";
        try (DatabaseSession s = engine.open()) {
            PlanStore store = s.plugin().admin().planStore().orElseThrow();
            boolean wasOff = !s.metadata().query(store.precheckSql(), 1).join().rows().getFirst().getFirst().isEmpty();
            try {
                run(s, "ALTER DATABASE CURRENT SET QUERY_STORE = ON");
                run(s, "ALTER DATABASE CURRENT SET QUERY_STORE (OPERATION_MODE = READ_WRITE, QUERY_CAPTURE_MODE = ALL)");
                run(s, "CREATE TABLE " + table + " (id int IDENTITY PRIMARY KEY, gruppo int, nome char(200))");
                run(s, "INSERT INTO " + table + " (gruppo, nome) SELECT TOP (5000) ABS(CHECKSUM(NEWID())) % 1000, 'x' "
                        + "FROM sys.all_objects a CROSS JOIN sys.all_objects b");
                run(s, "CREATE INDEX " + table + "_i ON " + table + " (gruppo) INCLUDE (nome)");
                run(s, query);
                run(s, "EXEC sys.sp_query_store_flush_db");
                ServerPlan plan = plans(s, store.plansSql(table + " */ nome")).getFirst();
                s.admin().run(store.force(plan.queryId(), plan.planId()), true, line -> {}).join();
                run(s, query);
                run(s, "EXEC sys.sp_query_store_flush_db");
                List<ServerPlan> after = plans(s, store.plansOfSql(plan.queryId()));
                assertEquals(plan.planId(), ServerPlan.lastExecuted(after, plan.queryId()).orElseThrow().planId());
                assertTrue(plans(s, store.forcedSql()).stream().anyMatch(p -> p.planId().equals(plan.planId())));
                run(s, "DROP INDEX " + table + "_i ON " + table);
                run(s, query);
                run(s, "EXEC sys.sp_query_store_flush_db");
                assertTrue(plans(s, store.forcedSql()).stream()
                        .anyMatch(p -> p.planId().equals(plan.planId()) && !p.failure().isEmpty()));
                s.admin().run(store.unforce(plan.queryId(), plan.planId()), true, line -> {}).join();
                assertTrue(plans(s, store.forcedSql()).stream().noneMatch(p -> p.planId().equals(plan.planId())));
                List<AdminStatement> guide = store.createGuide(table + "_g", query, "OPTION (MAXDOP 1)");
                s.admin().run(guide, true, line -> {}).join();
                try {
                    s.admin().run(store.controlGuide("DISABLE", table + "_g"), true, line -> {}).join();
                    assertTrue(s.metadata().query(store.guidesSql(), 500).join().rows().stream()
                            .anyMatch(r -> r.getFirst().equals(table + "_g") && "1".equals(r.get(1))));
                } finally {
                    s.admin().run(store.controlGuide("DROP", table + "_g"), true, line -> {}).join();
                }
            } finally {
                run(s, "DROP TABLE IF EXISTS " + table);
                if (wasOff) {
                    run(s, "ALTER DATABASE CURRENT SET QUERY_STORE = OFF");
                }
            }
        }
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static List<ServerPlan> plans(DatabaseSession s, String sql) throws Exception {
        return s.metadata().query(sql, 500).join().rows().stream().map(ServerPlan::of).toList();
    }
}
