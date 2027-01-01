package deer.client.sqltools.why;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class RowFunnelTest {
    private static RowFunnel.Query main(String sql) {
        return RowFunnel.of(sql, SqlFlavor.POSTGRESQL).getFirst();
    }

    @Test
    void scomponeJoinCondizioniEDistinct() {
        RowFunnel.Query q = main("SELECT DISTINCT a.id FROM a LEFT JOIN b ON b.a = a.id "
                + "WHERE a.x BETWEEN 1 AND 2 AND b.y = 'k' ORDER BY a.id;");
        assertEquals(List.of(RowFunnel.Kind.FROM, RowFunnel.Kind.OUTER_JOIN, RowFunnel.Kind.WHERE,
                RowFunnel.Kind.WHERE, RowFunnel.Kind.DISTINCT), q.steps().stream().map(RowFunnel.Step::kind).toList());
    }

    @Test
    void dichiaraCiOCheNonSaScomporre() {
        assertEquals(RowFunnel.Reason.SET_OPERATION, main("SELECT a FROM t UNION SELECT a FROM u").reason());
        assertEquals(RowFunnel.Reason.COMMA_JOIN, main("SELECT * FROM a, b").reason());
        assertEquals(RowFunnel.Reason.UNKNOWN_FUNCTION, main("SELECT * FROM a WHERE purge(a.id) = 1").reason());
        assertEquals(RowFunnel.Reason.WRITES, main("SELECT * INTO copia FROM a").reason());
        assertEquals(RowFunnel.Reason.RECURSIVE_CTE,
                main("WITH RECURSIVE r AS (SELECT 1 FROM a) SELECT * FROM r").reason());
    }

    @Test
    void apreLeCte() {
        List<RowFunnel.Query> queries = RowFunnel.of(
                "WITH x (k) AS (SELECT id FROM a WHERE id > 1) SELECT * FROM x", SqlFlavor.POSTGRESQL);
        assertEquals(2, queries.size());
        assertEquals("x", queries.get(1).name());
        assertEquals(2, queries.get(1).steps().size());
    }
}
