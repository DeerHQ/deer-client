package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.grid.GridValues;
import deer.client.app.ui.KeyText;
import deer.client.engine.ValueFormatter;
import java.sql.Types;
import java.util.function.BooleanSupplier;
import java.util.function.IntUnaryOperator;
import javafx.animation.PauseTransition;
import javafx.scene.Node;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.MenuButton;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.util.Duration;

/**
 * Un clic su un BLOB, un CLOB o un testo caricato solo in parte apre il
 * pannello «Valore», perché nella cella se ne vede solo la dimensione o
 * l'inizio. Il clic sceglie la cella come sempre; il pannello si apre poco dopo,
 * se non è diventato un doppio clic, un trascinamento o un'altra scelta: la
 * griglia si stringe, e il secondo clic cadrebbe altrove.
 *
 * <p>Non prende il posto di un altro pannello aperto. Chi chiude il pannello
 * non se lo vede riaprire da un clic fino al prossimo avvio; {@link #KEY}, il
 * pulsante e il menu «Vista» lo aprono sempre. La voce «Anteprima con un clic»
 * dello stesso menu riaccende il clic, o lo spegne anche per gli avvii dopo.
 */
final class ClickPreview {
    /** Apre e chiude il pannello «Valore» dalla griglia. */
    static final KeyCombination KEY = KeyCombination.keyCombination("Shift+Enter");
    /** Quanto si aspetta il secondo clic: poco più dei 500 ms che Windows concede se non si cambia. */
    static final Duration WAIT = Duration.millis(550);

    /** L'utente ha chiuso il pannello, in una griglia qualsiasi. Solo sul thread JavaFX. */
    private static boolean closed;

    private ClickPreview() {}

    /** Il tasto, da leggere in un suggerimento. */
    static String keyText() {
        return KeyText.of(KEY);
    }

    /** Vero se adesso un clic apre il pannello. */
    static boolean active() {
        return !closed && DrawerWidth.current().clickPreview();
    }

    /** Accende o spegne il clic, anche per i prossimi avvii. */
    static void choose(boolean on) {
        closed = false;
        DrawerWidth.current().chooseClickPreview(on);
        DrawerWidth.current().save();
    }

    /**
     * Collega una griglia.
     *
     * @param panel il pulsante del pannello «Valore»
     * @param drawerOpen se nel cassetto c'è già un pannello
     * @param jdbcType il tipo JDBC di una colonna del risultato
     */
    static void install(TableView<?> table, ToggleButton panel, BooleanSupplier drawerOpen,
            IntUnaryOperator jdbcType) {
        PauseTransition wait = new PauseTransition(WAIT);
        table.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> wait.stop());
        table.addEventHandler(MouseEvent.MOUSE_CLICKED, e -> {
            TableCell<?, ?> cell = plainClick(e) && active() && !drawerOpen.getAsBoolean()
                    ? cell(table, e.getPickResult().getIntersectedNode()) : null;
            if (cell == null || !(cell.getTableColumn().getUserData() instanceof Integer column)
                    || !hidesContent(cell.getItem(), jdbcType.applyAsInt(column))) {
                return;
            }
            int row = cell.getIndex();
            TableColumn<?, ?> clicked = cell.getTableColumn();
            wait.setOnFinished(done -> {
                if (active() && !drawerOpen.getAsBoolean() && table.getEditingCell() == null
                        && onlySelected(table, row, clicked)) {
                    panel.setSelected(true);
                }
            });
            wait.playFromStart();
        });
        panel.selectedProperty().addListener((o, was, now) -> {
            // Se si apre un altro pannello il cassetto resta aperto: non è una chiusura.
            if (!now && !drawerOpen.getAsBoolean()) {
                closed = true;
            }
        });
    }

    /** La voce del menu «Vista», aggiornata a ogni apertura: la scelta vale per tutte le griglie. */
    static CheckMenuItem menuItem(MenuButton menu) {
        CheckMenuItem item = new CheckMenuItem(I18n.t("grid.clickPreview"));
        item.setSelected(active());
        item.setOnAction(e -> choose(item.isSelected()));
        menu.showingProperty().addListener((o, was, now) -> {
            if (now) {
                item.setSelected(active());
            }
        });
        return item;
    }

    /** Vero se la cella mostra solo la dimensione o l'inizio del valore. */
    static boolean hidesContent(Object value, int jdbcType) {
        return value != null && (GridValues.isBinary(value) || ValueFormatter.isPreview(value)
                || jdbcType == Types.CLOB || jdbcType == Types.NCLOB);
    }

    private static boolean plainClick(MouseEvent e) {
        return e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 1 && e.isStillSincePress()
                && !e.isShiftDown() && !e.isControlDown() && !e.isMetaDown() && !e.isAltDown();
    }

    private static boolean onlySelected(TableView<?> table, int row, TableColumn<?, ?> column) {
        var cells = table.getSelectionModel().getSelectedCells();
        return cells.size() == 1 && cells.getFirst().getRow() == row && cells.getFirst().getTableColumn() == column;
    }

    private static TableCell<?, ?> cell(TableView<?> table, Node node) {
        for (Node n = node; n != null && n != table; n = n.getParent()) {
            if (n instanceof TableCell<?, ?> c) {
                return c.isEmpty() || c.isEditing() || c.getTableColumn() == null ? null : c;
            }
        }
        return null;
    }
}
