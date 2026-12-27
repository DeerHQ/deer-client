package deer.client.app.intro;

import deer.client.app.ui.KeyText;
import java.util.ArrayList;
import java.util.List;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.HBox;

/** Una scorciatoia disegnata un tasto alla volta. */
final class Keycaps extends HBox {
    private static final String MAC_MODIFIERS = "⌃⌥⇧⌘";

    Keycaps(List<String> keys, boolean big) {
        super(big ? 10 : 5);
        setAlignment(Pos.CENTER);
        for (String k : keys) {
            Label cap = new Label(k);
            cap.getStyleClass().add(big ? "intro-key-big" : "intro-key");
            cap.setMinWidth(USE_PREF_SIZE);
            getChildren().add(cap);
        }
    }

    /** I tasti di una combinazione, nell'ordine in cui si scrivono; vuota se il comando non ne ha. */
    static List<String> of(KeyCombination k) {
        return k == null ? List.of() : split(KeyText.of(k));
    }

    /** Maiusc due volte, scritto come le altre scorciatoie di questo sistema. */
    static List<String> twiceShift() {
        String shift = of(KeyCombination.keyCombination("Shift+A")).getFirst();
        return List.of(shift, shift);
    }

    static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        String rest = text;
        while (rest.length() > 1 && MAC_MODIFIERS.indexOf(rest.charAt(0)) >= 0) {
            out.add(rest.substring(0, 1));
            rest = rest.substring(1);
        }
        // Un «+» in fondo è il tasto, non un separatore.
        int plus;
        while ((plus = rest.indexOf('+')) > 0 && plus < rest.length() - 1) {
            out.add(rest.substring(0, plus));
            rest = rest.substring(plus + 1);
        }
        out.add(rest);
        return out;
    }

    /** I tasti premuti insieme, da 0 (su) a 1 (in fondo). */
    void press(double amount) {
        for (Node n : getChildren()) {
            press(n, amount);
        }
    }

    /** Un tasto solo. */
    void press(int index, double amount) {
        if (index < getChildren().size()) {
            press(getChildren().get(index), amount);
        }
    }

    static void press(Node n, double amount) {
        n.setTranslateY(5 * amount);
        n.setScaleX(1 - 0.06 * amount);
        n.setScaleY(1 - 0.06 * amount);
    }
}
