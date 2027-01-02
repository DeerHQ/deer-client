package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProtectedParametersTest {
    @Test
    void iValoriDiventanoParametriELeEspressioniRestano() {
        ProtectedParameters bound = ProtectedParameters.of("SELECT * FROM t WHERE a = :a AND b = :b AND c = :c AND d = :d",
                SqlFlavor.STANDARD, Map.of("a", ParamValue.string("D'Amico"), "b", ParamValue.raw("-3"),
                        "c", ParamValue.nullValue(), "d", ParamValue.raw("GETDATE()")));
        assertEquals("SELECT * FROM t WHERE a = ? AND b = ? AND c = ? AND d = GETDATE()", bound.sql());
        assertEquals(Arrays.asList("D'Amico", "-3", null), bound.values());
    }
}
