package deer.client.analysis.sizing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.admin.SizeSource.Layout;
import org.junit.jupiter.api.Test;

class SizeEstimateTest {
    @Test
    void pagineRiempimentoELob() {
        var layout = new Layout(1000, 0, 0, 0);
        var full = new SizeEstimate.Assumptions(100, 10, 2, 100, 100, 0);
        assertEquals(120, full.rowsLater());
        assertEquals(10_000, SizeEstimate.table(layout, 100, 100, full));
        assertEquals(20_000, SizeEstimate.table(layout, 100, 100,
                new SizeEstimate.Assumptions(100, 0, 0, 50, 100, 0)));
        assertEquals(10_100, SizeEstimate.table(layout, 100, 100,
                new SizeEstimate.Assumptions(100, 0, 0, 100, 50, 51)));
    }
}
