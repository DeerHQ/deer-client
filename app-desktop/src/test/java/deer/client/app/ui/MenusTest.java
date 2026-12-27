package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MenusTest {

    @Test
    void togliSoloISeparatoriInPiù() {
        assertEquals("a-b", tidy("a-b"));
        assertEquals("a-b", tidy("--a---b--"));
        assertEquals("ab", tidy("-ab-"));
        assertEquals("", tidy("--"));
        assertEquals("", tidy(""));
    }

    /** Un carattere per voce; «-» è un separatore. */
    private static String tidy(String menu) {
        List<String> items = new ArrayList<>(menu.isEmpty() ? List.of() : List.of(menu.split("")));
        Menus.tidy(items, "-"::equals);
        return String.join("", items);
    }
}
