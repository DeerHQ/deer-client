package deer.client.app.grid;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileWork;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.db.AggregateColumn;
import deer.client.db.Aggregation;
import deer.client.db.AnalysisSql;
import deer.client.db.ColumnInfo;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.RowWriter;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Window;
import javafx.util.StringConverter;

/**
 * Il pannello «Pivot»: si scelgono le colonne che fanno le righe, quelle che
 * fanno le colonne, il valore e la funzione; la tabella si calcola sulle
 * righe caricate ({@link PivotTable}) o dal database, con i totali di riga, di
 * colonna e generale. Si apre fino alle righe di una cella, si salva la
 * definizione e si esporta in CSV o Excel.
 */
public final class PivotPanel extends BorderPane {
    private final MenuButton rowsChooser = new MenuButton(I18n.t("grid.pivot.rows"));
    private final MenuButton columnsChooser = new MenuButton(I18n.t("grid.pivot.columns"));
    private final ComboBox<Integer> value = A11y.name(new ComboBox<>(), I18n.t("grid.pivot.value"));
    private final ComboBox<Aggregation> function = A11y.name(new ComboBox<>(FXCollections.observableArrayList(
            Aggregation.values())), I18n.t("grid.pivot.function"));
    private final Button csv = new Button(I18n.t("grid.pivot.csv"));
    private final Button excel = new Button(I18n.t("grid.pivot.excel"));
    private final Button save = new Button(I18n.t("grid.pivot.save"));
    private final Button open = new Button(I18n.t("grid.pivot.open"));
    private final Button addValue = new Button(I18n.t("grid.pivot.addValue"));
    private final CheckBox onServer = new CheckBox(I18n.t("grid.pivot.server"));
    private final Button calculate = new Button(I18n.t("grid.pivot.calculate"));
    /** I valori oltre il primo. */
    private final FlowPane extras = new FlowPane(6, 4);
    private final List<Extra> extraRows = new ArrayList<>();
    private ServerSource source;
    /** I risultati del database, uno per valore; vuoti finché non si calcola. */
    private List<PivotTable> serverPivots = List.of();
    private boolean allLoaded = true;
    /** Le pivot mostrate, una per valore, e le intestazioni della tabella. */
    private List<PivotTable> pivots = List.of();
    private List<String> header = List.of();

    private record Extra(ComboBox<Integer> value, ComboBox<Aggregation> function) {}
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
        value.setConverter(valueConverter());
        function.setConverter(AnalysisTexts.aggregationConverter());
        function.setValue(Aggregation.SUM);
        value.setOnAction(e -> changed());
        function.setOnAction(e -> changed());
        addValue.setOnAction(e -> {
            addExtra(value.getValue(), function.getValue());
            changed();
        });
        Icons.with(excel, Icon.EXPORT);
        excel.setOnAction(e -> chooseExcel());
        save.setOnAction(e -> chooseSave());
        open.setOnAction(e -> chooseOpen());
        onServer.setDisable(true);
        onServer.setOnAction(e -> changed());
        calculate.setOnAction(e -> runOnServer());
        calculate.managedProperty().bind(calculate.visibleProperty());
        calculate.visibleProperty().bind(onServer.selectedProperty());
        status.setWrapText(true);
        table.getSelectionModel().setCellSelectionEnabled(true);
        table.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER && !table.getSelectionModel().getSelectedCells().isEmpty()) {
                var cell = table.getSelectionModel().getSelectedCells().getFirst();
                drill(cell.getRow(), cell.getColumn());
                e.consume();
            }
        });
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
                value, function, addValue, extras, onServer, calculate, csv, excel, save, open);
        tools.setAlignment(Pos.CENTER_LEFT);
        tools.getStyleClass().add("grid-panel-header");
        setTop(tools);
        setCenter(table);
        setBottom(status);
    }

    /** Da dove rileggere l'intero risultato; {@code null} se non si può. */
    public void setServerSource(ServerSource source) {
        this.source = source;
        serverPivots = List.of();
        onServer.setDisable(source == null);
        if (source == null) {
            onServer.setSelected(false);
        }
        refresh();
    }

    /** Le righe da riassumere. Le scelte restano se le colonne sono le stesse. */
    public void setData(List<ColumnInfo> columns, List<List<Object>> rows) {
        setData(columns, rows, true);
    }

    /** Come {@link #setData(List, List)}; {@code allLoaded} dice se sono tutte le righe del risultato. */
    public void setData(List<ColumnInfo> columns, List<List<Object>> rows, boolean allLoaded) {
        this.allLoaded = allLoaded;
        boolean same = columns.stream().map(ColumnInfo::label).toList()
                .equals(this.columns.stream().map(ColumnInfo::label).toList());
        this.columns = List.copyOf(columns);
        this.rows = rows;
        if (!same) {
            rowDims.clear();
            columnDims.clear();
            serverPivots = List.of();
            extraRows.clear();
            extras.getChildren().clear();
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
            extraRows.clear();
            extras.getChildren().clear();
            serverPivots = List.of();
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
                changed();
            });
            chooser.getItems().add(item);
        }
    }

    private List<String> names(Set<Integer> dims) {
        return dims.stream().map(i -> columns.get(i).label()).toList();
    }

    private StringConverter<Integer> valueConverter() {
        return new StringConverter<>() {
            @Override
            public String toString(Integer i) {
                return i == null ? "" : i < 0 ? I18n.t("grid.analysis.rows")
                        : i < columns.size() ? columns.get(i).label() : "";
            }

            @Override
            public Integer fromString(String s) {
                return null;
            }
        };
    }

    private void addExtra(Integer column, Aggregation fn) {
        ComboBox<Integer> v = A11y.name(new ComboBox<>(value.getItems()), I18n.t("grid.pivot.value"));
        v.setConverter(valueConverter());
        v.setValue(column);
        ComboBox<Aggregation> f = A11y.name(new ComboBox<>(function.getItems()), I18n.t("grid.pivot.function"));
        f.setConverter(AnalysisTexts.aggregationConverter());
        f.setValue(fn);
        v.setOnAction(e -> changed());
        f.setOnAction(e -> changed());
        Extra extra = new Extra(v, f);
        Button remove = A11y.name(new Button("−"), I18n.t("grid.pivot.removeValue"));
        HBox line = new HBox(4, v, f, remove);
        remove.setOnAction(e -> {
            extraRows.remove(extra);
            extras.getChildren().remove(line);
            changed();
        });
        extraRows.add(extra);
        extras.getChildren().add(line);
    }

    /** Una scelta è cambiata: ciò che il database aveva calcolato non vale più. */
    private void changed() {
        if (!updating) {
            serverPivots = List.of();
            refresh();
        }
    }

    /** I valori scelti: posizione della colonna (-1 per contare le righe) e funzione. */
    private List<int[]> measures() {
        List<int[]> out = new ArrayList<>();
        out.add(measure(value.getValue(), function.getValue()));
        extraRows.forEach(e -> out.add(measure(e.value().getValue(), e.function().getValue())));
        return out;
    }

    private static int[] measure(Integer column, Aggregation fn) {
        int c = column == null ? -1 : column;
        return new int[] {c, (c < 0 ? Aggregation.COUNT : fn).ordinal()};
    }

    private String measureName(int[] m) {
        return m[0] < 0 ? I18n.t("grid.analysis.rows")
                : AnalysisTexts.aggregation(Aggregation.values()[m[1]]) + " · " + columns.get(m[0]).label();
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
        pivots = List.of();
        csv.setDisable(true);
        excel.setDisable(true);
        boolean chosen = !columns.isEmpty() && (!rowDims.isEmpty() || !columnDims.isEmpty());
        save.setDisable(!chosen);
        addValue.setDisable(columns.isEmpty());
        calculate.setDisable(!chosen);
        if (!chosen) {
            status.setText(I18n.t("grid.pivot.choose"));
            return;
        }
        if (onServer.isSelected()) {
            if (serverPivots.isEmpty()) {
                status.setText(I18n.t("grid.pivot.pressCalculate"));
                return;
            }
            pivots = serverPivots;
        } else {
            List<PivotTable> computed = new ArrayList<>();
            try {
                for (int[] m : measures()) {
                    computed.add(PivotTable.compute(rows, List.copyOf(rowDims), List.copyOf(columnDims), m[0],
                            Aggregation.values()[m[1]]));
                }
            } catch (PivotTable.TooLargeException e) {
                status.setText(I18n.t("grid.pivot.tooLarge", PivotTable.MAX_COLUMNS, PivotTable.MAX_ROWS));
                return;
            }
            pivots = computed;
        }
        pivot = pivots.getFirst();
        buildTable();
        csv.setDisable(false);
        excel.setDisable(false);
        status.setText(onServer.isSelected()
                ? I18n.t("grid.pivot.summaryServer", pivot.rowKeys().size(), pivot.columnKeys().size())
                : I18n.t(allLoaded ? "grid.pivot.summary" : "grid.pivot.summaryPartial", pivot.rowKeys().size(),
                        pivot.columnKeys().size(), rows.size()));
    }

    private void buildTable() {
        List<String> rowNames = names(rowDims);
        List<int[]> measures = measures();
        boolean noColumns = columnDims.isEmpty();
        boolean many = measures.size() > 1;
        List<String> titles = new ArrayList<>(rowNames);
        for (int c = 0; !noColumns && c < pivot.columnKeys().size(); c++) {
            for (int[] m : measures) {
                String key = PivotTable.label(pivot.columnKeys().get(c));
                titles.add(many ? key + " · " + measureName(m) : key);
            }
        }
        for (int[] m : measures) {
            titles.add(noColumns ? measureName(m)
                    : many ? I18n.t("grid.pivot.total") + " · " + measureName(m) : I18n.t("grid.pivot.total"));
        }
        header = titles;
        for (int i = 0; i < titles.size(); i++) {
            table.getColumns().add(column(titles.get(i), i));
        }
        List<List<Object>> lines = new ArrayList<>();
        // Senza colonne «righe» la tabella ha la sola riga dei totali.
        int details = rowNames.isEmpty() ? 0 : pivot.rowKeys().size();
        for (int r = 0; r < details; r++) {
            List<Object> line = AnalysisValues.keyCells(pivot.rowKeys().get(r));
            for (int c = 0; !noColumns && c < pivot.columnKeys().size(); c++) {
                for (PivotTable p : pivots) {
                    line.add(p.cells().get(r).get(c));
                }
            }
            for (PivotTable p : pivots) {
                line.add(p.rowTotals().get(r));
            }
            lines.add(line);
        }
        List<Object> totals = new ArrayList<>();
        for (int i = 0; i < rowNames.size(); i++) {
            totals.add(i == 0 ? I18n.t("grid.pivot.total") : "");
        }
        for (int c = 0; !noColumns && c < pivot.columnKeys().size(); c++) {
            for (PivotTable p : pivots) {
                totals.add(p.columnTotals().get(c));
            }
        }
        for (PivotTable p : pivots) {
            totals.add(p.grandTotal());
        }
        lines.add(totals);
        table.getItems().setAll(lines);
    }

    // ------------------------------------------------------------------ dal database

    private record Grouped(ServerSource from, String query, List<String> names) {}

    /** La query con nomi di colonna tutti diversi, se serve. */
    private Grouped grouped() {
        List<String> labels = columns.stream().map(ColumnInfo::label).toList();
        List<String> unique = AnalysisSql.uniqueNames(labels);
        return new Grouped(source, unique.equals(labels) ? source.query()
                : source.plugin().renamedColumnsQuery(source.query(), unique), unique);
    }

    private void runOnServer() {
        if (source == null) {
            return;
        }
        Grouped g = grouped();
        List<int[]> measures = measures();
        List<AggregateColumn> values = new ArrayList<>();
        for (int i = 0; i < measures.size(); i++) {
            int[] m = measures.get(i);
            values.add(new AggregateColumn(Aggregation.values()[m[1]], m[0] < 0 ? "*" : g.names().get(m[0]),
                    "deer_v" + i));
        }
        List<String> r = rowDims.stream().map(g.names()::get).toList();
        List<String> c = columnDims.stream().map(g.names()::get).toList();
        List<String> both = new ArrayList<>(r);
        c.stream().filter(n -> !r.contains(n)).forEach(both::add);
        // Una colonna sia nelle righe sia nelle colonne darebbe due volte lo stesso nome.
        if (both.size() != r.size() + c.size()) {
            status.setText(I18n.t("grid.pivot.sameColumn"));
            return;
        }
        List<String> sql = new ArrayList<>();
        for (List<String> keys : List.of(both, r, c, List.<String>of())) {
            sql.add(source.plugin().analysisLimit(source.plugin().aggregateQuery(g.query(), keys, values),
                    ServerSource.MAX_ROWS + 1));
        }
        if (!ServerSqlDialog.confirm(I18n.t("grid.pivot.server"), String.join(";\n\n", sql) + ";")) {
            return;
        }
        ServerSource from = g.from();
        List<List<List<Object>>> results = new ArrayList<>();
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (String q : sql) {
            chain = chain.thenCompose(x -> from.run(q)).thenAccept(read -> results.add(read.rows()));
        }
        calculate.setDisable(true);
        status.setText(I18n.t("grid.pivot.calculating"));
        int rowCount = r.size();
        int columnCount = c.size();
        Fx.on(chain, done -> {
            calculate.setDisable(false);
            // Nel frattempo il risultato o le scelte possono essere cambiati.
            if (from != source || !sameMeasures(measures)) {
                return;
            }
            if (results.stream().anyMatch(x -> x.size() > ServerSource.MAX_ROWS)) {
                status.setText(I18n.t("grid.pivot.tooManyGroups", ServerSource.MAX_ROWS));
                return;
            }
            try {
                List<PivotTable> computed = new ArrayList<>();
                List<Object> grand = results.get(3).isEmpty() ? List.of() : results.get(3).getFirst();
                for (int i = 0; i < measures.size(); i++) {
                    computed.add(PivotTable.fromGroups(results.get(0), results.get(1), results.get(2), grand,
                            rowCount, columnCount, i));
                }
                serverPivots = computed;
                refresh();
            } catch (PivotTable.TooLargeException e) {
                status.setText(I18n.t("grid.pivot.tooLarge", PivotTable.MAX_COLUMNS, PivotTable.MAX_ROWS));
            }
        }, e -> {
            calculate.setDisable(false);
            status.setText(Fx.message(e));
        });
    }

    private boolean sameMeasures(List<int[]> other) {
        List<int[]> now = measures();
        return now.size() == other.size() && java.util.stream.IntStream.range(0, now.size())
                .allMatch(i -> Arrays.equals(now.get(i), other.get(i)));
    }

    // ------------------------------------------------------------------ righe di una cella

    /** La chiave di riga e di colonna di una cella; {@code null} vale «tutte». */
    private void drill(int row, int column) {
        if (pivot == null || row < 0 || column < 0) {
            return;
        }
        boolean detail = !rowDims.isEmpty() && row < pivot.rowKeys().size();
        int data = column - rowDims.size();
        int keyIndex = data < 0 || columnDims.isEmpty() ? -1 : data / pivots.size();
        List<Integer> dims = new ArrayList<>();
        List<Object> key = new ArrayList<>();
        if (detail) {
            dims.addAll(rowDims);
            key.addAll(pivot.rowKeys().get(row));
        }
        if (keyIndex >= 0 && keyIndex < pivot.columnKeys().size()) {
            dims.addAll(columnDims);
            key.addAll(pivot.columnKeys().get(keyIndex));
        }
        if (!onServer.isSelected()) {
            showRows(rowsOf(rows, dims, key), columns, !allLoaded, false);
            return;
        }
        Grouped g = grouped();
        List<String> where = new ArrayList<>();
        SqlLiterals.Dialect dialect = SqlLiterals.Dialect.of(source.plugin());
        try {
            for (int i = 0; i < dims.size(); i++) {
                String name = source.plugin().quoteIdentifier(g.names().get(dims.get(i)));
                Object v = key.get(i);
                where.add(v == null ? name + " IS NULL"
                        : name + " = " + SqlLiterals.literal(v, columns.get(dims.get(i)).jdbcType(), dialect));
            }
        } catch (IllegalArgumentException e) {
            status.setText(e.getMessage());
            return;
        }
        String sql = source.plugin().analysisLimit("SELECT * FROM " + source.plugin().derivedTable(g.query())
                + (where.isEmpty() ? "" : "\nWHERE " + String.join(" AND ", where)), ServerSource.MAX_ROWS + 1);
        if (!ServerSqlDialog.confirm(I18n.t("grid.pivot.drillTitle"), sql)) {
            return;
        }
        Fx.on(source.run(sql), read -> {
            boolean cut = read.rows().size() > ServerSource.MAX_ROWS;
            showRows(cut ? read.rows().subList(0, ServerSource.MAX_ROWS) : read.rows(), read.columns(), false, cut);
        }, e -> status.setText(Fx.message(e)));
    }

    /** Le righe che hanno quei valori in quelle colonne. */
    static List<List<Object>> rowsOf(List<List<Object>> rows, List<Integer> dims, List<Object> key) {
        List<String> wanted = key.stream().map(AnalysisValues::identity).toList();
        return rows.stream().filter(r -> java.util.stream.IntStream.range(0, dims.size()).allMatch(i -> {
            int d = dims.get(i);
            return AnalysisValues.identity(d < r.size() ? r.get(d) : null).equals(wanted.get(i));
        })).toList();
    }

    private void showRows(List<List<Object>> found, List<ColumnInfo> shown, boolean partial, boolean cut) {
        TableView<List<Object>> view = A11y.name(new TableView<>(), I18n.t("grid.pivot.drillTitle"));
        for (int i = 0; i < shown.size(); i++) {
            view.getColumns().add(column(shown.get(i).label(), i, false));
        }
        view.getItems().setAll(found);
        view.setPrefSize(760, 420);
        Label note = new Label(cut ? I18n.t("grid.pivot.drillCut", ServerSource.MAX_ROWS)
                : I18n.t(partial ? "grid.pivot.drillPartial" : "grid.pivot.drillCount", found.size()));
        note.setWrapText(true);
        Dialog<ButtonType> d = new Dialog<>();
        d.initOwner(getScene() == null ? Fx.owner() : getScene().getWindow());
        d.initModality(Modality.NONE);
        d.setResizable(true);
        d.setTitle(I18n.t("grid.pivot.drillTitle"));
        d.getDialogPane().setContent(new VBox(8, note, view));
        d.getDialogPane().getButtonTypes().setAll(ButtonType.CLOSE);
        d.getDialogPane().getStyleClass().add("grid-dialog");
        d.show();
    }

    // ------------------------------------------------------------------ salvare

    /** La definizione di ciò che è scelto adesso. */
    public PivotSpec spec() {
        List<PivotSpec.Measure> values = new ArrayList<>();
        for (int[] m : measures()) {
            values.add(new PivotSpec.Measure(m[0] < 0 ? null : columns.get(m[0]).label(),
                    Aggregation.values()[m[1]]));
        }
        return new PivotSpec(names(rowDims), names(columnDims), values, onServer.isSelected());
    }

    /**
     * Applica una definizione salvata.
     *
     * @return falso, senza cambiare nulla, se il risultato non ha tutte le sue colonne
     */
    public boolean apply(PivotSpec spec) {
        List<String> labels = columns.stream().map(ColumnInfo::label).toList();
        if (!labels.containsAll(spec.rows()) || !labels.containsAll(spec.columns())
                || spec.measures().stream().anyMatch(m -> m.column() != null && !labels.contains(m.column()))) {
            return false;
        }
        PivotSpec.Measure first = spec.measures().getFirst();
        onServer.setSelected(spec.onServer() && source != null);
        configure(spec.rows(), spec.columns(), first.column(), first.function());
        updating = true;
        try {
            spec.measures().stream().skip(1).forEach(m -> addExtra(labels.indexOf(m.column()), m.function()));
        } finally {
            updating = false;
        }
        refresh();
        return true;
    }

    private Window window() {
        return getScene() == null ? Fx.owner() : getScene().getWindow();
    }

    private static FileChooser chooser(String title, String name, String type, String pattern) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.setInitialFileName(name);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(type, pattern));
        return chooser;
    }

    private void chooseSave() {
        File file = FileDialogs.save(FileDialogs.Kind.OTHER,
                chooser(I18n.t("grid.pivot.save"), "pivot.deerpivot", "Pivot", "*.deerpivot"), window());
        if (file == null) {
            return;
        }
        String text = spec().write();
        Fx.on(files.run(I18n.t("grid.pivot.save"), file.toPath(), null,
                () -> Files.writeString(file.toPath(), text, StandardCharsets.UTF_8)), done -> { },
                e -> Fx.error(I18n.t("grid.pivot.save"), e));
    }

    private void chooseOpen() {
        File file = FileDialogs.open(FileDialogs.Kind.OTHER,
                chooser(I18n.t("grid.pivot.open"), "", "Pivot", "*.deerpivot"), window());
        if (file == null) {
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return PivotSpec.read(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), spec -> {
            if (!apply(spec)) {
                status.setText(I18n.t("grid.pivot.missingColumns"));
            }
        }, e -> Fx.error(I18n.t("grid.pivot.open"), e));
    }

    private void chooseExcel() {
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(this)) {
            return;
        }
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT,
                chooser(I18n.t("grid.pivot.excel"), "pivot.xlsx", "Excel", "*.xlsx"), window());
        if (file != null) {
            Fx.on(writeExcel(file.toPath()), done -> { }, e -> Fx.error(I18n.t("grid.pivot.excel"), e));
        }
    }

    /** Scrive in Excel la tabella mostrata adesso, fuori dal thread JavaFX. */
    public CompletableFuture<Path> writeExcel(Path file) {
        if (pivot == null) {
            return CompletableFuture.failedFuture(new IOException(I18n.t("grid.pivot.choose")));
        }
        List<ColumnInfo> cols = header.stream().map(t -> new ColumnInfo(t, "", java.sql.Types.OTHER)).toList();
        List<List<Object>> lines = shownRows();
        return files.run(I18n.t("grid.pivot.excel"), file, null, () -> {
            try (RowWriter writer = Exporters.open(ExportFormat.XLSX, file, ExportOptions.defaults())) {
                writer.start(cols);
                for (List<Object> line : lines) {
                    writer.row(line);
                }
                writer.end();
            }
            return file;
        });
    }

    private TableColumn<List<Object>, Object> column(String title, int index) {
        return column(title, index, true);
    }

    private TableColumn<List<Object>, Object> column(String title, int index, boolean drills) {
        TableColumn<List<Object>, Object> col = new TableColumn<>(title);
        col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(index < cd.getValue().size()
                ? cd.getValue().get(index) : null));
        col.setCellFactory(c -> new TableCell<>() {
            {
                setOnMouseClicked(e -> {
                    if (drills && e.getClickCount() == 2 && !isEmpty()) {
                        drill(getIndex(), getTableView().getColumns().indexOf(getTableColumn()));
                    }
                });
            }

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
        // Nella pivot la posizione di una cella dice quali righe la compongono.
        col.setSortable(!drills);
        col.setReorderable(!drills);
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
        if (!extraRows.isEmpty()) {
            return PivotTable.csv(header, shownRows());
        }
        return pivot.toCsv(names(rowDims), I18n.t("grid.pivot.total"), valueLabel);
    }

    private void chooseCsv() {
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(this)) {
            return;
        }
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
