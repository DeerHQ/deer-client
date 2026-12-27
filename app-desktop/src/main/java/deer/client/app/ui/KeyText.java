package deer.client.app.ui;

import deer.client.app.I18n;
import java.util.Locale;
import javafx.scene.input.KeyCharacterCombination;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;

/**
 * Come si scrive una scorciatoia: con i nomi dei tasti nella lingua dell'app,
 * quelli del manuale («Ctrl+Maiusc+PagSu»), e su macOS con i simboli
 * («⇧⌘F»). Si usa al posto di {@link KeyCombination#getDisplayText()}, che dà
 * sempre i nomi inglesi.
 */
public final class KeyText {
    private static final boolean MAC = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("mac");

    private KeyText() {}

    /** La combinazione come si mostra su questo sistema. */
    public static String of(KeyCombination k) {
        return of(k, MAC);
    }

    static String of(KeyCombination k, boolean mac) {
        StringBuilder out = new StringBuilder();
        boolean shortcut = k.getShortcut() == KeyCombination.ModifierValue.DOWN;
        if (k.getControl() == KeyCombination.ModifierValue.DOWN || shortcut && !mac) {
            out.append(mac ? "⌃" : I18n.t("key.ctrl") + "+");
        }
        if (k.getAlt() == KeyCombination.ModifierValue.DOWN) {
            out.append(mac ? "⌥" : I18n.t("key.alt") + "+");
        }
        if (k.getShift() == KeyCombination.ModifierValue.DOWN) {
            out.append(mac ? "⇧" : I18n.t("key.shift") + "+");
        }
        if (k.getMeta() == KeyCombination.ModifierValue.DOWN || shortcut && mac) {
            out.append(mac ? "⌘" : "Meta+");
        }
        if (k instanceof KeyCodeCombination c) {
            out.append(name(c.getCode(), mac));
        } else if (k instanceof KeyCharacterCombination c) {
            out.append(c.getCharacter());
        }
        return out.toString();
    }

    private static String name(KeyCode code, boolean mac) {
        return switch (code) {
            case PAGE_UP -> mac ? "⇞" : I18n.t("key.pageUp");
            case PAGE_DOWN -> mac ? "⇟" : I18n.t("key.pageDown");
            case HOME -> mac ? "↖" : I18n.t("key.home");
            case END -> mac ? "↘" : I18n.t("key.end");
            case INSERT -> I18n.t("key.insert");
            case DELETE -> mac ? "⌦" : I18n.t("key.delete");
            case BACK_SPACE -> mac ? "⌫" : I18n.t("key.backspace");
            case ENTER -> mac ? "↩" : I18n.t("key.enter");
            case ESCAPE -> mac ? "⎋" : "Esc";
            case TAB -> mac ? "⇥" : "Tab";
            case SPACE -> I18n.t("key.space");
            case UP -> mac ? "↑" : I18n.t("key.up");
            case DOWN -> mac ? "↓" : I18n.t("key.down");
            case LEFT -> mac ? "←" : I18n.t("key.left");
            case RIGHT -> mac ? "→" : I18n.t("key.right");
            // Lettere, cifre, segni e tasti funzione come li scrive JavaFX.
            default -> new KeyCodeCombination(code).getDisplayText();
        };
    }
}
