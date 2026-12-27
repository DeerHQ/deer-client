package deer.client.app.ui;

import java.util.List;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.Tab;

/**
 * Ciò che nasce nascosto entra nella scena la prima volta che si mostra. Un nodo invisibile non si disegna, ma
 * JavaFX gli dà lo stesso skin e CSS: in un editor SQL appena aperto le barre nascoste e le schede non scelte
 * erano quasi metà dei nodi, e il lavoro cadeva tutto nel fotogramma in cui la
 * scheda appare. Una volta entrato, il nodo resta: mostrarlo di nuovo è
 * immediato.
 */
public final class LateNodes {
    /** Nelle proprietà di una scheda: il contenuto che aspetta di essere scelto. */
    private static final Object WAITING = new Object();

    private LateNodes() {}

    /**
     * Aggiunge {@code nodes} a {@code children}, nell'ordine dato. Quelli
     * invisibili restano fuori, ed entrano al loro posto appena qualcuno li
     * rende visibili: chi li mostra può dar loro il fuoco subito dopo, come se
     * ci fossero sempre stati.
     */
    public static void add(ObservableList<Node> children, Node... nodes) {
        List<Node> order = List.of(nodes);
        for (Node node : order) {
            if (node.isVisible()) {
                children.add(node);
                continue;
            }
            node.visibleProperty().addListener(new ChangeListener<>() {
                @Override
                public void changed(ObservableValue<? extends Boolean> o, Boolean was, Boolean now) {
                    o.removeListener(this);
                    // I controlli senza nome lo prendono adesso: A11y.form guarda solo ciò che c'è.
                    A11y.form(node);
                    children.add(place(children, order, node), node);
                }
            });
        }
    }

    /** Dopo il più vicino dei nodi che lo precedono e che ci sono già; altrimenti prima del primo che lo segue. */
    private static int place(List<Node> children, List<Node> order, Node node) {
        int mine = order.indexOf(node);
        for (int i = mine - 1; i >= 0; i--) {
            int at = children.indexOf(order.get(i));
            if (at >= 0) {
                return at + 1;
            }
        }
        for (int i = mine + 1; i < order.size(); i++) {
            int at = children.indexOf(order.get(i));
            if (at >= 0) {
                return at;
            }
        }
        return children.size();
    }

    /**
     * Toglie il contenuto a una scheda non scelta finché qualcuno non la
     * sceglie. Chi lo vuole prima passa da {@link #enter}.
     */
    public static void untilSelected(Tab tab) {
        if (tab.isSelected() || tab.getContent() == null) {
            return;
        }
        tab.getProperties().put(WAITING, tab.getContent());
        tab.setContent(null);
        tab.selectedProperty().addListener(new ChangeListener<>() {
            @Override
            public void changed(ObservableValue<? extends Boolean> o, Boolean was, Boolean now) {
                o.removeListener(this);
                enter(tab);
            }
        });
    }

    /** Il contenuto di una scheda, anche se aspetta ancora di essere scelto; {@code null} se non ne ha. */
    public static Node content(Tab tab) {
        return tab.getProperties().get(WAITING) instanceof Node waiting ? waiting : tab.getContent();
    }

    /** Il contenuto messo da parte da {@link #untilSelected} torna nella scheda; se c'è già non fa niente. */
    public static void enter(Tab tab) {
        if (tab.getProperties().remove(WAITING) instanceof Node content) {
            A11y.form(content);
            tab.setContent(content);
        }
    }
}
