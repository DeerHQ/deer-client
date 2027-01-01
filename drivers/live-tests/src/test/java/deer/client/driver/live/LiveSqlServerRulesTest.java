package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Oscuramento, etichette di riservatezza e avviso sulle regole su SQL Server. */
@Tag(LiveEngine.TAG)
class LiveSqlServerRulesTest {

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void oscuramentoEdEtichetteSiRileggono() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "Solo SQL Server");
        MetaNode table = new MetaNode(MetaKind.TABLE, "dc_regole", null, "dbo", null, null, "", false);
        try (DatabaseSession s = engine.open()) {
            var admin = s.plugin().admin();
            run(s, "DROP TABLE IF EXISTS dbo.dc_regole");
            try {
                run(s, "CREATE TABLE dbo.dc_regole (id int, contatto nvarchar(80))");
                assertFalse(hasRules(s, table));
                run(s, admin.maskSql("dbo", "dc_regole", "contatto", "email()"));
                assertTrue(hasRules(s, table));
                run(s, admin.labelSql(table, "contatto", "Riservato", "Email").orElseThrow());
                assertTrue(s.metadata().query(admin.labelsQuery().orElseThrow(), 100).join().rows().stream()
                        .anyMatch(r -> r.get(1).equals("dc_regole") && r.get(3).equals("Riservato")));
                run(s, admin.dropMaskSql("dbo", "dc_regole", "contatto"));
                assertFalse(hasRules(s, table));
                for (var view : admin.serverViews()) {
                    if (!view.id().equals("auditLog")) {
                        s.metadata().query(view.sql(), 10).join();
                    }
                }
            } finally {
                run(s, "DROP TABLE IF EXISTS dbo.dc_regole");
            }
        }
    }

    private static boolean hasRules(DatabaseSession s, MetaNode table) throws Exception {
        for (String sql : s.plugin().admin().rowRuleQueries(table)) {
            if (!s.metadata().query(sql, 1).join().rows().isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
