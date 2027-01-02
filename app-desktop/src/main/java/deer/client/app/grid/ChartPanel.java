package deer.client.app.grid;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileWork;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.widgets.PngWriter;
import deer.client.db.AggregateColumn;
import deer.client.db.Aggregation;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.chart.AreaChart;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.Chart;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.PieChart;
import javafx.scene.chart.ScatterChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.StackPane;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;

/**
 * Il pannello «Grafico»: barre, linee, aree, torta, dispersione e serie
 * temporale dalle righe della griglia. Si scelgono la colonna X, una o più
 * colonne Y e la funzione di aggregazione; il calcolo è sulle righe
 * caricate ({@link ChartModel}). Se la griglia viene da una query
 * ({@link ServerSource}), «Aggrega sul server» calcola lo stesso grafico
 * sull'intero risultato con un {@code GROUP BY} scritto dal plugin, dopo
 * averne mostrato l'SQL. «PNG…» salva l'immagine del grafico.
 */
public final class ChartPanel extends BorderPane {
    /** Punti disegnati al massimo in dispersione e serie temporale: ogni punto è un nodo della scena. */
    public static final int MAX_DRAWN = 5_000;
    /** Oltre questi punti in tutto, linee e aree si disegnano senza un segno su ogni punto. */
    private static final int MAX_SYMBOLS = 200;
    /** Spicchi al massimo in una torta: i più piccoli diventano uno solo. */
    static final int MAX_SLICES = 100;

    private final ComboBox<ChartKind> kind = A11y.name(new ComboBox<>(FXCollections.observableArrayList(
            ChartKind.values())), I18n.t("grid.chart.kind"));
    private final ComboBox<Integer> x = A11y.name(new ComboBox<>(), I18n.t("grid.chart.x"));
    private final MenuButton y = new MenuButton(I18n.t("grid.chart.y"));
    private final ComboBox<Aggregation> function = A11y.name(new ComboBox<>(FXCollections.observableArrayList(
            Aggregation.values())), I18n.t("grid.chart.function"));
    private final Button server = new Button(I18n.t("grid.chart.server"));
    private final Button png = new Button(I18n.t("grid.chart.png"));
    private final Label status = new Label();
    private final StackPane holder = new StackPane();
    private final Set<Integer> chosenY = new LinkedHashSet<>();
    private List<ColumnInfo> columns = List.of();
    private List<List<Object>> rows = List.of();
    private boolean allLoaded = true;
    private ServerSource source;
    private Chart chart;
    private boolean updating;
    private FileWork files = FileWork.alone();

    /** Un pannello vuoto. */
    public ChartPanel() {
        getStyleClass().addAll("grid-side-panel", "chart-panel");
        Label title = new Label(I18n.t("grid.chart.title"));
        title.getStyleClass().add("grid-panel-title");
        kind.setConverter(AnalysisTexts.chartKindConverter());
        kind.setValue(ChartKind.BAR);
        function.setConverter(AnalysisTexts.aggregationConverter());
        function.setValue(Aggregation.SUM);
        x.setConverter(new StringConverter<>() {
            @Override
            public String toString(Integer i) {
                return i == null || i < 0 || i >= columns.size() ? "" : columns.get(i).label();
            }

            @Override
            public Integer fromString(String s) {
                return null;
            }
        });
        kind.setOnAction(e -> refresh());
        x.setOnAction(e -> refresh());
        function.setOnAction(e -> refresh());
        server.setOnAction(e -> aggregateOnServer());
        Icons.with(png, Icon.EXPORT);
        png.setOnAction(e -> choosePng());
        status.getStyleClass().add("muted");
        status.setWrapText(true);
        FlowPane tools = new FlowPane(6, 4, title, kind, new Label(I18n.t("grid.chart.x")), x, y, function, server,
                png);
        tools.setAlignment(Pos.CENTER_LEFT);
        tools.getStyleClass().add("grid-panel-header");
        setTop(tools);
        setCenter(holder);
        setBottom(status);
        holder.setMinSize(200, 160);
        refresh();
    }

    /**
     * Le righe da disegnare.
     *
     * @param allLoaded vero se sono tutte le righe del risultato
     */
    public void setData(List<ColumnInfo> columns, List<List<Object>> rows, boolean allLoaded) {
        boolean same = columns.stream().map(ColumnInfo::label).toList()
                .equals(this.columns.stream().map(ColumnInfo::label).toList());
        this.columns = List.copyOf(columns);
        this.rows = rows;
        this.allLoaded = allLoaded;
        if (!same) {
            chooseDefaults();
        }
        refresh();
    }

    /** Da dove rileggere l'intero risultato; {@code null} spegne «Aggrega sul server». */
    public void setServerSource(ServerSource source) {
        this.source = source;
        updateButtons();
    }

    /** Il grafico mostrato, {@code null} se non ce n'è. */
    public Chart chart() {
        return chart;
    }

    /** Il testo sotto il grafico. */
    public String status() {
        return status.getText();
    }

    /** Sceglie tipo, X, Y e funzione, come dai controlli. */
    public void configure(ChartKind k, String xColumn, List<String> yColumns, Aggregation fn) {
        updating = true;
        try {
            kind.setValue(k);
            x.setValue(indexOf(xColumn));
            chosenY.clear();
            for (String name : yColumns) {
                int i = indexOf(name);
                if (i >= 0) {
                    chosenY.add(i);
                }
            }
            function.setValue(fn);
            rebuildYMenu();
        } finally {
            updating = false;
        }
        refresh();
    }

    /**
     * Le scelte di adesso, come le prende {@link #configure}.
     *
     * @param kind il tipo
     * @param x la colonna X, {@code null} se non c'è
     * @param y le colonne Y
     * @param function l'aggregazione
     */
    public record Configuration(ChartKind kind, String x, List<String> y, Aggregation function) {}

    /** Tipo, X, Y e funzione scelti adesso nei controlli. */
    public Configuration configuration() {
        Integer xi = x.getValue();
        return new Configuration(kind.getValue(), xi == null || xi < 0 || xi >= columns.size() ? null
                : columns.get(xi).label(), chosenY.stream().map(i -> columns.get(i).label()).toList(),
                function.getValue());
    }

    private int indexOf(String label) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).label().equals(label)) {
                return i;
            }
        }
        return -1;
    }

    private void chooseDefaults() {
        updating = true;
        try {
            List<Integer> all = new ArrayList<>();
            for (int i = 0; i < columns.size(); i++) {
                all.add(i);
            }
            x.setItems(FXCollections.observableArrayList(all));
            int xi = -1;
            for (int i = 0; i < columns.size() && xi < 0; i++) {
                if (!GridValues.isNumericType(columns.get(i).jdbcType())) {
                    xi = i;
                }
            }
            if (xi < 0 && !columns.isEmpty()) {
                xi = 0;
            }
            x.setValue(xi < 0 ? null : xi);
            chosenY.clear();
            for (int i = 0; i < columns.size(); i++) {
                if (i != xi && GridValues.isNumericType(columns.get(i).jdbcType())) {
                    chosenY.add(i);
                    break;
                }
            }
            function.setValue(chosenY.isEmpty() ? Aggregation.COUNT : Aggregation.SUM);
            if (xi >= 0 && ChartModel.looksTemporal(rows, xi)) {
                kind.setValue(ChartKind.TIME_SERIES);
            } else if (kind.getValue() == ChartKind.TIME_SERIES) {
                kind.setValue(ChartKind.BAR);
            }
            rebuildYMenu();
        } finally {
            updating = false;
        }
    }

    private void rebuildYMenu() {
        y.getItems().clear();
        for (int i = 0; i < columns.size(); i++) {
            int index = i;
            CheckMenuItem item = new CheckMenuItem(columns.get(i).label());
            item.setSelected(chosenY.contains(i));
            item.setOnAction(e -> {
                if (item.isSelected()) {
                    chosenY.add(index);
                } else {
                    chosenY.remove(index);
                }
                updateYText();
                refresh();
            });
            y.getItems().add(item);
        }
        updateYText();
    }

    private void updateYText() {
        List<String> names = chosenY.stream().map(i -> columns.get(i).label()).toList();
        y.setText(names.isEmpty() ? I18n.t("grid.chart.y") : I18n.t("grid.chart.yChosen", String.join(", ", names)));
    }

    private List<String> yNames(Aggregation fn) {
        List<String> out = new ArrayList<>();
        for (int i : chosenY) {
            out.add(AnalysisTexts.aggregation(fn) + " · " + columns.get(i).label());
        }
        return out;
    }

    private void updateButtons() {
        ChartKind k = kind.getValue();
        function.setDisable(k == ChartKind.SCATTER);
        server.setDisable(source == null || k == ChartKind.SCATTER || x.getValue() == null || columns.isEmpty());
        png.setDisable(chart == null);
    }

    /** Ricalcola il grafico sulle righe caricate. */
    public void refresh() {
        if (updating) {
            return;
        }
        Integer xi = x.getValue();
        ChartKind k = kind.getValue();
        Aggregation fn = function.getValue();
        if (xi == null || columns.isEmpty()) {
            setChart(null, I18n.t("grid.chart.empty"));
            return;
        }
        List<Integer> ys = new ArrayList<>(chosenY);
        if (ys.isEmpty() && fn != Aggregation.COUNT && k != ChartKind.SCATTER) {
            setChart(null, I18n.t("grid.chart.chooseY"));
            return;
        }
        String scope = allLoaded ? I18n.t("grid.chart.scopeAll", rows.size())
                : I18n.t("grid.chart.scopeLoaded", rows.size());
        switch (k) {
            case SCATTER -> {
                if (ys.isEmpty()) {
                    setChart(null, I18n.t("grid.chart.chooseY"));
                    return;
                }
                List<String> names = ys.stream().map(i -> columns.get(i).label()).toList();
                List<ChartModel.Points> points = ChartModel.scatter(rows, xi, ys, names);
                setChart(scatterChart(points, null), scope + sampled(points));
            }
            case TIME_SERIES -> {
                List<ChartModel.Points> points = ChartModel.timeSeries(rows, xi, ys, yNames(fn), fn,
                        I18n.t("grid.analysis.rows"));
                setChart(scatterChart(points, zone(rows, xi)), scope + sampled(points));
            }
            default -> {
                ChartModel.Categories data = ChartModel.categories(rows, xi, ys, yNames(fn), fn,
                        I18n.t("grid.analysis.rows"));
                setChart(categoryChart(k, data), scope + (data.truncated()
                        ? " · " + I18n.t("grid.chart.truncated", ChartModel.MAX_CATEGORIES) : "") + excluded(k, data));
            }
        }
    }

    /** Che cosa manca da una torta, o niente. */
    private static String excluded(ChartKind k, ChartModel.Categories data) {
        int n = k == ChartKind.PIE ? ChartModel.negatives(data) : 0;
        return n > 0 ? " · " + I18n.t("grid.chart.negative", n) : "";
    }

    private static String sampled(List<ChartModel.Points> points) {
        int max = points.stream().mapToInt(ChartModel.Points::size).max().orElse(0);
        return max > MAX_DRAWN ? " · " + I18n.t("grid.chart.sampled", MAX_DRAWN, max) : "";
    }

    private void setChart(Chart c, String text) {
        chart = c;
        holder.getChildren().setAll(c == null ? List.of() : List.of(c));
        status.setText(text);
        updateButtons();
    }

    private Chart categoryChart(ChartKind k, ChartModel.Categories data) {
        if (k == ChartKind.PIE) {
            PieChart pie = new PieChart();
            pie.setAnimated(false);
            pie.setLegendVisible(data.categories().size() <= 20);
            // Tutti insieme: a ogni spicchio in più il grafico rifà la legenda di tutti gli altri.
            pie.getData().setAll(ChartModel.slices(data, MAX_SLICES, n -> I18n.t("grid.chart.others", n)).stream()
                    .map(s -> new PieChart.Data(s.name(), s.value())).toList());
            pie.setTitle(data.series().getFirst().name());
            return pie;
        }
        CategoryAxis xAxis = new CategoryAxis();
        NumberAxis yAxis = new NumberAxis();
        xAxis.setLabel(columns.get(x.getValue()).label());
        XYChart<String, Number> c = switch (k) {
            case LINE -> new LineChart<>(xAxis, yAxis);
            case AREA -> new AreaChart<>(xAxis, yAxis);
            default -> new BarChart<>(xAxis, yAxis);
        };
        c.setAnimated(false);
        boolean symbols = data.categories().size() * data.series().size() <= MAX_SYMBOLS;
        if (c instanceof LineChart<String, Number> line) {
            line.setCreateSymbols(symbols);
        } else if (c instanceof AreaChart<String, Number> area) {
            area.setCreateSymbols(symbols);
        }
        // L'asse riceve le categorie in una volta. Se le scopre dalle barre le aggiunge una alla volta, e a ognuna
        // confronta tutte le altre tra loro: con mille categorie erano secondi con la finestra ferma.
        xAxis.setCategories(FXCollections.observableArrayList(new LinkedHashSet<>(data.categories())));
        // Darle a mano spegne l'adattamento dell'asse, che gira le etichette quando non ci stanno.
        xAxis.setAutoRanging(true);
        for (ChartModel.Series s : data.series()) {
            List<XYChart.Data<String, Number>> values = new ArrayList<>(data.categories().size());
            for (int i = 0; i < data.categories().size(); i++) {
                Double v = s.values().get(i);
                if (v != null) {
                    values.add(new XYChart.Data<>(data.categories().get(i), v));
                }
            }
            if (k != ChartKind.BAR) {
                showLonePoint(values);
            }
            c.getData().add(new XYChart.Series<>(s.name(), FXCollections.observableArrayList(values)));
        }
        return c;
    }

    /** Una serie con un punto solo non ha un tratto: senza un segno resterebbe nella legenda e non nel grafico. */
    private static <X> void showLonePoint(List<XYChart.Data<X, Number>> values) {
        if (values.size() == 1) {
            values.getFirst().setNode(new StackPane());
        }
    }

    private static ZoneId zone(List<List<Object>> rows, int column) {
        return AnalysisValues.zone(rows.stream().map(row -> row.get(column)));
    }

    /** @param zone il fuso dell'asse X se è nel tempo, {@code null} se è di numeri */
    private Chart scatterChart(List<ChartModel.Points> points, ZoneId zone) {
        boolean time = zone != null;
        NumberAxis xAxis = new NumberAxis();
        NumberAxis yAxis = new NumberAxis();
        xAxis.setForceZeroInRange(false);
        yAxis.setForceZeroInRange(false);
        xAxis.setLabel(columns.get(x.getValue()).label());
        if (time) {
            xAxis.setTickLabelFormatter(new StringConverter<>() {
                @Override
                public String toString(Number n) {
                    return AnalysisValues.formatMillis(n.doubleValue(), zone);
                }

                @Override
                public Number fromString(String s) {
                    return 0;
                }
            });
        }
        XYChart<Number, Number> c = time ? new LineChart<>(xAxis, yAxis) : new ScatterChart<>(xAxis, yAxis);
        if (c instanceof LineChart<Number, Number> line) {
            line.setCreateSymbols(points.stream().mapToInt(ChartModel.Points::size).sum() <= MAX_SYMBOLS);
        }
        c.setAnimated(false);
        for (ChartModel.Points p : points) {
            int step = Math.max(1, (int) Math.ceil(p.size() / (double) MAX_DRAWN));
            List<XYChart.Data<Number, Number>> values = new ArrayList<>(p.size() / step + 1);
            for (int i = 0; i < p.size(); i += step) {
                values.add(new XYChart.Data<>(p.x()[i], p.y()[i]));
            }
            if (time) {
                showLonePoint(values);
            }
            // La serie nasce con i suoi punti: aggiunti uno alla volta, a ognuno il grafico riguarda tutti gli altri.
            c.getData().add(new XYChart.Series<>(p.name(), FXCollections.observableArrayList(values)));
        }
        return c;
    }

    // ---------------------------------------------------------------- server

    /** L'SQL che «Aggrega sul server» eseguirebbe ora, {@code null} se non si può. */
    public String serverSql() {
        Integer xi = x.getValue();
        ChartKind k = kind.getValue();
        if (source == null || xi == null || k == ChartKind.SCATTER) {
            return null;
        }
        DatabasePlugin p = source.plugin();
        Aggregation fn = function.getValue();
        List<AggregateColumn> values = new ArrayList<>();
        int n = 0;
        for (int i : chosenY) {
            values.add(new AggregateColumn(fn, columns.get(i).label(), "y" + (++n)));
        }
        if (values.isEmpty()) {
            values.add(new AggregateColumn(Aggregation.COUNT, "*", "y1"));
        }
        return p.analysisLimit(p.aggregateQuery(source.query(), List.of(columns.get(xi).label()), values),
                k == ChartKind.TIME_SERIES ? ServerSource.MAX_ROWS : ChartModel.MAX_CATEGORIES);
    }

    /** Esegue «Aggrega sul server», come il pulsante: mostra l'SQL e, se confermato, lo esegue. */
    public void runServerAggregation() {
        aggregateOnServer();
    }

    private void aggregateOnServer() {
        String sql = serverSql();
        if (sql == null || !ServerSqlDialog.confirm(I18n.t("grid.chart.server"), sql)) {
            return;
        }
        ChartKind k = kind.getValue();
        Aggregation fn = function.getValue();
        List<String> names = chosenY.isEmpty() ? List.of(I18n.t("grid.analysis.rows")) : yNames(fn);
        status.setText(I18n.t("grid.server.running"));
        server.setDisable(true);
        Fx.on(source.run(sql), result -> {
            List<List<Object>> got = result.rows();
            String text = I18n.t("grid.chart.scopeServer", got.size());
            if (k == ChartKind.TIME_SERIES) {
                List<Integer> ys = new ArrayList<>();
                for (int i = 1; i <= names.size(); i++) {
                    ys.add(i);
                }
                // Le righe sono già una per istante: la somma di un solo valore è il valore.
                setChart(scatterChart(ChartModel.timeSeries(got, 0, ys, names, Aggregation.SUM, names.getFirst()),
                        zone(got, 0)), text);
            } else {
                ChartModel.Categories data = ChartModel.aggregated(got, names);
                setChart(categoryChart(k, data), text + excluded(k, data));
            }
        }, e -> {
            status.setText("✗ " + Fx.message(e));
            updateButtons();
        });
    }

    // ------------------------------------------------------------------ PNG

    private void choosePng() {
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(this)) {
            return;
        }
        if (chart == null) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("grid.chart.png"));
        chooser.setInitialFileName("grafico.png");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG", "*.png"));
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, getScene() == null ? Fx.owner() : getScene().getWindow());
        if (file == null) {
            return;
        }
        Fx.on(exportPng(file.toPath()), done -> { }, e -> Fx.error(I18n.t("grid.chart.png"), e));
    }

    /**
     * Salva in PNG il grafico mostrato adesso. Va chiamato sul thread JavaFX,
     * che lo fotografa; il file si scrive fuori.
     *
     * @return finisce quando il file è scritto
     */
    public CompletableFuture<Void> exportPng(Path file) {
        if (chart == null) {
            return CompletableFuture.failedFuture(new IOException(I18n.t("grid.chart.empty")));
        }
        try {
            PngWriter.Pixels pixels = PngWriter.pixels(chart.snapshot(null, null));
            return files.run(I18n.t("grid.chart.png"), file, null, () -> {
                PngWriter.write(pixels, file);
                return null;
            });
        } catch (IOException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /** Come si scrivono i file: con il lavoro dell'applicazione, che alla chiusura lo aspetta. */
    public void setFileWork(FileWork files) {
        this.files = files;
    }
}
