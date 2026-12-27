package deer.client.app.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntToDoubleFunction;
import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.input.MouseEvent;
import javafx.scene.text.Font;
import javafx.scene.text.Text;

/**
 * Le colonne di una tabella usano lo spazio libero: ognuna parte dal titolo e
 * dal contenuto, lo spazio che avanza va all'ultima e quello che manca si
 * toglie alle più larghe, mai sotto il titolo. Si guardano solo le prime righe.
 * Se l'utente cambia una larghezza, le colonne restano come le ha messe.
 */
public final class TableWidths {
    /** La proprietà di una colonna con un'icona nelle celle: i pixel che occupa. */
    public static final String GRAPHIC = "deer.cellGraphic";
    private static final int SAMPLE = 200;
    /** Il margine di una cella e del suo bordo. */
    private static final double PADDING = 18;
    private static final double CELL_FONT = 13;
    /** Oltre questi caratteri una colonna è comunque più larga della finestra. */
    private static final int MEASURED_CHARS = 1000;
    private static final double[] ADVANCES = new double[256];

    private TableWidths() {}

    /** Le larghezze scritte nel codice restano quelle preferite quando c'è posto. */
    public static <T> TableView<T> fill(TableView<T> table) {
        new Filler<>(table);
        return table;
    }

    /**
     * Divide {@code available} tra le colonne.
     *
     * @param header la larghezza dei titoli
     * @param content la larghezza del contenuto, titolo compreso
     * @param preferred la larghezza che la colonna avrebbe con posto in abbondanza
     */
    static double[] distribute(double available, double[] header, double[] content, double[] preferred) {
        int n = header.length;
        double[] need = new double[n];
        double[] full = new double[n];
        for (int i = 0; i < n; i++) {
            need[i] = Math.max(header[i], content[i]);
            full[i] = Math.max(need[i], preferred[i]);
        }
        double[] out = new double[n];
        if (n == 0) {
            return out;
        }
        if (sum(full) <= available) {
            out = full.clone();
            out[n - 1] += available - sum(full);
        } else if (sum(need) <= available) {
            double share = (available - sum(need)) / (sum(full) - sum(need));
            for (int i = 0; i < n; i++) {
                out[i] = need[i] + (full[i] - need[i]) * share;
            }
        } else {
            // Il tetto più alto con cui le colonne stanno nello spazio: le corte restano intere.
            double low = 0;
            double high = available;
            for (int k = 0; k < 40; k++) {
                double cap = (low + high) / 2;
                double total = 0;
                for (int i = 0; i < n; i++) {
                    total += Math.max(header[i], Math.min(need[i], cap));
                }
                if (total <= available) {
                    low = cap;
                } else {
                    high = cap;
                }
            }
            for (int i = 0; i < n; i++) {
                out[i] = Math.max(header[i], Math.min(need[i], low));
            }
        }
        return out;
    }

    /**
     * Il testo più largo, sommando la larghezza dei suoi caratteri: contarli non
     * basta, perché «13.6.3.jre11» ne ha uno più di «23.26.4.0.0» ma è più stretto.
     * Misurare ogni testo intero costerebbe un layout per riga.
     */
    static String widest(List<String> texts, IntToDoubleFunction advance) {
        String widest = "";
        double most = 0;
        for (String text : texts) {
            double width = 0;
            for (int i = 0; i < Math.min(text.length(), MEASURED_CHARS); i++) {
                width += advance.applyAsDouble(text.charAt(i));
            }
            if (width > most) {
                most = width;
                widest = text;
            }
        }
        return widest;
    }

    /** La larghezza di un carattere nelle celle; si misura una volta sola, sul thread JavaFX. */
    private static double advance(int c) {
        if (c >= ADVANCES.length) {
            return CELL_FONT;
        }
        if (ADVANCES[c] == 0) {
            // Da solo uno spazio può misurare zero: in mezzo a due lettere no.
            ADVANCES[c] = Math.max(0.1, text("n" + (char) c + "n").getLayoutBounds().getWidth()
                    - text("nn").getLayoutBounds().getWidth());
        }
        return ADVANCES[c];
    }

    private static Text text(String value) {
        Text text = new Text(value);
        text.setFont(Font.font(Fonts.uiFamily(), CELL_FONT));
        return text;
    }

    private static double sum(double[] values) {
        double total = 0;
        for (double v : values) {
            total += v;
        }
        return total;
    }

    private static final class Filler<T> {
        private final TableView<T> table;
        private final double[] preferred;
        private final InvalidationListener rows;
        private ObservableList<T> items;
        private boolean applying;
        private boolean byUser;
        private boolean pressed;
        private boolean pending;

        Filler(TableView<T> table) {
            this.table = table;
            List<TableColumn<T, ?>> columns = table.getColumns();
            // Alla misura di JavaFX (80) la skin adatterebbe la colonna da sé, sopra la nostra.
            columns.stream().filter(c -> c.getPrefWidth() == 80).forEach(c -> c.setPrefWidth(81));
            preferred = columns.stream().mapToDouble(TableColumn::getPrefWidth).toArray();
            table.setColumnResizePolicy(TableView.UNCONSTRAINED_RESIZE_POLICY);
            rows = o -> later();
            for (TableColumn<T, ?> c : columns) {
                c.widthProperty().addListener((o, a, b) -> byUser |= pressed && !applying);
            }
            table.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> pressed = true);
            table.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> pressed = false);
            table.widthProperty().addListener(rows);
            table.heightProperty().addListener(rows);
            table.skinProperty().addListener(rows);
            table.itemsProperty().addListener((o, a, b) -> watch(b));
            watch(table.getItems());
        }

        private void watch(ObservableList<T> next) {
            if (items != null) {
                items.removeListener(rows);
            }
            items = next;
            if (items != null) {
                items.addListener(rows);
            }
            later();
        }

        /** Dopo il layout: allora si sa se c'è la barra di scorrimento. */
        private void later() {
            if (!pending && table.getWidth() > 0) {
                pending = true;
                Platform.runLater(() -> {
                    pending = false;
                    apply();
                });
            }
        }

        private void apply() {
            if (byUser) {
                return;
            }
            List<TableColumn<T, ?>> columns = table.getColumns();
            int n = columns.size();
            double[] header = new double[n];
            double[] content = new double[n];
            for (int i = 0; i < n; i++) {
                TableColumn<T, ?> c = columns.get(i);
                header[i] = Math.max(TableHeaders.width(c.getText()), c.getMinWidth());
                content[i] = content(c);
            }
            double available = table.getWidth() - table.snappedLeftInset() - table.snappedRightInset();
            for (Node bar : table.lookupAll(".scroll-bar")) {
                if (bar instanceof ScrollBar s && s.getOrientation() == javafx.geometry.Orientation.VERTICAL
                        && s.isVisible()) {
                    available -= s.getWidth();
                }
            }
            double[] widths = distribute(Math.floor(available), header, content, preferred);
            applying = true;
            try {
                for (int i = 0; i < n; i++) {
                    columns.get(i).setPrefWidth(Math.floor(widths[i]));
                }
            } finally {
                applying = false;
            }
        }

        /** La larghezza del testo più largo tra le prime righe. */
        private double content(TableColumn<T, ?> column) {
            List<String> texts = new ArrayList<>();
            int count = Math.min(SAMPLE, table.getItems().size());
            for (int i = 0; i < count; i++) {
                Object value = column.getCellData(i);
                if (value != null) {
                    texts.add(value.toString());
                }
            }
            String longest = widest(texts, TableWidths::advance);
            if (longest.isEmpty()) {
                return 0;
            }
            Text text = text(longest);
            Object graphic = column.getProperties().get(GRAPHIC);
            return Math.ceil(text.getLayoutBounds().getWidth()) + PADDING
                    + (graphic instanceof Number g ? g.doubleValue() : 0);
        }
    }
}
