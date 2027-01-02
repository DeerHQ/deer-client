package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ExplainedArgumentException;
import org.junit.jupiter.api.Test;

class SqlServerDeadlocksTest {
    private static final String EVENT = """
            <event name="xml_deadlock_report" timestamp="2027-01-01T10:00:00.000Z"><data name="xml_report"><value>
            <deadlock><victim-list><victimProcess id="p1"/></victim-list><process-list>
            <process id="p1" spid="51" ecid="0" currentdbname="db"><executionStack><frame>unknown</frame>
            </executionStack><inputbuf>UPDATE b SET v = 1</inputbuf></process>
            <process id="p2" spid="51" ecid="2"/><process id="p3" spid="53"/></process-list>
            <resource-list><keylock hobtid="72057594" dbid="5" id="l1"><owner-list><owner id="p1" mode="X"/>
            </owner-list><waiter-list><waiter id="p3" mode="U"/></waiter-list></keylock>
            <exchangeEvent id="Pipe1"><owner-list/><waiter-list><waiter id="p2"/></waiter-list></exchangeEvent>
            </resource-list></deadlock></value></data></event>""";

    private final SqlServerDeadlocks deadlocks = new SqlServerDeadlocks();

    @Test
    void leggeProcessiRisorseEIlFileRiscrittoDiceLeStesseCose() {
        var report = deadlocks.parse(EVENT).getFirst();
        assertEquals(3, report.processes().size());
        assertEquals("UPDATE b SET v = 1", report.processes().getFirst().statement());
        assertEquals("hobtid 72057594", report.resources().getFirst().object());
        assertTrue(report.resources().getFirst().unresolved().isPresent());
        var again = deadlocks.parse(report.document()).getFirst();
        assertEquals(report.time(), again.time());
        assertEquals(report.processes(), again.processes());
        assertEquals(report.resources(), again.resources());
    }

    @Test
    void unFileRovinatoODiAltroTipoSiRifiuta() {
        for (String bad : new String[] {"<deadlock><process-list>", "<html/>", "ciao",
                "<!DOCTYPE d [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><deadlock>&e;</deadlock>"}) {
            assertThrows(ExplainedArgumentException.class, () -> deadlocks.parse(bad), bad);
        }
    }
}
