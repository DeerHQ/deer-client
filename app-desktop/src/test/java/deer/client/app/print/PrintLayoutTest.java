package deer.client.app.print;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

class PrintLayoutTest {
    @Test
    void intervalloDiPagine() {
        assertEquals(List.of(0, 1, 2, 4), PrintOptions.range("1-3, 5", 9));
        assertEquals(List.of(1, 2), PrintOptions.range("2-", 3));
        assertThrows(IllegalArgumentException.class, () -> PrintOptions.range("7", 3));
        assertThrows(IllegalArgumentException.class, () -> PrintOptions.range("3-1", 3));
    }

    @Test
    void ilTaglioCadeNelloSpazioVuoto() {
        boolean[] occupied = new boolean[25];
        java.util.Arrays.fill(occupied, true);
        occupied[8] = false;
        assertEquals(List.of(0, 8, 18, 25), DiagramPages.cuts(occupied, 10));
    }
}
