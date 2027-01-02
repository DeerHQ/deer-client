package deer.client.sqltools.review;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PlanStatementTest {
    @Test
    void viaIntoELeVariabiliDiventanoParametri() {
        assertEquals("SELECT a FROM t WHERE id = :b1 AND t.p_id = 1",
                PlanStatement.of("SELECT a INTO v FROM t WHERE id = p_id AND t.p_id = 1;", Set.of("v", "P_ID"),
                        SqlFlavor.ORACLE).orElseThrow());
    }
}
