package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PlanGraphTest {
    /** Operazione, righe e legame col padre, nell'ordine dell'albero. */
    private static List<String> tree(List<PlanTree.Node> nodes, String parent) {
        List<String> out = new ArrayList<>();
        for (PlanTree.Node n : nodes) {
            out.add(parent + ">" + n.operation() + "|" + n.rows() + "|" + n.actualRows());
            out.addAll(tree(n.children(), n.operation()));
        }
        return out;
    }

    private static List<String> diagram(List<PlanTree.Node> nodes) {
        return PlanGraph.of(List.of(nodes)).boxes().stream()
                .map(b -> (b.parent() == null ? "" : b.parent().node().operation()) + ">" + b.node().operation() + "|"
                        + b.node().rows() + "|" + b.node().actualRows())
                .toList();
    }

    @Test
    void ilDiagrammaHaLeOperazioniELegamiDellAlberoPerOgniForma() {
        List<List<PlanTree.Node>> plans = List.of(
                // PostgreSQL, MySQL e DuckDB a frecce
                PlanTree.text(List.of("Hash Join  (cost=1.00..9.00 rows=10 width=4)", "  Hash Cond: (a.id = b.id)",
                        "  ->  Seq Scan on a  (cost=0.00..2.00 rows=100 width=4)",
                        "  ->  Hash  (cost=0.00..1.00 rows=5 width=4)",
                        "        ->  Seq Scan on b  (cost=0.00..1.00 rows=5 width=4)")),
                // SQLite
                PlanTree.parse(List.of("id", "parent", "detail"),
                        List.of(List.of(2, 0, "SCAN a"), List.of(3, 2, "SEARCH b"))),
                // SQL Server
                PlanTree.parse(List.of("StmtText", "NodeId", "Parent", "EstimateRows", "TotalSubtreeCost"),
                        List.of(List.of("SELECT", 1, 0, 5, 2.5), List.of("Clustered Index Scan", 2, 1, 5, 2.0))),
                // Oracle
                PlanTree.text(List.of("| Id | Operation | Name | Rows | Cost |", "| 0 | SELECT STATEMENT | | 10 | 5 |",
                        "| 1 |  TABLE ACCESS FULL | T | 10 | 5 |")));
        for (List<PlanTree.Node> plan : plans) {
            assertEquals(tree(plan, ""), diagram(plan));
        }
    }

    @Test
    void sqlServerDistingueRigheStimateEVereESegnalaGliAvvisi() {
        List<PlanTree.Node> plan = PlanTree.parse(
                List.of("Rows", "Executes", "StmtText", "NodeId", "Parent", "EstimateRows", "Warnings", "DefinedValues"),
                List.of(List.of(5000, 1, "Table Scan", 1, 0, 3, "NO STATS: [t].[a]", "CONVERT_IMPLICIT(int,[a],0)")));
        assertEquals("3", plan.getFirst().rows());
        assertEquals("5000", plan.getFirst().actualRows());
        assertEquals(Set.of(PlanGraph.Warning.BAD_ESTIMATE, PlanGraph.Warning.NO_STATISTICS,
                PlanGraph.Warning.CONVERSION), PlanGraph.of(List.of(plan)).boxes().getFirst().warnings());
    }

    @Test
    void dueIstruzioniHannoIlLoroPesoELaPiuCostosaSiTrova() {
        PlanGraph g = PlanGraph.of(List.of(
                PlanTree.text(List.of("Seq Scan on a  (cost=0.00..1.00 rows=1 width=4)")),
                PlanTree.text(List.of("Sort  (cost=0.00..3.00 rows=1 width=4)",
                        "  Sort Method: external merge  Disk: 2048kB",
                        "  ->  Seq Scan on b  (cost=0.00..0.50 rows=1 width=4)"))));
        assertEquals(0.25, g.statements().get(0).weight().orElseThrow(), 1e-9);
        assertEquals(0.75, g.statements().get(1).weight().orElseThrow(), 1e-9);
        assertEquals("Sort", g.boxes().stream().filter(PlanGraph.Box::costliest).findFirst().orElseThrow()
                .node().operation());
        assertTrue(g.boxes().get(1).warnings().contains(PlanGraph.Warning.SPILL));
        assertEquals(2, g.find("seq scan on b", -1));
        assertEquals(0, g.find("seq scan", 2));
    }
}
