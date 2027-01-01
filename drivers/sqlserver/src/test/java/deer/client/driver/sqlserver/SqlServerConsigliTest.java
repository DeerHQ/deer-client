package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.IndexDef;
import deer.client.db.advisor.IndexSuggestion;
import deer.client.db.advisor.MissingIndex;
import deer.client.db.advisor.MissingIndexes;
import deer.client.db.advisor.PlanStep;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlServerConsigliTest {
    private final SqlServerPlugin plugin = new SqlServerPlugin();

    private static MissingIndex asked(List<String> equality, List<String> inequality, List<String> included) {
        return new MissingIndex(SqlServerAdvisorPlan.table("dbo", "ordini"), equality, inequality, included, 5, 40);
    }

    @Test
    void treSuggerimentiSovrappostiDiventanoUnaProposta() {
        List<IndexSuggestion> out = MissingIndexes.merge(plugin, new SqlServerPlans(plugin), List.of(
                asked(List.of("cliente"), List.of(), List.of()),
                asked(List.of("stato", "cliente"), List.of(), List.of("totale")),
                asked(List.of("cliente"), List.of("stato"), List.of())), t -> List.of());
        assertEquals(1, out.size());
        assertEquals(List.of("cliente", "stato"), out.getFirst().keys());
        assertEquals(3, out.getFirst().covers().size());
        assertEquals(15, out.getFirst().uses());
        assertTrue(out.getFirst().script().contains("INCLUDE"));
    }

    @Test
    void unIndiceEsistenteNonSiDoppiaESiEstende() {
        List<IndexDef> existing = List.of(new IndexDef("ix_cliente", false, List.of("cliente")));
        IndexSuggestion covered = MissingIndexes.merge(plugin, new SqlServerPlans(plugin),
                List.of(asked(List.of("cliente"), List.of(), List.of())), t -> existing).getFirst();
        assertEquals("ix_cliente", covered.coveredBy());
        assertEquals("", covered.script());
        IndexSuggestion longer = MissingIndexes.merge(plugin, new SqlServerPlans(plugin),
                List.of(asked(List.of("cliente"), List.of("data"), List.of())), t -> existing).getFirst();
        assertEquals("ix_cliente", longer.extended());
        assertTrue(longer.script().contains("DROP_EXISTING"));
    }

    @Test
    void ilPianoXmlDaAvvisiEIndiciMancanti() throws SQLException {
        PlanStep plan = SqlServerAdvisorPlan.read("<ShowPlanXML><QueryPlan><MissingIndexes>"
                + "<MissingIndexGroup Impact=\"90\"><MissingIndex Schema=\"[dbo]\" Table=\"[ordini]\">"
                + "<ColumnGroup Usage=\"EQUALITY\"><Column Name=\"[cliente]\"/></ColumnGroup></MissingIndex>"
                + "</MissingIndexGroup></MissingIndexes><Warnings><PlanAffectingConvert ConvertIssue=\"Seek Plan\" "
                + "Expression=\"CONVERT_IMPLICIT(x)\"/></Warnings><RelOp PhysicalOp=\"Table Scan\" "
                + "EstimateRows=\"10\" EstimatedTotalSubtreeCost=\"2\"><TableScan>"
                + "<Object Schema=\"[dbo]\" Table=\"[ordini]\"/></TableScan></RelOp></QueryPlan></ShowPlanXML>");
        assertEquals(PlanStep.Kind.FULL_SCAN, plan.kind());
        assertEquals("ordini", plan.table());
        assertEquals(1, plan.warnings().size());
        assertEquals(List.of("cliente"), plan.missingIndexes().getFirst().equality());
    }
}
