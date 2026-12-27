package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.app.widgets.ValueFormats;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import java.util.List;
import javafx.beans.binding.DoubleBinding;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.VBox;

/**
 * Tutti i risultati di uno script in una sola pagina che scorre, una
 * griglia compatta per istruzione, come la vista a risultati impilati di
 * altri client. Ogni griglia mostra la prima pagina di righe.
 */
public final class StackedResultsView extends ScrollPane {
    /** Righe visibili al massimo in una griglia prima che scorra da sola. */
    static final int VISIBLE_ROWS = 12;
    private static final double ROW_HEIGHT = 24;

    private final VBox sections = new VBox();
    private int count;

    StackedResultsView() {
        getStyleClass().add("stacked-results");
        ExecutionStyles.apply(this);
        sections.setFillWidth(true);
        setContent(sections);
        setFitToWidth(true);
        A11y.name(this, I18n.t("exec.stacked.title"));
    }

    /** Toglie i risultati, all'inizio di un'esecuzione. */
    public void clear() {
        sections.getChildren().clear();
        count = 0;
    }

    /** @return quante istruzioni sono nella pagina */
    public int size() {
        return count;
    }

    /**
     * Aggiunge il risultato di un'istruzione.
     *
     * @param result il risultato
     * @param name il nome che gli dà lo script, o {@code null}: allora si mostra l'istruzione
     */
    public void add(ExecutionResult result, String name) {
        count++;
        Label title = new Label(I18n.t("exec.stacked.section", count,
                name == null ? firstLine(result.sql()) : name));
        if (name != null) {
            title.setTooltip(new Tooltip(firstLine(result.sql())));
        }
        title.getStyleClass().add("stacked-title");
        VBox section = new VBox(4, title);
        section.getStyleClass().add("stacked-section");
        switch (result) {
            case ExecutionResult.Rows rows -> {
                section.getChildren().add(meta(I18n.t("results.rows", rows.rows().size())
                        + (rows.hasMore() ? "+" : "") + " · " + rows.elapsed().toMillis() + " ms"));
                section.getChildren().add(grid(rows));
            }
            case ExecutionResult.Update update -> section.getChildren().add(meta((update.count() >= 0
                    ? I18n.t("editor.updated", update.count()) : I18n.t("editor.done")) + " · "
                    + update.elapsed().toMillis() + " ms"));
        }
        sections.getChildren().add(section);
    }

    /**
     * Aggiunge un'istruzione fallita.
     *
     * @param sql il testo
     * @param message l'errore
     */
    public void addError(String sql, String message) {
        count++;
        Label title = new Label(I18n.t("exec.stacked.section", count, firstLine(sql)));
        title.getStyleClass().add("stacked-title");
        Label error = new Label(message);
        error.setWrapText(true);
        error.getStyleClass().add("stacked-error");
        VBox section = new VBox(4, title, error);
        section.getStyleClass().add("stacked-section");
        sections.getChildren().add(section);
    }

    private static Label meta(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("stacked-meta");
        return l;
    }

    private static TableView<List<Object>> grid(ExecutionResult.Rows rows) {
        TableView<List<Object>> table = JavaFxTexts.placeholder(new TableView<>());
        table.getStyleClass().add("stacked-grid");
        A11y.name(table, I18n.t("exec.stacked.grid"));
        List<ColumnInfo> columns = rows.columns();
        for (int i = 0; i < columns.size(); i++) {
            int index = i;
            TableColumn<List<Object>, String> c = new TableColumn<>(columns.get(i).label());
            c.setCellValueFactory(f -> new ReadOnlyStringWrapper(text(f.getValue(), index)));
            c.setPrefWidth(Math.max(70, Math.min(260, columns.get(i).label().length() * 9 + 30)));
            table.getColumns().add(c);
        }
        table.getItems().setAll(rows.rows());
        double visible = Math.max(1, Math.min(VISIBLE_ROWS, rows.rows().size()));
        table.setFixedCellSize(ROW_HEIGHT);
        // L'altezza della griglia segue quella delle righe, che cambia con lo zoom.
        DoubleBinding height = table.fixedCellSizeProperty().multiply(visible).add(30 + 18);
        table.prefHeightProperty().bind(height);
        table.minHeightProperty().bind(height);
        table.maxHeightProperty().bind(height);
        return table;
    }

    private static String text(List<Object> row, int index) {
        if (row == null || index >= row.size()) {
            return "";
        }
        Object v = row.get(index);
        return v == null ? "NULL" : ValueFormats.oneLine(String.valueOf(v));
    }

    private static String firstLine(String sql) {
        return deer.client.app.ui.OneLine.of(sql, 100);
    }
}
