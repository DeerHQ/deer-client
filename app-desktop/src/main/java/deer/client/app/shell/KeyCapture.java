package deer.client.app.shell;

import java.util.ArrayList;
import java.util.List;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;

/**
 * Trasforma un tasto premuto nella combinazione da salvare. Il tasto dei
 * comandi del sistema (Cmd su macOS, Ctrl altrove) diventa {@code Shortcut},
 * così la scorciatoia resta giusta su ogni sistema.
 */
public final class KeyCapture {
    private KeyCapture() {}

    /**
     * La combinazione del tasto, o {@code null} se non può essere una
     * scorciatoia: un modificatore da solo, o un tasto che scrive (lettera,
     * cifra, spazio) senza Ctrl, Cmd o Alt.
     *
     * @param mac vero su macOS, dove il tasto dei comandi è Cmd
     */
    public static KeyCombination from(KeyCode code, boolean shift, boolean control, boolean alt, boolean meta,
            boolean mac) {
        if (code == null || code == KeyCode.UNDEFINED || code.isModifierKey()) {
            return null;
        }
        boolean shortcut = mac ? meta : control;
        boolean otherControl = mac && control;
        boolean otherMeta = !mac && meta;
        boolean command = shortcut || otherControl || otherMeta || alt;
        if (!command && !code.isFunctionKey() && !code.isNavigationKey() && code != KeyCode.ESCAPE
                && code != KeyCode.DELETE && code != KeyCode.INSERT) {
            return null;
        }
        if (!command && code == KeyCode.ESCAPE) {
            // Esc chiude finestre e menu: da solo non si può prendere.
            return null;
        }
        List<KeyCombination.Modifier> mods = new ArrayList<>();
        if (shortcut) {
            mods.add(KeyCombination.SHORTCUT_DOWN);
        }
        if (otherControl) {
            mods.add(KeyCombination.CONTROL_DOWN);
        }
        if (otherMeta) {
            mods.add(KeyCombination.META_DOWN);
        }
        if (alt) {
            mods.add(KeyCombination.ALT_DOWN);
        }
        if (shift) {
            mods.add(KeyCombination.SHIFT_DOWN);
        }
        return new KeyCodeCombination(code, mods.toArray(KeyCombination.Modifier[]::new));
    }
}
