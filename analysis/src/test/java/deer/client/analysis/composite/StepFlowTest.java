package deer.client.analysis.composite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class StepFlowTest {

    @Test
    void variabili_e_condizioni() {
        Map<String, String> v = Map.of("n", "3", "male", "x'; DROP TABLE t");
        assertEquals("a3b", StepFlow.text("a${n}b", v, true));
        assertThrows(IllegalArgumentException.class, () -> StepFlow.text("${male}", v, true));
        assertThrows(IllegalArgumentException.class, () -> StepFlow.text("${manca}", v, false));
        assertTrue(StepFlow.holds("${n} > 2", false, v));
        assertFalse(StepFlow.holds("failed", false, v));
        assertTrue(StepFlow.holds("failed", true, v));
    }
}
