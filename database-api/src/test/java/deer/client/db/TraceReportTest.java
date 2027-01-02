package deer.client.db;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class TraceReportTest {

    @Test
    void iTotaliSonoQuelliDelFile() {
        TraceReport r = TraceReport.of(List.of(
                "PARSING IN CURSOR #7 len=18 dep=0 uid=1 oct=3 lid=1 tim=1 hv=1 ad='a' sqlid='abc'",
                "select * from dual", "END OF STMT",
                "PARSE #7:c=10,e=20,p=0,cr=1,cu=0,mis=1,r=0,dep=0,og=1,plh=0,tim=2",
                "EXEC #7:c=1,e=2,p=0,cr=0,cu=0,mis=0,r=0,dep=0,og=1,plh=0,tim=3",
                "WAIT #7: nam='db file sequential read' ela= 500 file#=1 tim=4",
                "FETCH #7:c=5,e=7,p=2,cr=3,cu=1,mis=0,r=1,dep=0,og=1,plh=0,tim=5",
                "STAT #7 id=1 cnt=1 pid=0 pos=1 obj=1 op='TABLE ACCESS FULL DUAL'"));
        var s = r.statements().getFirst();
        assertEquals(1, s.executions);
        assertEquals(16, s.cpu);
        assertEquals(29, s.elapsed);
        assertEquals(5, s.buffers);
        assertEquals(2, s.disk);
        assertEquals(1, s.rows);
        assertEquals(500, s.waited);
        assertEquals("TABLE ACCESS FULL DUAL  (1)", s.plan());
    }
}
