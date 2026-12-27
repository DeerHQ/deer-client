package deer.client.app.editor;

import java.util.function.Function;
import javafx.beans.property.ReadOnlyProperty;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.scene.Node;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;

/**
 * Le schede degli editor: quelle che non si vedono non costano al thread
 * JavaFX. Un {@link TabPane} tiene nella scena il contenuto di tutte le
 * schede, circa 600 nodi per ogni editor, e lo ricalcola anche se è nascosto:
 *
 * <ul>
 *   <li><b>il fuoco</b>: quando il TabPane lo prende o lo perde JavaFX rifà il
 *       CSS di tutto ciò che contiene. Succede a ogni clic su una linguetta, e
 *       di nuovo quando si torna a scrivere. Qui il clic dà il fuoco al
 *       contenuto della scheda. Dalla tastiera la fila delle linguette si
 *       raggiunge come prima;</li>
 *   <li><b>la misura</b>: ridimensionare la finestra o il pannello laterale
 *       dispone anche le schede nascoste, a ogni fotogramma. Qui una scheda
 *       nascosta è fuori dal layout, e si dispone una volta quando si sceglie.</li>
 * </ul>
 */
public final class EditorTabPane extends TabPane {
    private final Function<Tab, Node> focusTarget;
    private final ChangeListener<Boolean> selectionChanged = (o, was, now) -> arrange(tabOf(o));
    private final ChangeListener<Node> contentChanged = (o, was, now) -> {
        if (was != null) {
            was.setManaged(true);
        }
        arrange(tabOf(o));
    };

    /**
     * @param focusTarget dove va il fuoco entrando in una scheda, o {@code null}
     *     se nel suo contenuto non c'è niente che lo prenda
     */
    public EditorTabPane(Function<Tab, Node> focusTarget) {
        this.focusTarget = focusTarget;
        getTabs().addListener((ListChangeListener<Tab>) change -> {
            while (change.next()) {
                // Un riordino può togliere e rimettere la stessa scheda: prima le tolte, poi le aggiunte.
                change.getRemoved().forEach(this::leave);
                change.getAddedSubList().forEach(this::enter);
            }
        });
    }

    private static Tab tabOf(Object property) {
        return (Tab) ((ReadOnlyProperty<?>) property).getBean();
    }

    private void enter(Tab tab) {
        tab.selectedProperty().addListener(selectionChanged);
        tab.contentProperty().addListener(contentChanged);
        arrange(tab);
    }

    private void leave(Tab tab) {
        tab.selectedProperty().removeListener(selectionChanged);
        tab.contentProperty().removeListener(contentChanged);
        if (tab.getContent() != null) {
            tab.getContent().setManaged(true);
        }
    }

    /** Il contenuto partecipa al layout solo se la sua scheda è quella scelta. */
    private static void arrange(Tab tab) {
        if (tab.getContent() != null) {
            tab.getContent().setManaged(tab.isSelected());
        }
    }

    /**
     * Il fuoco chiesto dal codice, che per JavaFX è anche un clic del mouse
     * sulle linguette o su un punto vuoto della scheda: va al contenuto
     * scelto, e se è già lì dentro ci resta. Resta anche alla fila delle
     * linguette se ce l'ha già: ci si è arrivati dalla tastiera, e JavaFX lo
     * richiede a ogni freccia. Se il contenuto non lo prende (una scheda ancora
     * in attesa del suo editor) lo tiene il TabPane.
     */
    @Override
    public void requestFocus() {
        Tab tab = getSelectionModel().getSelectedItem();
        Node content = tab == null ? null : tab.getContent();
        if (content == null || getScene() == null || isFocused()) {
            super.requestFocus();
            return;
        }
        for (Node n = getScene().getFocusOwner(); n != null; n = n.getParent()) {
            if (n == content) {
                return;
            }
        }
        Node target = focusTarget.apply(tab);
        if (target == null || target.getScene() != getScene()) {
            super.requestFocus();
        } else {
            target.requestFocus();
        }
    }
}
