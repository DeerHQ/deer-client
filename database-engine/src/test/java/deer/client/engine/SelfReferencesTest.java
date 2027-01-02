package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class SelfReferencesTest {

    @Test
    void il_capo_prima_dei_sottoposti() {
        List<Object[]> rows = List.of(new Object[] {1, 2}, new Object[] {2, 3}, new Object[] {3, null});
        assertEquals(List.of(2, 1, 0), SelfReferences.parentsFirst(rows, List.of(1), List.of(0)));
    }
}
