package deer.client.app.ui;

import javafx.scene.control.TableColumnBase;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeTableView;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;

/**
 * Le intestazioni delle tabelle non si tagliano: ogni colonna è larga almeno
 * quanto il suo titolo. Le larghezze scritte nel codice sono pensate
 * sull'italiano; in tedesco o in francese un titolo può essere più lungo.
 */
public final class TableHeaders {
    /** Il margine dell'intestazione (8 + 8) più lo spazio della freccia dell'ordinamento. */
    private static final double PADDING = 28;

    private TableHeaders() {}

    /** Ogni colonna della tabella, anche quelle annidate, almeno larga quanto il suo titolo. */
    public static <T extends TableView<?>> T keepWhole(T table) {
        table.getColumns().forEach(TableHeaders::fit);
        return table;
    }

    /** Lo stesso per un albero a colonne. */
    public static <T extends TreeTableView<?>> T keepWhole(T table) {
        table.getColumns().forEach(TableHeaders::fit);
        return table;
    }

    private static void fit(TableColumnBase<?, ?> column) {
        if (!column.getColumns().isEmpty()) {
            column.getColumns().forEach(TableHeaders::fit);
            return;
        }
        double width = width(column.getText());
        if (width > column.getMinWidth()) {
            column.setMinWidth(width);
        }
        if (column.getPrefWidth() < column.getMinWidth()) {
            column.setPrefWidth(column.getMinWidth());
        }
    }

    /** La larghezza di un titolo nel carattere delle intestazioni (grassetto, 12 px). */
    static double width(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        Text t = new Text(text);
        t.setFont(Font.font(Fonts.uiFamily(), FontWeight.BOLD, 12));
        return Math.ceil(t.getLayoutBounds().getWidth()) + PADDING;
    }
}
