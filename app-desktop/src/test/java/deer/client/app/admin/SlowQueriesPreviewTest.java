package deer.client.app.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Il testo di una query nella tabella «Query lente». */
class SlowQueriesPreviewTest {
    @Test
    void unaQueryCortaStaSuUnaRiga() {
        assertEquals("SELECT a FROM t", SlowQueriesPane.preview("SELECT a\n  FROM t\n"));
        assertEquals("", SlowQueriesPane.preview(""));
    }

    @Test
    void unaQueryLungaDiceCheContinua() {
        String shown = SlowQueriesPane.preview("SELECT " + "x".repeat(2000) + " FROM t");
        assertTrue(shown.endsWith("x…") && shown.length() < 600, shown);
    }
}
