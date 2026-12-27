package deer.client.app.ui;

import javafx.geometry.Pos;
import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Region;

/**
 * Barre di comandi che non accorciano i testi: ogni controllo resta largo
 * almeno quanto il suo testo, e quello che non ci sta va a capo, o nel menu delle
 * voci in più se la barra è una {@code ToolBar}. Senza, un pulsante stretto
 * mostra solo «…».
 */
public final class WholeButtons {
    private WholeButtons() {}

    /** I controlli dati non si stringono sotto il loro testo. */
    public static void keep(Iterable<? extends Node> controls) {
        for (Node n : controls) {
            if (n instanceof Region r && r.getMinWidth() == Region.USE_COMPUTED_SIZE) {
                r.setMinWidth(Region.USE_PREF_SIZE);
            }
        }
    }

    /** Una riga di controlli interi che, se non ci stanno, vanno a capo. */
    public static FlowPane row(Node... controls) {
        keep(java.util.List.of(controls));
        FlowPane row = new FlowPane(8, 4, controls);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setRowValignment(VPos.CENTER);
        return row;
    }
}
