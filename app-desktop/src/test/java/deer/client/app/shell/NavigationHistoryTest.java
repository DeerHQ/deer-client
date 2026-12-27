package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class NavigationHistoryTest {
    private final Set<String> open = new HashSet<>(Set.of("a", "b", "c", "d"));

    private NavigationHistory<String> visited(String... items) {
        NavigationHistory<String> h = new NavigationHistory<>(10);
        for (String i : items) {
            h.visit(i);
        }
        return h;
    }

    @Test
    void indietroEAvantiRipercorronoLeVisite() {
        NavigationHistory<String> h = visited("a", "b", "c");
        assertEquals(Optional.of("b"), h.back(open::contains));
        assertEquals(Optional.of("a"), h.back(open::contains));
        assertEquals(Optional.empty(), h.back(open::contains));
        assertEquals(Optional.of("b"), h.forward(open::contains));
        assertEquals(Optional.of("c"), h.forward(open::contains));
        assertFalse(h.canGoForward());
    }

    @Test
    void unaVisitaNuovaCancellaIlFuturo() {
        NavigationHistory<String> h = visited("a", "b", "c");
        h.back(open::contains);
        h.visit("d");
        assertFalse(h.canGoForward());
        assertEquals(Optional.of("b"), h.back(open::contains));
    }

    @Test
    void leSchedeChiuseSiSaltano() {
        NavigationHistory<String> h = visited("a", "b", "c");
        open.remove("b");
        assertEquals(Optional.of("a"), h.back(open::contains));
    }

    @Test
    void leSchedeTolteSpariscono() {
        NavigationHistory<String> h = visited("a", "b", "a", "c");
        h.remove("a");
        assertEquals(Optional.of("b"), h.back(open::contains));
        assertFalse(h.canGoBack());
    }

    @Test
    void laSelezioneChiestaDallaCronologiaNonSiRegistra() {
        NavigationHistory<String> h = visited("a", "b");
        Optional<String> prev = h.back(open::contains);
        h.quietly(() -> h.visit(prev.orElseThrow()));
        assertTrue(h.canGoForward());
        assertEquals(Optional.of("a"), h.current());
    }

    @Test
    void visitareDueVolteLaStessaSchedaNonDuplica() {
        NavigationHistory<String> h = visited("a", "a", "b", "b");
        assertEquals(Optional.of("a"), h.back(open::contains));
        assertFalse(h.canGoBack());
    }

    @Test
    void laCronologiaHaUnLimite() {
        NavigationHistory<Integer> h = new NavigationHistory<>(3);
        for (int i = 0; i < 10; i++) {
            h.visit(i);
        }
        int steps = 0;
        while (h.back(x -> true).isPresent()) {
            steps++;
        }
        assertEquals(3, steps);
    }
}
