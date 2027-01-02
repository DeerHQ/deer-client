package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;

class IndexWriteCostTest {
    @Test
    void voceProfonditàEPagineSeguonoLaFormula() {
        var columns = List.of(new IndexWriteCost.Column(Types.INTEGER, "int", 10),
                new IndexWriteCost.Column(Types.NVARCHAR, "nvarchar", 20));
        var cost = IndexWriteCost.estimate(1_000_000, columns, 8192);
        assertEquals(26, cost.keyBytes());
        assertEquals(38, cost.entryBytes());
        assertEquals(194, cost.perPage());
        // 5155 foglie, 27 pagine sopra, una radice.
        assertEquals(3, cost.levels());
        assertEquals(54, cost.bytesAdded());
        assertEquals(1, IndexWriteCost.estimate(0, columns, 8192).levels());
    }
}
