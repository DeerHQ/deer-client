package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TabMenuTest {
    @Test
    void ilNomeSceltoNonNascondeIlFile() {
        assertEquals("• paghe (a.sql)", TabMenu.title("a.sql", "paghe", true, true));
        assertEquals("bozza", TabMenu.title("Script 1", "bozza", false, false));
        assertEquals("a.sql", TabMenu.title("a.sql", "", true, false));
    }
}
