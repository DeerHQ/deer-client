package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.db.plan.PlanFile;
import deer.client.db.plan.PlanNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlServerPlanReaderTest {
    private static final String XML = "<ShowPlanXML><BatchSequence><Batch><Statements><StmtSimple><QueryPlan>"
            + "<RelOp PhysicalOp=\"Filter\" EstimateRows=\"3\"><RunTimeInformation>"
            + "<RunTimeCountersPerThread ActualRows=\"40\" ActualExecutions=\"1\"/></RunTimeInformation><Filter>"
            + "<Predicate><ScalarOperator ScalarString=\"[nome]='segreto' AND [id]&gt;(41)\"/></Predicate>"
            + "<RelOp PhysicalOp=\"Table Scan\" EstimateRows=\"100\"><TableScan/></RelOp>"
            + "</Filter></RelOp></QueryPlan></StmtSimple></Statements></Batch></BatchSequence></ShowPlanXML>";

    private final SqlServerPlanReader reader = new SqlServerPlanReader();

    @Test
    void leggeRigheVereStimateEFiglie() {
        PlanNode root = reader.readFile(XML).orElseThrow().getFirst();
        assertEquals(3, root.metrics().estimatedRows());
        assertEquals(40, root.metrics().actualRows());
        assertEquals("Table Scan", root.children().getFirst().operation());
        assertNull(root.children().getFirst().metrics().actualRows());
    }

    @Test
    void ilFileSalvatoSiRiapreUgualeESenzaValoriNonLiContiene() {
        List<PlanNode> roots = reader.readFile(XML).orElseThrow();
        PlanFile file = new PlanFile("p", "", "c", "", "SELECT * FROM t WHERE nome = 'segreto' AND id > 41", roots,
                XML);
        assertEquals(file, PlanFile.read(file.write()));
        String stripped = file.withoutValues().write();
        assertFalse(stripped.contains("segreto"));
        assertFalse(stripped.contains("41"));
    }

    @Test
    void unFileNonValidoDaUnErrore() {
        assertThrows(IllegalArgumentException.class, () -> reader.readFile("<ShowPlanXML><a>"));
        assertThrows(IllegalArgumentException.class, () -> PlanFile.read("<!DOCTYPE x><x/>"));
    }
}
