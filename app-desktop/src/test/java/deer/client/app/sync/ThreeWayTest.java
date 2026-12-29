package deer.client.app.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.Settings;
import deer.client.app.sqleditor.ExecutionPreferences;
import deer.client.app.sqleditor.WritingPreferences;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ciò che l'utente cambia mentre il profilo si rilegge non si perde. */
class ThreeWayTest {
    private record Item(String key, int value) {}

    @Test
    void senzaModificheValeCioCheSiELetto() {
        assertEquals("letto", ThreeWay.pick("prima", "prima", "letto"));
        assertEquals(Map.of("b", 3), ThreeWay.map(Map.of("a", 1, "b", 2), Map.of("a", 1, "b", 2), Map.of("b", 3)));
        List<Item> before = List.of(new Item("a", 1), new Item("b", 2));
        List<Item> read = List.of(new Item("c", 3), new Item("a", 1), new Item("a", 9));
        assertEquals(read, ThreeWay.list(before, List.copyOf(before), read, Item::key));
    }

    @Test
    void leModificheDellUtenteVinconoEIlRestoArriva() {
        assertEquals("mio", ThreeWay.pick("prima", "mio", "letto"));
        // a cambiata da tutti e due, b tolta dall'utente, c nuova dal file, d nuova dell'utente, e tolta dal file.
        assertEquals(Map.of("a", 10, "c", 3, "d", 4), ThreeWay.map(Map.of("a", 1, "b", 2, "e", 5),
                Map.of("a", 10, "d", 4, "e", 5), Map.of("a", 7, "b", 2, "c", 3)));
        assertEquals(List.of(new Item("c", 3), new Item("a", 10), new Item("d", 4)), ThreeWay.list(
                List.of(new Item("a", 1)), List.of(new Item("d", 4), new Item("a", 10)),
                List.of(new Item("c", 3), new Item("a", 7)), Item::key));
    }

    @Test
    void ancheEsecuzioneEScritturaTengonoCioCheLUtenteHaCambiatoIntanto() {
        assertEquals(new ExecutionPreferences(5, 100_000, 567, 10, true), ProfileReload.merged(
                ExecutionPreferences.defaults(), new ExecutionPreferences(5, 100_000, 1000, 10, true),
                new ExecutionPreferences(9, 100_000, 567, 10, true)));
        var before = WritingPreferences.defaults();
        assertEquals(new WritingPreferences(true, false, List.of(), "both", true, true, "single"),
                ProfileReload.merged(before, new WritingPreferences(true, false, List.of(), "both", false, true,
                        "single"), new WritingPreferences(true, true, List.of(), "both", true, true, "single")));
    }

    @Test
    void lePreferenzeSiUnisconoCampoPerCampoEQuelleDelComputerRestano() {
        Settings before = Settings.defaults().normalized();
        Settings now = new Settings(before.theme(), before.language(), before.fetchSize(), 321,
                before.showSystemObjects(), 1234, before.height(), before.maximized(),
                before.navigatorDivider(), before.recentFiles(), "/qui/script", before.editor(), before.format(),
                before.results(), before.layout(), before.connections());
        Settings read = new Settings("dark", before.language(), before.fetchSize(), 999,
                before.showSystemObjects(), 50, before.height(), before.maximized(),
                before.navigatorDivider(), before.recentFiles(), "/altrove/script", before.editor(), before.format(),
                before.results(), before.layout(), before.connections());
        Settings merged = ProfileReload.merged(before, now, read);
        assertEquals("dark", merged.theme(), "il tema viene dal profilo");
        assertEquals(321, merged.pageSize(), "la pagina l'ha cambiata l'utente mentre si leggeva");
        assertEquals("/qui/script", merged.scriptsFolder());
        assertEquals(1234, merged.width());
    }
}
