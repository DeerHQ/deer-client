package deer.client.app.grid;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;

/**
 * Una riga di {@link TableView} che non fa passare dalla scena le celle
 * delle colonne fuori vista.
 *
 * <p>Con l'altezza fissa delle righe ({@link TableView#setFixedCellSize})
 * la riga di JavaFX tiene nella scena solo le celle delle colonne che si
 * vedono: le altre le toglie durante il layout, e le rimette quando
 * scorrendo tornano in vista. Ma quando le colonne cambiano, o la riga
 * nasce, le mette prima <em>tutte</em> nella scena, in un colpo
 * ({@code getChildren().setAll(cells)}), e toglie quelle fuori vista subito
 * dopo, nello stesso layout. Una cella che entra nella scena durante un
 * layout si fa il CSS e la skin all'istante: con 500 colonne e una
 * quarantina di righe sono 20.000 celle vestite per mostrarne 500.
 *
 * <p>Qui quel {@code setAll} tiene solo le celle che nella riga ci sono già.
 * Le altre le aggiunge il layout che segue, una per una, e solo se la loro
 * colonna è in vista: è lo stesso codice di JavaFX che le rimette quando si
 * scorre in orizzontale. Una cella mai entrata nella scena non ha skin: per
 * questo la larghezza della riga si calcola qui dalle colonne
 * ({@link #computePrefWidth}). Senza altezza fissa niente cambia.
 *
 * <p>Le celle delle colonne bloccate ({@link FrozenColumns}) devono restare
 * nella scena anche quando la loro colonna è scorsa via: chi estende la riga
 * lo dice con {@link #staysInScene}, e la riga non le lascia togliere e le
 * dispone da sé.
 *
 * <p>La skin prende la lista dei figli da {@code getChildren()} quando
 * nasce: per questo basta ridefinirlo. È un comportamento di JavaFX 25, non
 * un contratto scritto: {@code uiSmoke griglia} prova che la griglia mostra
 * le celle giuste, {@code griglia-prestazioni} quanto costa.
 *
 * @param <T> il tipo di una riga
 */
public class VisibleCellsRow<T> extends TableRow<T> {
    // Senza valore iniziale apposta: il costruttore di una superclasse può già chiedere i figli.
    private ObservableList<Node> children;

    @Override
    protected ObservableList<Node> getChildren() {
        if (children == null) {
            children = new Children(super.getChildren());
        }
        return children;
    }

    /**
     * La larghezza della riga è quella delle sue colonne. La skin la chiede
     * alle celle, e una cella che non è mai entrata nella scena non ha skin e
     * risponde zero: la griglia crederebbe di finire all'ultima colonna in
     * vista, e la barra orizzontale non arriverebbe alle altre.
     */
    @Override
    protected double computePrefWidth(double height) {
        TableView<T> table = getTableView();
        if (table == null || table.getFixedCellSize() <= 0) {
            return super.computePrefWidth(height);
        }
        double width = snappedLeftInset() + snappedRightInset();
        List<? extends javafx.scene.control.TableColumnBase<T, ?>> columns = table.getVisibleLeafColumns();
        for (int i = 0, n = columns.size(); i < n; i++) {
            width += snapSizeX(columns.get(i).getWidth());
        }
        return width;
    }

    /**
     * Vero per una cella che resta nella scena anche quando la sua colonna è
     * scorsa fuori vista: quelle delle colonne bloccate, che si disegnano
     * traslate sopra le altre. Di norma nessuna.
     */
    protected boolean staysInScene(TableCell<T, ?> cell) {
        return false;
    }

    /**
     * Le celle che restano nella scena con la colonna fuori vista JavaFX non
     * le dispone più: prendono qui il posto e la misura della loro colonna.
     */
    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        TableView<T> table = getTableView();
        if (table == null || table.getFixedCellSize() <= 0 || getIndex() < 0) {
            return;
        }
        List<Node> nodes = super.getChildren();
        for (int i = 0, n = nodes.size(); i < n; i++) {
            if (nodes.get(i) instanceof TableCell<?, ?> c && c.getTableView() == table) {
                @SuppressWarnings("unchecked")
                TableCell<T, ?> cell = (TableCell<T, ?>) c;
                if (staysInScene(cell)) {
                    double x = snappedLeftInset();
                    for (javafx.scene.control.TableColumnBase<T, ?> column : table.getVisibleLeafColumns()) {
                        if (column == cell.getTableColumn()) {
                            cell.resizeRelocate(x, 0, snapSizeX(column.getWidth()), table.getFixedCellSize());
                            break;
                        }
                        x += snapSizeX(column.getWidth());
                    }
                }
            }
        }
    }

    /** I figli veri della riga; {@code setAll} lascia fuori le celle che non ci sono già. */
    private final class Children extends ForwardingNodeList {
        Children(ObservableList<Node> real) {
            super(real);
        }

        @Override
        public boolean setAll(Collection<? extends Node> wanted) {
            ObservableList<Node> real = real();
            TableView<T> table = getTableView();
            if (table == null || table.getFixedCellSize() <= 0) {
                return real.setAll(wanted);
            }
            List<Node> kept = new ArrayList<>(real.size());
            for (Node node : wanted) {
                if (node.getParent() == VisibleCellsRow.this || stays(node)) {
                    kept.add(node);
                }
            }
            if (kept.equals(real)) {
                return false;
            }
            return real.setAll(kept);
        }

        /** La skin toglie le celle delle colonne fuori vista: non quelle che devono restare. */
        @Override
        public boolean remove(Object node) {
            return !stays(node) && real().remove(node);
        }

        @SuppressWarnings("unchecked")
        private boolean stays(Object node) {
            return node instanceof TableCell<?, ?> cell && cell.getTableView() == getTableView()
                    && staysInScene((TableCell<T, ?>) cell);
        }
    }
}
