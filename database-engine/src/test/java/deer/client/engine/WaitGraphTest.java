package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.LockWait;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WaitGraphTest {
    private static LockWait wait(String waiter, String blocker) {
        return new LockWait(waiter, blocker, null, null, null, -1);
    }

    @Test
    void unaCatenaDiTreHaLaPrimaInCima() {
        WaitGraph graph = new WaitGraph(List.of(wait("3", "2"), wait("2", "1")));
        assertEquals(List.of(new WaitGraph.Node("1",
                List.of(new WaitGraph.Node("2", List.of(new WaitGraph.Node("3", List.of())))))), graph.chains());
        assertEquals(Set.of("2", "3"), graph.blockedBy("1"));
    }

    @Test
    void unAnelloSiVedeSenzaGirareAVuoto() {
        WaitGraph graph = new WaitGraph(List.of(wait("1", "2"), wait("2", "1")));
        assertEquals(1, graph.chains().size());
        assertEquals(Set.of("1"), graph.blockedBy("2"));
    }
}
