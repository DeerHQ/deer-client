package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CascadeDefaultTest {
    @Test
    void iPredefinitiScrittiSiLeggonoEDelleEspressioniNonSiSaNulla() {
        assertEquals(BigDecimal.ZERO, CascadeCount.literal("((0))"));
        assertEquals("a'b", CascadeCount.literal("'a''b'::character varying"));
        assertNull(CascadeCount.literal("nextval('s')"));
        assertNull(CascadeCount.literal(null));
    }
}
