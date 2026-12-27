package deer.client.app.shell;

import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.TextInputControl;
import org.fxmisc.richtext.GenericStyledArea;

/**
 * Le voci del menu Modifica (annulla, ripeti, taglia, copia, incolla,
 * seleziona tutto) applicate al controllo che ha il fuoco: un campo di testo
 * di JavaFX o un'area di RichTextFX come l'editor SQL. Su altri controlli
 * non fanno nulla: la griglia e gli alberi gestiscono da sé le loro
 * scorciatoie, che arrivano prima degli acceleratori dei menu.
 */
public final class EditActions {
    private EditActions() {}

    /** Un'azione di modifica. */
    public enum Op { UNDO, REDO, CUT, COPY, PASTE, SELECT_ALL }

    /**
     * Applica l'azione al controllo con il fuoco della scena.
     *
     * @return vero se c'era un controllo di testo su cui applicarla
     */
    public static boolean apply(Scene scene, Op op) {
        return scene != null && apply(scene.getFocusOwner(), op);
    }

    /**
     * Applica l'azione a {@code focus}, se è un controllo di testo.
     *
     * @return vero se l'azione è stata applicata
     */
    public static boolean apply(Node focus, Op op) {
        if (focus instanceof TextInputControl t) {
            switch (op) {
                case UNDO -> t.undo();
                case REDO -> t.redo();
                case CUT -> {
                    if (t.isEditable()) {
                        t.cut();
                    } else {
                        t.copy();
                    }
                }
                case COPY -> t.copy();
                case PASTE -> {
                    if (t.isEditable()) {
                        t.paste();
                    }
                }
                case SELECT_ALL -> t.selectAll();
            }
            return true;
        }
        if (focus instanceof GenericStyledArea<?, ?, ?> a) {
            switch (op) {
                case UNDO -> a.undo();
                case REDO -> a.redo();
                case CUT -> {
                    if (a.isEditable()) {
                        a.cut();
                    } else {
                        a.copy();
                    }
                }
                case COPY -> a.copy();
                case PASTE -> {
                    if (a.isEditable()) {
                        a.paste();
                    }
                }
                case SELECT_ALL -> a.selectAll();
            }
            return true;
        }
        return false;
    }
}
