package deer.client.app.grid;

import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.TableColumnBase;
import javafx.scene.control.TableView;
import javafx.scene.control.skin.NestedTableColumnHeader;
import javafx.scene.control.skin.TableColumnHeader;
import javafx.scene.control.skin.TableHeaderRow;
import javafx.scene.control.skin.TableViewSkin;

/**
 * La skin di una {@link TableView} le cui intestazioni restano nella scena
 * quando le colonne visibili cambiano.
 *
 * <p>L'intestazione di JavaFX, a ogni cambio delle colonne visibili o
 * dell'ordinamento, toglie la sua etichetta dai figli e la rimette
 * ({@code getChildren().clear(); getChildren().add(label)}, in
 * {@code TableColumnHeader.updateSortGrid}). Un nodo che esce dalla scena e
 * ci rientra rifà il CSS di tutto quello che contiene: con una colonna
 * aggiunta lo rifacevano le intestazioni di tutte le altre, ognuna con il
 * nome, il tipo e l'icona della chiave.
 *
 * <p>Qui lo svuotamento aspetta l'aggiunta che lo segue: se è la stessa
 * etichetta, già al primo posto, resta dov'è e si tolgono solo gli altri
 * figli (la freccia dell'ordinamento, che l'intestazione rimette se serve).
 *
 * <p>In più, le intestazioni delle colonne fuori vista non si disegnano. JavaFX
 * le disegna tutte a ogni passo dello scorrimento orizzontale, perché l'intera
 * riga si sposta: con 500 colonne erano 1.700 chiamate alla scheda grafica per
 * fotogramma, contro 280 con 20. Qui restano nella scena, con il loro posto e il
 * loro CSS, ma trasparenti ({@link #drawVisible}).
 *
 * <p>Usa i punti di estensione pubblici di JavaFX
 * ({@code createTableHeaderRow}, {@code createRootHeader},
 * {@code createTableColumnHeader}); che l'intestazione chieda i figli con
 * {@code getChildren()} è invece un comportamento di JavaFX 25, non un
 * contratto scritto: {@code uiSmoke griglia} prova intestazioni e frecce.
 *
 * @param <T> il tipo di una riga
 */
public final class SteadyHeaderTableSkin<T> extends TableViewSkin<T> {
    public SteadyHeaderTableSkin(TableView<T> table) {
        super(table);
    }

    @Override
    protected TableHeaderRow createTableHeaderRow() {
        return new TableHeaderRow(this) {
            @Override
            protected NestedTableColumnHeader createRootHeader() {
                return new Nested(null) {
                    @Override
                    protected void layoutChildren() {
                        super.layoutChildren();
                        drawVisible(this);
                    }
                };
            }

            /** Anche a ogni passo dello scorrimento orizzontale. */
            @Override
            protected void layoutChildren() {
                super.layoutChildren();
                drawVisible(getRootHeader());
            }
        };
    }

    /**
     * Rende trasparenti le intestazioni fuori dalla riga e opache le altre. Una
     * trasparente JavaFX non la disegna; {@code setVisible(false)} invece
     * la toglierebbe dal conto delle posizioni. Quelle delle colonne bloccate
     * ({@link FrozenColumns}, che le porta in primo piano) si vedono sempre.
     */
    private static void drawVisible(NestedTableColumnHeader root) {
        if (!(root.getParent() instanceof TableHeaderRow row)) {
            return;
        }
        double left = -root.getLayoutX();
        double right = left + row.getWidth();
        for (TableColumnHeader header : root.getColumnHeaders()) {
            double x = header.getLayoutX();
            boolean seen = header.getViewOrder() != 0 || x + header.getWidth() > left && x < right;
            header.setOpacity(seen ? 1 : 0);
        }
    }

    /** Un'intestazione con colonne dentro: crea le sue con le classi di qui. */
    private static class Nested extends NestedTableColumnHeader {
        Nested(TableColumnBase<?, ?> column) {
            super(column);
        }

        @Override
        @SuppressWarnings("rawtypes")
        protected TableColumnHeader createTableColumnHeader(TableColumnBase column) {
            // La stessa scelta di JavaFX: una colonna senza figlie ha un'intestazione semplice.
            return column == null || column.getColumns().isEmpty() || column == getTableColumn()
                    ? new Leaf(column) : new Nested(column);
        }
    }

    /** L'intestazione di una colonna: l'etichetta non esce dalla scena per essere rimessa. */
    private static final class Leaf extends TableColumnHeader {
        // Senza valore iniziale apposta: il costruttore della superclasse chiede già i figli.
        private Children children;

        Leaf(TableColumnBase<?, ?> column) {
            super(column);
            // Una colonna appena bloccata viene in primo piano senza un layout: se era fuori vista torna a disegnarsi.
            viewOrderProperty().addListener((o, a, b) -> {
                if (b.doubleValue() != 0) {
                    setOpacity(1);
                }
            });
        }

        @Override
        protected ObservableList<Node> getChildren() {
            if (children == null) {
                children = new Children(super.getChildren());
            }
            return children;
        }
    }

    /** I figli di un'intestazione: {@code clear()} seguito da {@code add} dello stesso primo figlio lo lascia lì. */
    private static final class Children extends ForwardingNodeList {
        private final KeptFirst<Node> kept;

        Children(ObservableList<Node> nodes) {
            super(nodes);
            kept = new KeptFirst<>(nodes);
        }

        /** Ogni altra operazione vede la lista svuotata davvero. */
        @Override
        protected ObservableList<Node> real() {
            kept.flush();
            return super.real();
        }

        @Override
        public void clear() {
            kept.clear();
        }

        @Override
        public boolean add(Node node) {
            return kept.add(node);
        }
    }

    /**
     * Lo svuotamento che aspetta: {@link #clear()} non tocca la lista, e
     * l'{@link #add} che lo segue, se rimette l'elemento che è già al primo
     * posto, toglie solo gli altri. Qualunque altra cosa svuota davvero.
     *
     * @param <E> il tipo degli elementi
     */
    static final class KeptFirst<E> {
        private final java.util.List<E> list;
        private boolean cleared;

        KeptFirst(java.util.List<E> list) {
            this.list = list;
        }

        /** Chiede di svuotare: lo fa il prossimo {@link #add} o {@link #flush}. */
        void clear() {
            cleared = true;
        }

        /** Svuota adesso, se era stato chiesto. */
        void flush() {
            if (cleared) {
                cleared = false;
                list.clear();
            }
        }

        boolean add(E element) {
            if (cleared && !list.isEmpty() && list.getFirst() == element) {
                cleared = false;
                if (list.size() > 1) {
                    list.subList(1, list.size()).clear();
                }
                return true;
            }
            flush();
            return list.add(element);
        }
    }
}
