package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.input.KeyCombination;
import org.junit.jupiter.api.Test;

class ShortcutListTest {
    private static MenuItem item(String text, String key) {
        MenuItem i = new MenuItem(text);
        if (key != null) {
            i.setAccelerator(KeyCombination.keyCombination(key));
        }
        return i;
    }

    /** Menu e voci senza nodi grafici: nei test il toolkit di JavaFX non è avviato. */
    private static List<Menu> menus() {
        Menu recent = new Menu("Recenti");
        recent.getItems().add(item("Svuota", "Shortcut+Alt+R"));
        Menu file = new Menu("File");
        file.getItems().addAll(item("Salva", "Shortcut+S"), item("Esporta", null), recent);
        Menu edit = new Menu("Modifica");
        edit.getItems().addAll(item("Copia", "Shortcut+C"), item("Preferenze", "Shortcut+Comma"));
        Menu window = new Menu("Finestra");
        window.getItems().add(item("Preferenze", "Shortcut+Comma"));
        return List.of(file, edit, window);
    }

    @Test
    void raccoglieSoloLeVociConScorciatoiaAncheNeiSottomenu() {
        List<ShortcutList.Entry> entries = ShortcutList.collect(menus());
        assertEquals(List.of("Salva", "Svuota", "Copia", "Preferenze", "Preferenze"),
                entries.stream().map(ShortcutList.Entry::command).toList());
        assertEquals("File › Recenti", entries.get(1).menu());
        assertEquals(KeyCombination.keyCombination("Shortcut+S"), entries.getFirst().key());
    }

    @Test
    void laStessaVoceInDueMenuNonEUnDoppione() {
        assertTrue(ShortcutList.duplicates(ShortcutList.collect(menus())).isEmpty());
    }

    @Test
    void dueVociConLaStessaCombinazioneSonoUnDoppione() {
        Menu m = new Menu("M");
        m.getItems().addAll(item("Uno", "Shortcut+K"), item("Due", "Shortcut+K"), item("Tre", "Shortcut+J"));
        Map<KeyCombination, List<ShortcutList.Entry>> dup = ShortcutList.duplicates(ShortcutList.collect(List.of(m)));
        assertEquals(1, dup.size());
        assertEquals(2, dup.get(KeyCombination.keyCombination("Shortcut+K")).size());
    }

    @Test
    void laRicercaGuardaComandoMenuECombinazione() {
        ShortcutList.Entry e = ShortcutList.collect(menus()).getFirst();
        assertTrue(ShortcutList.matches(e, "", k -> "Ctrl+S"));
        assertTrue(ShortcutList.matches(e, "salva", k -> "Ctrl+S"));
        assertTrue(ShortcutList.matches(e, "file ctrl+s", k -> "Ctrl+S"));
        assertFalse(ShortcutList.matches(e, "copia", k -> "Ctrl+S"));
    }

    @Test
    void laRicercaTrovaAncheIComandiSenzaTastoESiFermaSoloSuQuelliDiversi() {
        ShortcutList.Entry none = new ShortcutList.Entry("File", "Nuovo notebook SQL", null);
        ShortcutList.Entry f1 = new ShortcutList.Entry("Aiuto", "Manuale", KeyCombination.keyCombination("F1"));
        assertEquals(List.of(none), found(List.of(none, f1), "sql"));
        assertEquals(List.of(none), found(List.of(none, f1), "file notebook"));
        assertEquals(List.of(f1), found(List.of(none, f1), "f1"));
        assertEquals(List.of(), found(List.of(none, f1), "null"));
        // «Togli» lascia la voce senza tasto: non si trova più con quello, ma con il nome sì.
        ShortcutList.Entry cleared = new ShortcutList.Entry(f1.menu(), f1.command(), null);
        assertEquals(List.of(), found(List.of(none, cleared), "f1"));
        assertEquals(List.of(cleared), found(List.of(none, cleared), "manuale"));
    }

    private static List<ShortcutList.Entry> found(List<ShortcutList.Entry> entries, String query) {
        return entries.stream().filter(e -> ShortcutList.matches(e, query, KeyCombination::getName)).toList();
    }
}
