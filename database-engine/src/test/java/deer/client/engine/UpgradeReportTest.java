package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class UpgradeReportTest {
    @Test
    void confrontaSenzaGuardareLaRiga() {
        var old = List.of(row("A", "1"), row("B", "2"));
        var now = List.of(row("A", "9"), row("C", "3"));
        var c = UpgradeReport.compare(old, UpgradeReport.read(UpgradeReport.write(now)));
        assertEquals(1, c.remaining().size());
        assertEquals("C", c.added().getFirst().get(2));
        assertEquals("B", c.resolved().getFirst().get(2));
    }

    private static List<String> row(String name, String line) {
        return List.of("BLOCK", "O", name, "VIEW", line, "F", "R", "S");
    }
}
