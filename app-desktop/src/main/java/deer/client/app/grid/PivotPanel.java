package deer.client.app.grid;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileWork;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.db.Aggregation;
import deer.client.db.ColumnInfo;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;

/**
 * Il pannello «Pivot»: si scelgono le colonne che fanno le righe, quelle che
 * fanno le colonne, il valore e la funzione; la tabella si calcola sulle
 * righe caricate ({@link PivotTable}) con i totali di riga, di colonna e
 * generale, e si salva in CSV.
 */
public final class PivotPanel extends BorderPane {
    private final MenuButton rowsChooser = new MenuButton(I18n.t("grid.pivot.rows"));
    private final MenuButton columnsChooser = new MenuButton(I18n.t("grid.pivot.columns"));
    private final ComboBox<Integer> value = A11y.name(new ComboBox<>(), I18n.t("grid.pivot.value"));
    private final ComboBox<Aggregation> function = A11y.name(new ComboBox<>(FXCollections.observableArrayList(
            Aggregation.values())), I18n.t("grid.pivot.function"));
    private final Button csv = new Button(I18n.t("grid.pivot.csv"));
    private FileWork files = FileWork.alone();
    private final Label status = new Label();
    private final TableView<List<Object>> table = A11y.name(new TableView<>(), I18n.t("grid.pivot.access"));
    private final Set<Integer> rowDims = new LinkedHashSet<>();
    private final Set<Integer> columnDims = new LinkedHashSet<>();
    private List<ColumnInfo> columns = List.of();
    private List<List<Object>> rows = List.of();
    private PivotTable pivot;
    private boolean updating;

    /** Un pannello vuoto. */
    public PivotPanel() {
        getStyleClass().addAll("grid-side-panel", "pivot-panel");
        Label title = new Label(I18n.t("grid.pivot.title"));
        title.getStyleClass().add("grid-panel-title");
        value.setConverter(new StringConverter<>() {
            @Override
            public String toString(Integer i) {
                return i == null ? "" : i < 0 ? I18n.t("grid.analysis.rows")
                        : i < columns.size() ? columns.get(i).label() : "";
            }

            @Override
            public Integer fromString(String s) {
                return null;
            }
        });
        function.setConverter(AnalysisTexts.aggregationConverter());
        function.setValue(Aggregation.SUM);
        value.setOnAction(e -> refresh());
        function.setOnAction(e -> refresh());
        Icons.with(csv, Icon.EXPORT);
        csv.setOnAction(e -> chooseCsv());
        status.getStyleClass().add("muted");
        table.setPlaceholder(new Label(I18n.t("grid.pivot.empty")));
        table.setRowFactory(t -> new TableRow<>() {
            @Override
            protected void updateItem(List<Object> item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove("pivot-total");
                if (!empty && item != null && getIndex() == getTableView().getItems().size() - 1) {
                    getStyleClass().add("pivot-total");
                }
            }
        });
        FlowPane tools = new FlowPane(6, 4, title, rowsChooser, columnsChooser, new Label(I18n.t("grid.pivot.value")),
                value, function, csv);
        tools.setAlignment(Pos.CENTER_LEFT);
        tools.getStyleClass().add("grid-panel-header");
        setTop(tools);
        setCenter(table);
        setBottom(status);
    }

    /** Le righe da riassumere. Le scelte restano se le colonne sono le stesse. */
    public void setData(List<ColumnInfo> columns, List<List<Object>> rows) {
        boolean same = columns.stream().map(ColumnInfo::label).toList()
                .equals(this.columns.stream().map(ColumnInfo::label).toList());
        this.columns = List.copyOf(columns);
        this.rows = rows;
        if (!same) {
            rowDims.clear();
            columnDims.clear();
            updating = true;
            try {
                List<Integer> values = new ArrayList<>();
                values.add(-1);
                for (int i = 0; i < columns.size(); i++) {
                    values.add(i);
                }
                value.setItems(FXCollections.observableArrayList(values));
                int numeric = -1;
                for (int i = 0; i < columns.size() && numeric < 0; i++) {
                    if (GridValues.isNumericType(columns.get(i).jdbcType())) {
                        numeric = i;
                    }
                }
                value.setValue(numeric);
                function.setValue(numeric < 0 ? Aggregation.COUNT : Aggregation.SUM);
            } finally {
                updating = false;
            }
            rebuildChoosers();
        }
        refresh();
    }

    /** Sceglie le colonne per nome, il valore ({@code null} per contare le righe) e la funzione. */
    public void configure(List<String> rowNames, List<String> columnNames, String valueName, Aggregation fn) {
        updating = true;
        try {
            rowDims.clear();
            columnDims.clear();
            for (int i = 0; i < columns.size(); i++) {
                if (rowNames.contains(columns.get(i).label())) {
                    rowDims.add(i);
                }
                if (columnNames.contains(columns.get(i).label())) {
                    columnDims.add(i);
                }
            }
            int v = -1;
            for (int i = 0; i < columns.size(); i++) {
                if (columns.get(i).label().equals(valueName)) {
                    v = i;
                }
            }
            value.setValue(v);
            function.setValue(fn);
            rebuildChoosers();
        } finally {
            updating = false;
        }
        refresh();
    }

    /** La pivot calcolata, {@code null} se non ce n'è. */
    public PivotTable pivot() {
        return pivot;
    }

    /** Le righe mostrate nella tabella, totali compresi. */
    public List<List<Object>> shownRows() {
        return List.copyOf(table.getItems());
    }

    private void rebuildChoosers() {
        fill(rowsChooser, rowDims);
        fill(columnsChooser, columnDims);
    }

    private void fill(MenuButton chooser, Set<Integer> chosen) {
        chooser.getItems().clear();
        for (int i = 0; i < columns.size(); i++) {
            int index = i;
            CheckMenuItem item = new CheckMenuItem(columns.get(i).label());
            item.setSelected(chosen.contains(i));
            item.setOnAction(e -> {
                if (item.isSelected()) {
                    chosen.add(index);
                } else {
                    chosen.remove(index);
                }
                refresh();
            });
            chooser.getItems().add(item);
        }
    }

    private List<String> names(Set<Integer> dims) {
        return dims.stream().map(i -> columns.get(i).label()).toList();
    }

    /** Ricalcola la pivot. */
    public void refresh() {
        if (updating) {
            return;
        }
        rowsChooser.setText(rowDims.isEmpty() ? I18n.t("grid.pivot.rows")
                : I18n.t("grid.pivot.rowsChosen", String.join(", ", names(rowDims))));
        columnsChooser.setText(columnDims.isEmpty() ? I18n.t("grid.pivot.columns")
                : I18n.t("grid.pivot.columnsChosen", String.join(", ", names(columnDims))));
        table.getColumns().clear();
        table.getItems().clear();
        pivot = null;
        csv.setDisable(true);
        if (columns.isEmpty() || rowDims.isEmpty() && columnDims.isEmpty()) {
            status.setText(I18n.t("grid.pivot.choose"));
            return;
        }
        Integer v = value.getValue();
        Aggregation fn = function.getValue();
        try {
            pivot = PivotTable.compute(rows, List.copyOf(rowDims), List.copyOf(columnDims), v == null ? -1 : v, fn);
        } catch (PivotTable.TooLargeException e) {
            status.setText(I18n.t("grid.pivot.tooLarge", PivotTable.MAX_COLUMNS, PivotTable.MAX_ROWS));
            return;
        }
        buildTable();
        csv.setDisable(false);
        status.setText(I18n.t("grid.pivot.summary", pivot.rowKeys().size(), pivot.columnKeys().size(), rows.size()));
    }

    private void buildTable() {
        List<String> rowNames = names(rowDims);
        int k = 0;
        for (String name : rowNames) {
            table.getColumns().add(column(name, k++));
        }
        boolean noColumns = columnDims.isEmpty();
        Integer v = value.getValue();
        String valueLabel = (v == null || v < 0 ? I18n.t("grid.analysis.rows")
                : AnalysisTexts.aggregation(function.getValue()) + " · " + columns.get(v).label());
        if (noColumns) {
            table.getColumns().add(column(valueLabel, k++));
        } else {
            for (List<Object> key : pivot.columnKeys()) {
                table.getColumns().add(column(PivotTable.label(key), k++));
            }
            table.getColumns().add(column(I18n.t("grid.pivot.total"), k++));
        }
        List<List<Object>> lines = new ArrayList<>();
        for (int r = 0; r < pivot.rowKeys().size(); r++) {
            List<Object> line = AnalysisValues.keyCells(pivot.rowKeys().get(r));
            line.addAll(pivot.cells().get(r));
            if (!noColumns) {
                line.add(pivot.rowTotals().get(r));
            }
            lines.add(line);
        }
        List<Object> totals = new ArrayList<>();
        for (int i = 0; i < rowNames.size(); i++) {
            totals.add(i == 0 ? I18n.t("grid.pivot.total") : "");
        }
        if (rowNames.isEmpty() && !noColumns) {
            // Senza colonne «righe» la tabella ha una sola riga: quella dei totali.
            table.getItems().setAll(List.of(withTotal(new ArrayList<>(pivot.columnTotals()))));
            return;
        }
        totals.addAll(pivot.columnTotals());
        if (!noColumns) {
            totals.add(pivot.grandTotal());
        }
        lines.add(totals);
        table.getItems().setAll(lines);
    }

    private List<Object> withTotal(List<Object> line) {
        line.add(pivot.grandTotal());
        return line;
    }

    private TableColumn<List<Object>, Object> column(String title, int index) {
        TableColumn<List<Object>, Object> col = new TableColumn<>(title);
        col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(index < cd.getValue().size()
                ? cd.getValue().get(index) : null));
        col.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(Object item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove("cell-number");
                if (empty) {
                    setText(null);
                } else {
                    setText(item == null ? "" : item instanceof BigDecimal b ? b.stripTrailingZeros().toPlainString()
                            : GridValues.text(item));
                    if (item instanceof Number) {
                        getStyleClass().add("cell-number");
                    }
                }
            }
        });
        col.setComparator(GridValues.ORDER);
        col.setPrefWidth(Math.max(70, Math.min(220, title.length() * 8 + 30)));
        return col;
    }

    /** La pivot in CSV, {@code null} se non ce n'è. */
    public String csv() {
        if (pivot == null) {
            return null;
        }
        Integer v = value.getValue();
        String valueLabel = v == null || v < 0 ? I18n.t("grid.analysis.rows") : columns.get(v).label();
        return pivot.toCsv(names(rowDims), I18n.t("grid.pivot.total"), valueLabel);
    }

    private void chooseCsv() {
        if (csv() == null) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("grid.pivot.csv"));
        chooser.setInitialFileName("pivot.csv");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV", "*.csv"));
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, getScene() == null ? Fx.owner() : getScene().getWindow());
        if (file == null) {
            return;
        }
        Fx.on(writeCsv(file.toPath()), done -> { }, e -> Fx.error(I18n.t("grid.pivot.csv"), e));
    }

    /**
     * Scrive in CSV, in UTF-8, la pivot mostrata adesso; il file si scrive fuori
     * dal thread JavaFX.
     *
     * @return finisce quando il file è scritto
     */
    public CompletableFuture<Path> writeCsv(Path file) {
        String text = csv();
        if (text == null) {
            return CompletableFuture.failedFuture(new IOException(I18n.t("grid.pivot.choose")));
        }
        return files.run(I18n.t("grid.pivot.csv"), file, null, () -> Files.writeString(file, text,
                StandardCharsets.UTF_8));
    }

    /** Come si scrivono i file: con il lavoro dell'applicazione, che alla chiusura lo aspetta. */
    public void setFileWork(FileWork files) {
        this.files = files;
    }
}
