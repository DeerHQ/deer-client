package deer.client.analysis.deadlock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.deadlock.DeadlockReport;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DeadlocksTest {
    private static DeadlockReport report(String time, String first, String second) {
        var a = new DeadlockReport.Process(first, "51", 0, true, "db", "UPDATE b SET v = 1", "", "", "", "", "");
        var b = new DeadlockReport.Process(second, "52", 0, false, "db", "UPDATE a SET v = 2", "", "", "", "", "");
        return new DeadlockReport(time, List.of(a, b), List.of(resource("a", first, second),
                resource("b", second, first)), "");
    }

    private static DeadlockReport.Resource resource(String table, String owner, String waiter) {
        return new DeadlockReport.Resource("lock" + table + owner, "keylock", table, "pk", Optional.empty(),
                List.of(new DeadlockReport.Lock(owner, "X")), List.of(new DeadlockReport.Lock(waiter, "U")));
    }

    @Test
    void treVolteLoStessoDeadlockFaUnGruppoSolo() {
        var groups = Deadlocks.group(List.of(report("2027-01-01", "p1", "p2"), report("2027-01-03", "p3", "p4"),
                report("2027-01-02", "p5", "p6")));
        assertEquals(1, groups.size());
        assertEquals(3, groups.getFirst().cases().size());
        assertEquals("2027-01-01", groups.getFirst().first());
        assertEquals("2027-01-03", groups.getFirst().last());
        assertTrue(Deadlocks.remedies(groups.getFirst().latest()).contains(Deadlocks.Remedy.SAME_ORDER));
    }
}
