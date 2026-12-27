package deer.client.app.grid;

import java.util.ArrayList;
import java.util.List;
import javafx.application.Platform;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.skin.TableColumnHeader;

/**
 * Le colonne bloccate a sinistra di una {@link TableView}: restano visibili
 * mentre la griglia scorre in orizzontale. Le colonne bloccate si spostano in
 * testa; poi le loro celle e le loro intestazioni si traslano di quanto la
 * griglia è scorsa, sopra le altre e con uno sfondo pieno. Così selezione,
 * modifica, ordinamento e scorrimento verticale restano quelli di una sola
 * tabella, senza una seconda tabella da tenere allineata. Con l'altezza fissa
 * delle righe JavaFX toglie dalla scena le celle delle colonne scorse fuori
 * vista: quelle bloccate le tiene la riga ({@link VisibleCellsRow#staysInScene}).
 *
 * <p>La colonna dei numeri di riga (classe {@code row-number-column}) si
 * blocca con le altre quando ce n'è almeno una.
 */
public final class FrozenColumns {
    /** La classe di stile delle celle e delle intestazioni bloccate. */
    public static final String STYLE = "cell-frozen";
    private static final String ROW_NUMBER = "row-number-column";

    private final TableView<?> table;
    private final List<TableColumn<?, ?>> frozen = new ArrayList<>();
    private ScrollBar hbar;
    private double offset;
    private boolean sweepQueued;

    public FrozenColumns(TableView<?> table) {
        this.table = table;
        table.skinProperty().addListener((o, a, b) -> Platform.runLater(this::attach));
        table.getColumns().addListener((javafx.collections.ListChangeListener<TableColumn<?, ?>>) c -> {
            frozen.retainAll(table.getColumns());
            queueSweep();
        });
        table.needsLayoutProperty().addListener((o, a, b) -> {
            if (!b && !frozen.isEmpty()) {
                // Dopo un layout le intestazioni possono essere nuove: si riallineano.
                queueSweep();
            }
        });
    }

    /** Cerca la barra di scorrimento orizzontale della tabella, quando la pelle c'è. */
    private void attach() {
        if (hbar != null) {
            return;
        }
        for (Node n : table.lookupAll(".scroll-bar")) {
            if (n instanceof ScrollBar bar && bar.getOrientation() == Orientation.HORIZONTAL
                    && bar.getParent() instanceof javafx.scene.control.skin.VirtualFlow<?>) {
                hbar = bar;
                bar.valueProperty().addListener((o, a, b) -> {
                    offset = b.doubleValue();
                    sweep();
                });
                offset = bar.getValue();
                sweep();
                return;
            }
        }
    }

    /** Le colonne bloccate, nell'ordine in cui si vedono. */
    public List<TableColumn<?, ?>> columns() {
        return List.copyOf(frozen);
    }

    /** Vero se la colonna è bloccata. */
    public boolean isFrozen(TableColumn<?, ?> column) {
        if (column == null || frozen.isEmpty()) {
            return false;
        }
        return frozen.contains(column) || column.getStyleClass().contains(ROW_NUMBER);
    }

    /** Blocca la colonna: la sposta dopo quelle già bloccate. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void freeze(TableColumn<?, ?> column) {
        if (column == null || frozen.contains(column) || !table.getColumns().contains(column)) {
            return;
        }
        List columns = table.getColumns();
        int at = 0;
        while (at < columns.size() && (((TableColumn<?, ?>) columns.get(at)).getStyleClass().contains(ROW_NUMBER)
                || frozen.contains(columns.get(at)))) {
            at++;
        }
        // Prima si sposta, poi si segna: togliendola dalla tabella l'ascoltatore la dimenticherebbe.
        columns.remove(column);
        columns.add(Math.min(at, columns.size()), column);
        frozen.add(column);
        attach();
        queueSweep();
    }

    /** Sblocca la colonna, che resta dov'è. */
    public void unfreeze(TableColumn<?, ?> column) {
        if (frozen.remove(column)) {
            queueSweep();
        }
    }

    /** Sblocca tutte le colonne. */
    public void clear() {
        if (!frozen.isEmpty()) {
            frozen.clear();
            queueSweep();
        }
    }

    /** Quanto le colonne bloccate sono traslate: lo scorrimento orizzontale, in pixel. */
    public double offset() {
        return offset;
    }

    /** Sistema una cella: traslata e in primo piano se è di una colonna bloccata. Da chiamare in {@code updateItem}. */
    public void apply(TableCell<?, ?> cell) {
        place(cell, isFrozen(cell.getTableColumn()));
    }

    private void place(Node node, boolean on) {
        node.setTranslateX(on ? offset : 0);
        node.setViewOrder(on ? -1 : 0);
        if (on && !node.getStyleClass().contains(STYLE)) {
            node.getStyleClass().add(STYLE);
        } else if (!on) {
            node.getStyleClass().remove(STYLE);
        }
    }

    private void queueSweep() {
        if (!sweepQueued) {
            sweepQueued = true;
            Platform.runLater(() -> {
                sweepQueued = false;
                attach();
                sweep();
            });
        }
    }

    /** Riallinea tutte le celle e le intestazioni visibili. */
    private void sweep() {
        for (Node n : table.lookupAll(".table-cell")) {
            if (n instanceof TableCell<?, ?> cell) {
                apply(cell);
            }
        }
        for (Node n : table.lookupAll(".column-header")) {
            if (n instanceof TableColumnHeader h) {
                place(h, h.getTableColumn() instanceof TableColumn<?, ?> c && isFrozen(c));
            }
        }
    }
}
