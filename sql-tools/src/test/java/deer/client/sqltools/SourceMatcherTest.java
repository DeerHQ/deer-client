package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class SourceMatcherTest {
    private static List<Integer> lines(String source, SqlFlavor flavor, boolean skipComments, boolean skipStrings) {
        return new SourceMatcher(new SourceMatcher.Options("sconto", false, true, false, skipComments, skipStrings))
                .find(source, flavor, () -> false).stream().map(SourceMatcher.Match::line).toList();
    }

    @Test
    void commentiETestiFraApiciSiPossonoEscludere() {
        String source = "-- sconto\nSELECT 'sconto'\nFROM t WHERE Sconto > 0 AND sconto_max = 1";
        assertEquals(List.of(1, 2, 3), lines(source, SqlFlavor.STANDARD, false, false));
        assertEquals(List.of(2, 3), lines(source, SqlFlavor.STANDARD, true, false));
        assertEquals(List.of(3), lines(source, SqlFlavor.STANDARD, true, true));
    }

    @Test
    void ilCorpoFraDollariECodice() {
        String source = "CREATE FUNCTION f() RETURNS int AS $function$\n -- sconto\n SELECT sconto FROM t\n"
                + "$function$ LANGUAGE sql";
        assertEquals(List.of(3), lines(source, SqlFlavor.POSTGRESQL, true, true));
    }
}
