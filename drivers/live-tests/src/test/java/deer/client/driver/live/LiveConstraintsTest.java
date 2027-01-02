package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.ConstraintSupport;
import deer.client.db.admin.ConstraintSupport.Constraint;
import deer.client.db.admin.ConstraintSupport.Kind;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Un {@code CHECK} con tre righe non valide le trova prima, si aggiunge dopo, e il suo stato si legge. */
@Tag(LiveEngine.TAG)
class LiveConstraintsTest {

    @Test
    void leRigheInViolazioneSiTrovanoELoStatoDelVincoloSiLegge() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            ConstraintSupport support = s.plugin().admin().constraints().orElse(null);
            assumeTrue(support != null, "niente da provare su " + engine.id());
            MetaNode made = new MetaNode(MetaKind.TABLE, "dc_vincoli", null, null, null, null, "", false);
            MetaNode table = made;
            LiveEngine.attempt(s, s.plugin().dropTableSql(made).replace(";", ""));
            try {
                run(s, "CREATE TABLE " + s.plugin().qualified(made) + " (n INTEGER)");
                table = s.tableInfo(made).join().orElseThrow().table();
                for (int n : new int[] {1, -1, -2, -3}) {
                    run(s, "INSERT INTO " + s.plugin().qualified(table) + " VALUES (" + n + ")");
                }
                String q = s.plugin().quoteIdentifier(s.tableInfo(made).join().orElseThrow().columns().getFirst().name());
                Constraint check = Constraint.added("dc_positivo", Kind.CHECK, List.of(), q + " > 0");
                List<String> queries = support.violationQueries(table, check);
                assertEquals(List.of(3), s.metadata().sampleRows(queries, 20).join().stream().map(List::size).toList());

                run(s, "DELETE FROM " + s.plugin().qualified(table) + " WHERE " + q + " < 0");
                run(s, support.addSql(table, check));
                Constraint added = read(s, support, table);
                assertTrue(added.enabled() && added.validated(), added.toString());

                if (support.disableSql(table, added).isPresent()) {
                    run(s, support.disableSql(table, added).get());
                    assertFalse(read(s, support, table).enabled());
                    run(s, "INSERT INTO " + s.plugin().qualified(table) + " VALUES (-1)");
                    run(s, support.enableSql(table, added, false).orElseThrow());
                    Constraint trusting = read(s, support, table);
                    assertTrue(trusting.enabled() && !trusting.validated(), trusting.toString());
                }
            } finally {
                LiveEngine.attempt(s, s.plugin().dropTableSql(table).replace(";", ""));
            }
        }
    }

    private static Constraint read(DatabaseSession s, ConstraintSupport support, MetaNode table) throws Exception {
        return s.metadata().constraints(support, table).join().constraints().stream()
                .filter(c -> c.kind() == Kind.CHECK).findFirst().orElseThrow();
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}
