package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.admin.PolicyStore;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Criteri creati dall'app, con facet e filtro sulle destinazioni, letti e valutati sul server. */
@Tag(LiveEngine.TAG)
class LiveSqlServerPolicyTest {

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static void drop(DatabaseSession s, String name) {
        exec(s, "DECLARE @id int = (SELECT policy_id FROM msdb.dbo.syspolicy_policies WHERE name = '" + name
                + "'); IF @id IS NOT NULL EXEC msdb.dbo.sp_syspolicy_delete_policy @policy_id = @id;");
        exec(s, "IF EXISTS (SELECT 1 FROM msdb.dbo.syspolicy_object_sets WHERE object_set_name = '" + name
                + " set') EXEC msdb.dbo.sp_syspolicy_delete_object_set @object_set_name = '" + name + " set';");
        for (String condition : List.of(name + " condition", name + " filter")) {
            exec(s, "IF EXISTS (SELECT 1 FROM msdb.dbo.syspolicy_conditions WHERE name = '" + condition
                    + "') EXEC msdb.dbo.sp_syspolicy_delete_condition @name = '" + condition + "';");
        }
    }

    @Test
    void criteriConFacetEFiltroSiValutano() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "I criteri sono di SQL Server");
        try (DatabaseSession s = engine.open()) {
            var create = s.plugin().admin().instanceActions("pbm.policies").stream()
                    .filter(a -> a.id().equals("pbm.new")).findFirst().orElseThrow();
            List<String> names = List.of("dc_criterio_tabella", "dc_criterio_server");
            names.forEach(n -> drop(s, n));
            try {
                exec(s, "DROP TABLE IF EXISTS dbo.dc_senza_chiave");
                exec(s, "DROP TABLE IF EXISTS dbo.altra_senza_chiave");
                exec(s, "CREATE TABLE dbo.dc_senza_chiave (a int)");
                exec(s, "CREATE TABLE dbo.altra_senza_chiave (a int)");
                for (var values : List.of(
                        List.of("dc_criterio_tabella", "HasPrimaryKey", "True", "Table", "dc[_]%"),
                        List.of("dc_criterio_server", "XPCmdShellEnabled", "False", "ISurfaceAreaFacet", ""))) {
                    create.statements().apply(Map.of(), values).forEach(a -> exec(s, a.sql()));
                }
                var store = s.plugin().admin().policyStore().orElseThrow();
                var results = s.readAside(store::evaluate).join();
                var tables = results.stream().filter(r -> r.policy().equals("dc_criterio_tabella")).toList();
                assertTrue(tables.stream().anyMatch(r -> r.target().endsWith(".dc_senza_chiave")
                        && r.outcome() == PolicyStore.Outcome.OUT_OF_POLICY), tables.toString());
                assertTrue(tables.stream().noneMatch(r -> r.target().contains("altra_")), tables.toString());
                assertTrue(results.stream().anyMatch(r -> r.policy().equals("dc_criterio_server")
                        && r.outcome() != PolicyStore.Outcome.NOT_EVALUATED), results.toString());
            } finally {
                names.forEach(n -> drop(s, n));
                exec(s, "DROP TABLE IF EXISTS dbo.dc_senza_chiave");
                exec(s, "DROP TABLE IF EXISTS dbo.altra_senza_chiave");
            }
        }
    }
}
