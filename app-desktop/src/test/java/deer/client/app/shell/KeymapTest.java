package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class KeymapTest {

    @BeforeEach
    void prepara() {
        Keymap.clearForTests();
        Keymap.register("menu.save", "Salva", "File", Keymap.parse("Shortcut+S"));
        Keymap.register("menu.open", "Apri", "File", Keymap.parse("Shortcut+O"));
        Keymap.register("menu.tour", "Giro guidato", "Aiuto", null);
    }

    @AfterEach
    void pulisci() {
        Keymap.clearForTests();
    }

    @Test
    void senzaSceltaValeLaScorciatoiaPredefinita() {
        assertEquals(Keymap.parse("Shortcut+S"), Keymap.effective("menu.save"));
        assertNull(Keymap.effective("menu.tour"));
        assertFalse(Keymap.isCustom("menu.save"));
    }

    @Test
    void unaScorciatoiaCambiataSiUsaAncheAlPostoDellaPredefinita() {
        Keymap.set("menu.save", Keymap.parse("Shortcut+Alt+S"));
        assertEquals(Keymap.parse("Shortcut+Alt+S"), Keymap.effective("menu.save"));
        assertEquals(Keymap.parse("Shortcut+Alt+S"), Keymap.effectiveForDefault("Shortcut+S"));
        assertEquals(Keymap.parse("Shortcut+O"), Keymap.effectiveForDefault("Shortcut+O"));
        assertTrue(Keymap.isCustom("menu.save"));
    }

    @Test
    void togliereUnaScorciatoiaLaLasciaVuotaEAncheNellEditor() {
        Keymap.set("menu.save", null);
        assertNull(Keymap.effective("menu.save"));
        assertNull(Keymap.effectiveForDefault("Shortcut+S"));
        assertEquals(Map.of("menu.save", ""), Keymap.overrides());
    }

    @Test
    void rimettereLaPredefinitaTogliLaScelta() {
        Keymap.set("menu.save", Keymap.parse("Shortcut+Alt+S"));
        Keymap.set("menu.save", Keymap.parse("Shortcut+S"));
        assertFalse(Keymap.isCustom("menu.save"));
        Keymap.set("menu.open", null);
        Keymap.reset("menu.open");
        assertEquals(Keymap.parse("Shortcut+O"), Keymap.effective("menu.open"));
        Keymap.set("menu.open", null);
        Keymap.set("menu.save", null);
        Keymap.resetAll();
        assertEquals(Map.of(), Keymap.overrides());
    }

    @Test
    void unaCombinazioneGiaUsataSegnalaIlConflitto() {
        List<Keymap.Conflict> c = Keymap.conflicts("menu.tour", Keymap.parse("Shortcut+S"));
        assertEquals(1, c.size());
        assertEquals("menu.save", c.getFirst().id());
        assertTrue(Keymap.conflicts("menu.save", Keymap.parse("Shortcut+S")).isEmpty());
        assertTrue(Keymap.conflicts("menu.tour", Keymap.parse("Shortcut+Alt+G")).isEmpty());
        Keymap.set("menu.save", null);
        assertTrue(Keymap.conflicts("menu.tour", Keymap.parse("Shortcut+S")).isEmpty());
    }

    @Test
    void esportareEReimportareDannoLeStesseScorciatoie() {
        Keymap.set("menu.save", Keymap.parse("Shortcut+Alt+S"));
        Keymap.set("menu.open", null);
        String json = Keymap.export();
        Map<String, String> read = Keymap.parseExport(json);
        Keymap.resetAll();
        Keymap.load(read);
        assertEquals(Keymap.parse("Shortcut+Alt+S"), Keymap.effective("menu.save"));
        assertNull(Keymap.effective("menu.open"));
    }

    @Test
    void unFileDiScorciatoieNonValidoSiRifiutaELeVociSbagliateSiScartano() {
        assertThrows(IllegalArgumentException.class, () -> Keymap.parseExport("non è json"));
        assertThrows(IllegalArgumentException.class, () -> Keymap.parseExport("{\"format\":1}"));
        Map<String, String> read = Keymap.parseExport(
                "{\"format\":1,\"shortcuts\":{\"menu.save\":\"Shortcut+Alt+S\",\"menu.open\":\"Pippo+++\"}}");
        assertEquals(Map.of("menu.save", "Shortcut+Alt+S"), read);
    }

    @Test
    void laCatturaDeiTastiVuoleUnModificatoreTranneTastiFunzione() {
        assertEquals(new javafx.scene.input.KeyCodeCombination(KeyCode.K, KeyCombination.SHORTCUT_DOWN),
                KeyCapture.from(KeyCode.K, false, false, false, true, true));
        assertEquals(new javafx.scene.input.KeyCodeCombination(KeyCode.K, KeyCombination.SHORTCUT_DOWN),
                KeyCapture.from(KeyCode.K, false, true, false, false, false));
        assertNull(KeyCapture.from(KeyCode.K, false, false, false, false, false));
        assertNull(KeyCapture.from(KeyCode.SHIFT, true, false, false, false, false));
        assertNull(KeyCapture.from(KeyCode.ESCAPE, false, false, false, false, false));
        assertEquals(new javafx.scene.input.KeyCodeCombination(KeyCode.F5),
                KeyCapture.from(KeyCode.F5, false, false, false, false, false));
    }
}
