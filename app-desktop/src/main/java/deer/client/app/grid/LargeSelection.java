package deer.client.app.grid;

import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.scene.Node;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TablePosition;
import javafx.scene.control.TableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;

/**
 * Rende svelta una selezione molto grande, come quella di «seleziona tutto»
 * su un risultato con decine di migliaia di righe.
 *
 * <p>{@code TableView} tiene le celle selezionate e, a parte, le posizioni
 * delle loro righe. Quando la selezione sparisce toglie quelle posizioni una
 * alla volta, e per ognuna conta quante ne restano; se nello stesso passo
 * nasce una selezione nuova, per ognuna la scorre tutta. Il costo cresce con
 * il quadrato delle righe: con 50.000 un clic fermava la finestra più di un
 * secondo, un ordinamento molti secondi, un secondo «seleziona tutto» minuti.
 * Qui le posizioni si tolgono tutte insieme, e la selezione subito dopo.
 */
public final class LargeSelection {
    /** Sotto queste celle {@code TableView} fa da sé in molto meno di un fotogramma. */
    static final int CELLS = 2_000;
    /** Sopra queste celle un ordinamento non porta con sé la selezione: a {@code TableView} servono secondi. */
    static final int SORTED_CELLS = 10_000;

    private LargeSelection() {}

    /**
     * Prepara la tabella. Va chiamato prima di legare le righe al suo
     * comparatore: la selezione si toglie quando le righe sono ancora
     * nell'ordine di prima.
     */
    public static void install(TableView<?> table) {
        installClicks(table);
        table.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getTarget() != table || table.getEditingCell() != null || e.isAltDown() || e.isShiftDown()) {
                return;
            }
            if (e.isShortcutDown()) {
                if (e.getCode() == KeyCode.A) {
                    // Anche una sola cella scelta in fondo: le righe si aggiungono prima della sua, contandole ogni volta.
                    clear(table);
                }
            } else if (e.getCode().isNavigationKey()) {
                keepFocusedCell(table);
            }
        });
        table.comparatorProperty().addListener((InvalidationListener) o -> {
            // Letto, o l'ordinamento dopo non si annuncerebbe.
            table.getComparator();
            beforeSort(table);
        });
    }

    /** Toglie la selezione se è grande, prima che sparisca per un cambiamento delle righe; una piccola non la tocca. */
    public static void drop(TableView<?> table) {
        if (table.getSelectionModel().getSelectedCells().size() >= CELLS) {
            clear(table);
        }
    }

    /** Toglie la selezione, di qualunque dimensione, in un tempo che cresce con le celle e non con il loro quadrato. */
    public static void clear(TableView<?> table) {
        forgetRows(table);
        table.getSelectionModel().clearSelection();
    }

    /**
     * L'elenco delle posizioni non si può modificare per contratto, ma il suo {@code clear()} è quello con cui
     * JavaFX lo svuota da sé. Se un giorno non lo fosse più, «griglia» di {@code uiSmoke} lo direbbe.
     */
    private static void forgetRows(TableView<?> table) {
        table.getSelectionModel().getSelectedIndices().clear();
    }

    /** Un clic su una cella non aspetta la selezione di prima, se la sostituisce. */
    private static void installClicks(TableView<?> table) {
        // Come TableView: una cella non selezionata si sceglie alla pressione, una già selezionata al rilascio,
        // se in mezzo il mouse non si è mosso.
        boolean[] atRelease = {false};
        table.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            TableCell<?, ?> cell = cell(table, e);
            atRelease[0] = cell != null && cell.isSelected();
            if (cell != null && !atRelease[0]
                    && (e.getButton() == MouseButton.PRIMARY || e.getButton() == MouseButton.SECONDARY)) {
                beforeClick(table, e);
            }
        });
        table.addEventFilter(MouseEvent.MOUSE_DRAGGED, e -> atRelease[0] = false);
        table.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> {
            TableCell<?, ?> cell = atRelease[0] ? cell(table, e) : null;
            atRelease[0] = false;
            if (cell != null && e.getButton() == MouseButton.PRIMARY
                    && cell.contains(cell.sceneToLocal(e.getSceneX(), e.getSceneY()))) {
                beforeClick(table, e);
            }
        });
    }

    /**
     * Solo le posizioni delle righe: le celle le toglie il clic, che con Maiusc parte dalla prima
     * selezionata e deve ancora trovarla. Con Ctrl la selezione resta, e le posizioni le servono.
     */
    private static void beforeClick(TableView<?> table, MouseEvent e) {
        if (!e.isShortcutDown() && table.getSelectionModel().getSelectedCells().size() >= CELLS) {
            forgetRows(table);
        }
    }

    /** Una freccia riparte dalla cella che ha il fuoco, l'unica che resta selezionata. */
    @SuppressWarnings("unchecked")
    private static <S> void keepFocusedCell(TableView<S> table) {
        if (table.getSelectionModel().getSelectedCells().size() < CELLS) {
            return;
        }
        TablePosition<S, ?> at = table.getFocusModel().getFocusedCell();
        int row = at.getRow();
        TableColumn<S, ?> column = at.getTableColumn();
        clear(table);
        if (row >= 0 && column != null) {
            table.getSelectionModel().clearAndSelect(row, column);
        }
    }

    /** Se era selezionato tutto lo è anche dopo; una parte così grande non si riseleziona. */
    private static void beforeSort(TableView<?> table) {
        int cells = table.getSelectionModel().getSelectedCells().size();
        if (cells < SORTED_CELLS) {
            return;
        }
        boolean all = cells == (long) table.getItems().size() * table.getVisibleLeafColumns().size();
        clear(table);
        if (all) {
            Platform.runLater(table.getSelectionModel()::selectAll);
        }
    }

    /** La cella con una riga sotto l'evento, o {@code null}: intestazioni, barre e posti vuoti non selezionano. */
    private static TableCell<?, ?> cell(TableView<?> table, MouseEvent e) {
        Node n = e.getTarget() instanceof Node target ? target : null;
        while (n != null && n != table) {
            if (n instanceof TableCell<?, ?> c) {
                return c.getTableView() == table && c.getIndex() >= 0 && c.getIndex() < table.getItems().size() ? c
                        : null;
            }
            n = n.getParent();
        }
        return null;
    }
}
