package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.I18n;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class KeyTextTest {
    private static final KeyCombination PREVIOUS = new KeyCodeCombination(KeyCode.PAGE_UP,
            KeyCombination.CONTROL_DOWN);

    @AfterEach
    void italiano() {
        I18n.init("it");
    }

    @Test
    void iNomiDeiTastiSonoNellaLinguaDellApp() {
        assertEquals("Ctrl+PagSu", in("it", "Ctrl+Page Up"));
        assertEquals("Ctrl+PagGiù", in("it", "Shortcut+Page Down"));
        assertEquals("Ctrl+Alt+Maiusc+Invio", in("it", "Shift+Shortcut+Alt+Enter"));
        assertEquals("Ctrl+Page Up", in("en", "Ctrl+Page Up"));
        assertEquals("Ctrl+RePág", in("es", "Ctrl+Page Up"));
        assertEquals("Ctrl+Maj+Entrée", in("fr", "Shortcut+Shift+Enter"));
        assertEquals("Strg+Umschalt+Bild-ab", in("de", "Ctrl+Shift+Page Down"));
        assertEquals("Alt+Esquerda", in("pt", "Alt+Left"));
    }

    @Test
    void lettereSegniETastiFunzioneRestanoComeSono() {
        assertEquals("Ctrl+S", in("it", "Shortcut+S"));
        assertEquals("Ctrl+,", in("it", "Shortcut+Comma"));
        assertEquals("Maiusc+F3", in("it", "Shift+F3"));
    }

    @Test
    void suMacOsCiSonoISimboli() {
        I18n.init("it");
        assertEquals("⇧⌘F", KeyText.of(KeyCombination.keyCombination("Shortcut+Shift+F"), true));
        assertEquals("⌃⇞", KeyText.of(PREVIOUS, true));
        assertEquals("⌥⌘↩", KeyText.of(KeyCombination.keyCombination("Shortcut+Alt+Enter"), true));
    }

    private static String in(String language, String key) {
        I18n.init(language);
        return KeyText.of(KeyCombination.keyCombination(key), false);
    }
}
