package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.analysis.calls.CallMap;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Sui motori che le conservano, una procedura chiamata da un'altra si vede nei due versi. */
@Tag(LiveEngine.TAG)
class LiveCallMapTest {
    @Test
    void unaProceduraChiamataDaUnAltraSiVede() throws Exception {
        LiveEngine engine = LiveEngine.require();
        boolean oracle = engine.id().equals("oracle");
        assumeTrue(oracle || engine.id().equals("sqlserver"), "dipendenze fra routine");
        try (DatabaseSession s = engine.open()) {
            s.ping().join();
            String schema = s.metadata().read(c -> c.getSchema()).join();
            String inner = oracle ? "DCC_CHIAMATA" : "dcc_chiamata";
            String outer = oracle ? "DCC_CHIAMANTE" : "dcc_chiamante";
            try {
                run(s, oracle ? "CREATE OR REPLACE PROCEDURE " + inner + " IS BEGIN NULL; END;"
                        : "CREATE PROCEDURE " + schema + "." + inner + " AS SELECT 1");
                run(s, oracle ? "CREATE OR REPLACE PROCEDURE " + outer + " IS BEGIN " + inner + "; END;"
                        : "CREATE PROCEDURE " + schema + "." + outer + " AS EXEC " + schema + "." + inner);
                assertTrue(neighbours(s, schema, outer, false).contains(inner));
                assertTrue(neighbours(s, schema, inner, true).contains(outer));
            } finally {
                for (String name : List.of(outer, inner)) {
                    try {
                        run(s, "DROP PROCEDURE " + schema + "." + name);
                    } catch (RuntimeException ignored) {
                        // Non creata.
                    }
                }
            }
        }
    }

    private static List<String> neighbours(DatabaseSession s, String schema, String name, boolean users)
            throws Exception {
        MetaNode node = new MetaNode(MetaKind.PROCEDURE, name, null, schema, null, null, "", false);
        return CallMap.neighbours(node, s.metadata().dependencies(node).join(), users).stream().map(MetaNode::name)
                .toList();
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}
