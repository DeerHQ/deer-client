package deer.client.sqltools.rewrite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import org.junit.jupiter.api.Test;

class ScalarSubqueryRewriteTest {
    private static java.util.List<Rewrite> scalar(String sql) {
        return QueryRewrites.propose(sql, SqlFlavor.POSTGRESQL).stream()
                .filter(r -> r.kind() == Rewrite.Kind.SCALAR_TO_JOIN).toList();
    }

    @Test
    void ilConteggioSenzaRigheRestaZero() {
        String sql = "SELECT c.id, (SELECT COUNT(*) FROM o WHERE o.c = c.id) n FROM c WHERE c.id > 1";
        assertEquals("SELECT c.id, COALESCE(agg1.v, 0) n FROM c LEFT JOIN (SELECT o.c AS k, COUNT(*) AS v FROM o"
                + " GROUP BY o.c) agg1 ON agg1.k = c.id WHERE c.id > 1", scalar(sql).getFirst().apply(sql));
    }

    @Test
    void conAltreCondizioniOConLAsteriscoNonSiPropone() {
        assertTrue(scalar("SELECT (SELECT SUM(o.x) FROM o WHERE o.c = c.id AND o.x > 0) FROM c").isEmpty());
        assertTrue(scalar("SELECT *, (SELECT SUM(o.x) FROM o WHERE o.c = c.id) FROM c").isEmpty());
    }
}
