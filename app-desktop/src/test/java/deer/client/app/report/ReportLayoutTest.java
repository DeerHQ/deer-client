package deer.client.app.report;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class ReportLayoutTest {
    @Test
    void subtotaliETotale() {
        List<List<String>> out = ReportLayout.rows(List.of("a", "n"),
                List.of(List.of("x", "1"), List.of("y", "5"), List.of("x", "2")), List.of("a"), List.of("n"), "Tot");
        assertEquals(List.of("Tot x", "3"), out.get(2));
        assertEquals(List.of("Tot", "8"), out.getLast());
    }
}
