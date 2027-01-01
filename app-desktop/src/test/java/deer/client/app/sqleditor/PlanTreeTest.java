package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class PlanTreeTest {
    @Test
    void sqliteConIdEPadre() {
        List<List<Object>> rows = List.of(
                List.<Object>of(2, 0, 0, "SCAN o"),
                List.<Object>of(5, 0, 0, "SEARCH c USING INTEGER PRIMARY KEY (rowid=?)"),
                List.<Object>of(7, 0, 0, "USE TEMP B-TREE FOR GROUP BY"),
                List.<Object>of(9, 7, 0, "figlio"));
        List<PlanTree.Node> roots = PlanTree.parse(List.of("id", "parent", "notused", "detail"), rows);
        assertEquals(3, roots.size());
        assertEquals("SCAN o", roots.getFirst().operation());
        assertEquals("figlio", roots.get(2).children().getFirst().operation());
    }

    @Test
    void postgresqlConFrecceCostiERighe() {
        List<String> lines = List.of(
                "Hash Join  (cost=1.07..30.81 rows=1000 width=48) (actual time=0.1..0.5 rows=998 loops=1)",
                "  Hash Cond: (o.cliente_id = c.id)",
                "  ->  Seq Scan on ordini o  (cost=0.00..18.00 rows=1000 width=16)",
                "        Filter: (importo > 10)",
                "  ->  Hash  (cost=1.03..1.03 rows=3 width=40)",
                "        ->  Seq Scan on clienti c  (cost=0.00..1.03 rows=3 width=40)",
                "Planning Time: 0.1 ms");
        List<PlanTree.Node> roots = PlanTree.text(lines);
        assertEquals(2, roots.size());
        PlanTree.Node join = roots.getFirst();
        assertEquals("Hash Join", join.operation());
        assertEquals("30.81", join.cost());
        assertEquals("1000", join.rows());
        assertEquals("998", join.actualRows());
        assertEquals(List.of("Hash Cond: (o.cliente_id = c.id)"), join.details());
        assertEquals(2, join.children().size());
        assertEquals("Seq Scan on ordini o", join.children().getFirst().operation());
        assertEquals(List.of("Filter: (importo > 10)"), join.children().getFirst().details());
        assertEquals("Seq Scan on clienti c", join.children().get(1).children().getFirst().operation());
        assertEquals("Planning Time: 0.1 ms", roots.get(1).operation());
    }

    /** Il piano di PostgreSQL con una sola operazione, senza frecce. */
    @Test
    void postgresqlConUnNodoSolo() {
        List<PlanTree.Node> one = PlanTree.text(List.of(
                "Function Scan on generate_series  (cost=0.00..100.00 rows=10000 width=4)"));
        assertEquals(1, one.size());
        assertEquals("Function Scan on generate_series", one.getFirst().operation());
        assertEquals("100.00", one.getFirst().cost());
        assertEquals("10000", one.getFirst().rows());

        List<PlanTree.Node> measured = PlanTree.text(List.of(
                "Index Scan using t_id_idx on t  (cost=0.29..10.27 rows=43 width=8) "
                        + "(actual time=0.008..0.016 rows=42 loops=1)",
                "  Index Cond: (id < 100)",
                "  Buffers: shared hit=3",
                "Planning:",
                "  Buffers: shared hit=9 read=3",
                "Planning Time: 0.323 ms",
                "Execution Time: 0.030 ms"));
        assertEquals(List.of("Index Scan using t_id_idx on t", "Planning:", "Planning Time: 0.323 ms",
                "Execution Time: 0.030 ms"), measured.stream().map(PlanTree.Node::operation).toList());
        assertEquals("10.27", measured.getFirst().cost());
        assertEquals("42", measured.getFirst().actualRows());
        assertEquals(List.of("Index Cond: (id < 100)", "Buffers: shared hit=3"), measured.getFirst().details());
    }

    @Test
    void oracleDbmsXplan() {
        List<String> lines = List.of(
                "Plan hash value: 123",
                "",
                "--------------------------------------------------------------------------",
                "| Id  | Operation          | Name    | Rows  | Bytes | Cost (%CPU)| Time     |",
                "--------------------------------------------------------------------------",
                "|   0 | SELECT STATEMENT   |         |     3 |    39 |     3   (0)| 00:00:01 |",
                "|*  1 |  HASH JOIN         |         |     3 |    39 |     3   (0)| 00:00:01 |",
                "|   2 |   TABLE ACCESS FULL| CLIENTI |     3 |    12 |     2   (0)| 00:00:01 |",
                "|   3 |   TABLE ACCESS FULL| ORDINI  |     3 |    27 |     2   (0)| 00:00:01 |",
                "--------------------------------------------------------------------------");
        List<PlanTree.Node> roots = PlanTree.text(lines);
        assertEquals(1, roots.size());
        assertEquals("SELECT STATEMENT", roots.getFirst().operation());
        PlanTree.Node join = roots.getFirst().children().getFirst();
        assertEquals("HASH JOIN", join.operation());
        assertEquals(2, join.children().size());
        assertEquals("TABLE ACCESS FULL CLIENTI", join.children().getFirst().operation());
        assertEquals("3", join.rows());
        assertEquals("3   (0)", join.cost());
    }

    @Test
    void altriPianiDannoUnNodoPerRiga() {
        List<PlanTree.Node> roots = PlanTree.parse(List.of("id", "select_type", "table", "rows"),
                List.of(List.<Object>of(1, "SIMPLE", "t", 10)));
        assertEquals(1, roots.size());
        assertEquals("1 · SIMPLE · t", roots.getFirst().operation());
        assertEquals("10", roots.getFirst().rows());
        assertEquals(2, PlanTree.parse(List.of("plan"), List.of(List.<Object>of("a\nb"))).size());
    }

    @Test
    void conStatisticsProfileLeRigheVereNonFinisconoFraLeStimate() {
        var node = PlanTree.parse(List.of("Rows", "Executes", "StmtText", "NodeId", "Parent", "EstimateRows"),
                List.of(List.<Object>of(500, 1, "Table Scan", 1, 0, 3))).getFirst();
        assertEquals("3", node.rows());
        assertEquals("500", node.actualRows());
        assertEquals("⚠ ×167", node.deviation());
    }
}
