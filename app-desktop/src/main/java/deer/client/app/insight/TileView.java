package deer.client.app.insight;

import deer.client.analysis.dashboard.ReadOnlySql;
import deer.client.analysis.dashboard.Tile;
import deer.client.analysis.dashboard.TileHistory;
import deer.client.analysis.growth.GrowthStore;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.FxPeriodic;
import deer.client.app.I18n;
import deer.client.app.automation.Automation;
import deer.client.app.automation.AutomationTexts;
import deer.client.app.grid.ChartModel;
import deer.client.app.ui.JavaFxTexts;
import deer.client.core.ConnectionProfile;
import deer.client.engine.TextRows;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.Node;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.PieChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;

/**
 * Una tessera di una dashboard: legge i dati (una query di sola lettura
 * sulla connessione, o la crescita dal file locale), li mostra nel modo
 * scelto e, se ha un intervallo, si aggiorna da sola.
 */
final class TileView extends BorderPane {
    /** Righe massime lette da una query. */
    static final int MAX_ROWS = 500;
    /** Punti tenuti per i grafici nel tempo. */
    static final int HISTORY = 120;
    /** Barre e fette massime. */
    static final int MAX_ITEMS = 30;
    /** Sotto questa distanza da un intero, i decimali sono errore del calcolo. */
    private static final BigDecimal ALMOST_WHOLE = new BigDecimal("1e-9");

    record ChartKey(String label, int occurrence) {}

    record ChartValue(String label, BigDecimal value) {}

    private final AppContext app;
    private final Tile tile;
    private final TileHistory history;
    private final Map<ChartKey, TileHistory> chartHistory = new HashMap<>();
    private final Label title = new Label();
    private final Label message = new Label();
    private final AtomicBoolean busy = new AtomicBoolean();
    private final Instant start = Instant.now();
    private FxPeriodic timer;
    private int loads;
    private String lastError = "";

    TileView(AppContext app, Tile tile) {
        this.app = app;
        this.tile = tile;
        this.history = new TileHistory(HISTORY, tile.rate());
        getStyleClass().add("dashboard-tile");
        title.setText(tile.title().isEmpty() ? I18n.t("dash.untitled") : tile.title());
        title.getStyleClass().add("tile-title");
        title.setMaxWidth(Double.MAX_VALUE);
        setTop(title);
        message.setWrapText(true);
        setCenter(message);
        setFocusTraversable(true);
        setAccessibleText(title.getText());
    }

    Tile tile() {
        return tile;
    }

    Label titleLabel() {
        return title;
    }

    /** Quante letture sono finite, per le prove. */
    int loads() {
        return loads;
    }

    /** L'ultimo errore, vuoto se nessuno; per le prove. */
    String lastError() {
        return lastError;
    }

    /** Legge subito e, se la tessera ha un intervallo, ogni tanti secondi. */
    void start() {
        refresh();
        if (tile.refreshSeconds() > 0) {
            // Non una Timeline: finché gira tiene acceso l'impulso di JavaFX, 60 volte al secondo.
            timer = new FxPeriodic(Duration.ofSeconds(tile.refreshSeconds()), this::refresh);
            timer.play();
        }
    }

    void stop() {
        if (timer != null) {
            timer.stop();
        }
    }

    /** Rilegge i dati. */
    void refresh() {
        if (!busy.compareAndSet(false, true)) {
            return;
        }
        // La dashboard si può chiudere mentre si legge il file della crescita o la sessione.
        Fx.onWhileAlive(load(app, tile), this, TileView::loaded, TileView::loadFailed);
    }

    private void loaded(TextRows rows) {
        busy.set(false);
        loads++;
        lastError = "";
        show(rows);
    }

    private void loadFailed(Throwable e) {
        busy.set(false);
        loads++;
        lastError = Fx.message(e);
        message.setText(I18n.t("dash.error", lastError));
        message.getStyleClass().setAll("label", "tile-error");
        setCenter(message);
    }

    /** Statico: il lavoro in attesa non deve tenere la tessera, e con lei la sua finestra. */
    private static CompletableFuture<TextRows> load(AppContext app, Tile tile) {
        if (tile.source() == Tile.Source.GROWTH) {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    List<GrowthStore.Growth> top = Automation.of(app).growth().topGrowers(tile.connectionId(),
                            Instant.now().minus(Duration.ofDays(30)), 15);
                    List<List<String>> rows = new ArrayList<>();
                    top.forEach(g -> rows.add(List.of(g.label(), Long.toString(g.rowDelta()),
                            Long.toString(g.lastRows()))));
                    return new TextRows(growthColumns(), rows);
                } catch (SQLException e) {
                    throw new java.util.concurrent.CompletionException(e);
                }
            }, app.background());
        }
        ConnectionProfile profile = app.connections().byId(tile.connectionId()).orElse(null);
        if (profile == null) {
            return CompletableFuture.failedFuture(new IllegalStateException(I18n.t("dash.noConnection")));
        }
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                var problem = ReadOnlySql.problem(tile.sql(), s.plugin().flavor());
                if (problem.isPresent()) {
                    return CompletableFuture.failedFuture(
                            new IllegalArgumentException(AutomationTexts.refusal(problem.get())));
                }
                return s.metadata().query(tile.sql().strip(), MAX_ROWS);
            } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    /** Le intestazioni della tessera di crescita delle tabelle. */
    static List<String> growthColumns() {
        return List.of(I18n.t("dash.growth.table"), I18n.t("dash.growth.delta"), I18n.t("dash.growth.rows"));
    }

    private void show(TextRows rows) {
        Node content = switch (tile.viz()) {
            case NUMBER -> number(rows);
            case GAUGE -> gauge(rows);
            case BAR -> bar(rows);
            case LINE -> line(rows);
            case PIE -> pie(rows);
            case TABLE -> table(rows);
        };
        setCenter(content);
    }

    /**
     * Il valore di «Numero» e di «Indicatore»: quello letto o, per un contatore cumulativo, la crescita al secondo
     * dalla lettura prima.
     *
     * @return {@code null} se non c'è, o se di un contatore c'è una lettura sola
     */
    static BigDecimal shown(TextRows rows, Tile tile, TileHistory history, Instant at) {
        BigDecimal v = TileHistory.exact(firstText(rows, tile));
        return tile.rate() ? perSecond(v, history, at) : v;
    }

    private static BigDecimal perSecond(BigDecimal v, TileHistory history, Instant at) {
        double rate = history.add(at, v == null ? Double.NaN : v.doubleValue());
        return Double.isFinite(rate) ? BigDecimal.valueOf(rate) : null;
    }

    /** Il testo del valore della prima riga; {@code null} se non c'è. */
    private static String firstText(TextRows rows, Tile tile) {
        if (rows.rows().isEmpty()) {
            return null;
        }
        List<String> row = rows.rows().getFirst();
        return tile.valueColumn() < row.size() ? row.get(tile.valueColumn()) : null;
    }

    private double firstValue(TextRows rows) {
        return TileHistory.number(firstText(rows, tile));
    }

    String format(double v) {
        return format(Double.isNaN(v) || Double.isInfinite(v) ? null : BigDecimal.valueOf(v));
    }

    private String format(BigDecimal v) {
        return format(v, tile.unit());
    }

    /** Il numero da leggere, con tutte le cifre intere; un trattino se non c'è. */
    static String format(BigDecimal v, String unit) {
        if (v == null) {
            return "—";
        }
        if ("bytes".equals(unit)) {
            return DatabaseMapWindow.bytes(v.longValue());
        }
        BigDecimal whole = v.setScale(0, RoundingMode.HALF_EVEN);
        String n = v.subtract(whole).abs().compareTo(ALMOST_WHOLE) < 0
                ? NumberFormat.getIntegerInstance(I18n.locale()).format(whole)
                : String.format(I18n.locale(), "%,.2f", v);
        return unit.isEmpty() ? n : "%".equals(unit) ? n + " %" : n + " " + unit;
    }

    private Node number(TextRows rows) {
        Label l = new Label(format(shown(rows, tile, history, Instant.now())));
        l.getStyleClass().add("tile-number");
        l.setFocusTraversable(true);
        l.setAccessibleText(title.getText() + ": " + l.getText());
        return new StackPane(l);
    }

    private Node gauge(TextRows rows) {
        BigDecimal shown = shown(rows, tile, history, Instant.now());
        double v = shown == null ? Double.NaN : shown.doubleValue();
        double f = Double.isNaN(v) ? 0 : Math.max(0, Math.min(1, (v - tile.min()) / (tile.max() - tile.min())));
        Pane track = new Pane();
        Rectangle back = new Rectangle();
        back.getStyleClass().add("gauge-track");
        Rectangle bar = new Rectangle();
        bar.getStyleClass().add("gauge-bar");
        back.widthProperty().bind(track.widthProperty());
        back.setHeight(18);
        bar.widthProperty().bind(track.widthProperty().multiply(f));
        bar.setHeight(18);
        track.getChildren().addAll(back, bar);
        track.setMinHeight(18);
        Label l = new Label(format(shown));
        l.getStyleClass().add("tile-number");
        Label range = new Label(format(tile.min()) + " – " + format(tile.max()));
        VBox box = new VBox(6, l, track, range);
        box.setFocusTraversable(true);
        box.setAccessibleText(title.getText() + ": " + l.getText());
        return box;
    }

    /**
     * Etichetta e valore delle prime righe. Due etichette uguali, come due tabelle con lo stesso nome in
     * schemi diversi, nel grafico sarebbero una colonna sola: si scrivono con la colonna che le precede.
     */
    static List<String[]> pairs(TextRows rows, Tile tile) {
        List<String[]> out = new ArrayList<>();
        for (List<String> r : rows.rows()) {
            if (out.size() >= MAX_ITEMS) {
                break;
            }
            String label = tile.labelColumn() < r.size() ? r.get(tile.labelColumn()) : "";
            String value = tile.valueColumn() < r.size() ? r.get(tile.valueColumn()) : "";
            out.add(new String[] {label == null ? "" : label, value});
        }
        if (tile.labelColumn() > 0) {
            Map<String, Long> times = out.stream().collect(Collectors.groupingBy(p -> p[0], Collectors.counting()));
            for (int i = 0; i < out.size(); i++) {
                List<String> r = rows.rows().get(i);
                // La stessa etichetta vuota di righe più corte: non c'è niente con cui distinguerle.
                String before = tile.labelColumn() < r.size() ? r.get(tile.labelColumn() - 1) : null;
                if (times.get(out.get(i)[0]) > 1 && before != null && !before.isEmpty()) {
                    out.get(i)[0] = before + "." + out.get(i)[0];
                }
            }
        }
        return out;
    }

    /** Le righe disegnate come barre, ognuna nella propria categoria; {@code history} tiene le letture del tasso. */
    static List<ChartValue> barValues(TextRows rows, Tile tile, Map<ChartKey, TileHistory> history, Instant at) {
        List<ChartValue> values = chartValues(rows, tile, history, at);
        List<String> labels = ChartModel.distinctLabels(values.stream().map(ChartValue::label).toList());
        List<ChartValue> bars = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            bars.add(new ChartValue(labels.get(i), values.get(i).value()));
        }
        return bars;
    }

    private static List<ChartValue> chartValues(TextRows rows, Tile tile, Map<ChartKey, TileHistory> history,
            Instant at) {
        List<ChartValue> values = new ArrayList<>();
        Map<String, Integer> occurrences = new HashMap<>();
        Map<ChartKey, TileHistory> nextHistory = new HashMap<>();
        for (String[] pair : pairs(rows, tile)) {
            String label = pair[0];
            BigDecimal value = TileHistory.exact(pair[1]);
            if (tile.rate()) {
                // L'etichetta segue la categoria anche se la query riordina le righe.
                ChartKey key = new ChartKey(label, occurrences.merge(label, 1, Integer::sum));
                TileHistory samples = history.get(key);
                if (samples == null) {
                    samples = new TileHistory(2, true);
                }
                value = perSecond(value, samples, at);
                nextHistory.put(key, samples);
            }
            if (value != null) {
                values.add(new ChartValue(label, value));
            }
        }
        // Le categorie scomparse ripartono da una prima lettura quando tornano.
        history.clear();
        history.putAll(nextHistory);
        return values;
    }

    private Node bar(TextRows rows) {
        CategoryAxis x = new CategoryAxis();
        NumberAxis y = new NumberAxis();
        BarChart<String, Number> chart = new BarChart<>(x, y);
        chart.setAnimated(false);
        chart.setLegendVisible(false);
        XYChart.Series<String, Number> s = new XYChart.Series<>();
        StringBuilder text = new StringBuilder(title.getText());
        for (ChartValue item : barValues(rows, tile, chartHistory, Instant.now())) {
            s.getData().add(new XYChart.Data<>(item.label(), item.value().doubleValue()));
            text.append("; ").append(item.label()).append(' ').append(format(item.value()));
        }
        chart.getData().add(s);
        chart.setFocusTraversable(true);
        chart.setAccessibleText(text.toString());
        return chart;
    }

    private Node pie(TextRows rows) {
        PieChart chart = new PieChart();
        chart.setAnimated(false);
        chart.setLegendVisible(false);
        StringBuilder text = new StringBuilder(title.getText());
        for (ChartValue item : chartValues(rows, tile, chartHistory, Instant.now())) {
            if (item.value().signum() > 0) {
                chart.getData().add(new PieChart.Data(item.label(), item.value().doubleValue()));
                text.append("; ").append(item.label()).append(' ').append(format(item.value()));
            }
        }
        chart.setFocusTraversable(true);
        chart.setAccessibleText(text.toString());
        return chart;
    }

    private Node line(TextRows rows) {
        history.add(Instant.now(), firstValue(rows));
        NumberAxis x = new NumberAxis();
        x.setForceZeroInRange(false);
        x.setLabel(I18n.t("dash.seconds"));
        NumberAxis y = new NumberAxis();
        y.setForceZeroInRange(false);
        LineChart<Number, Number> chart = new LineChart<>(x, y);
        chart.setAnimated(false);
        chart.setCreateSymbols(false);
        chart.setLegendVisible(false);
        XYChart.Series<Number, Number> s = new XYChart.Series<>();
        double last = Double.NaN;
        for (TileHistory.Point p : history.points()) {
            if (!Double.isNaN(p.value())) {
                s.getData().add(new XYChart.Data<>(Duration.between(start, p.at()).toMillis() / 1000.0, p.value()));
                last = p.value();
            }
        }
        chart.getData().add(s);
        chart.setFocusTraversable(true);
        chart.setAccessibleText(title.getText() + ": " + format(last));
        return chart;
    }

    private Node table(TextRows rows) {
        TableView<List<String>> table = JavaFxTexts.placeholder(new TableView<>());
        for (int i = 0; i < rows.columns().size(); i++) {
            int index = i;
            TableColumn<List<String>, String> c = new TableColumn<>(rows.columns().get(i));
            c.setCellValueFactory(v -> new ReadOnlyStringWrapper(index < v.getValue().size()
                    ? v.getValue().get(index) : ""));
            table.getColumns().add(c);
        }
        table.getItems().setAll(rows.rows());
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setAccessibleText(title.getText());
        return table;
    }

    /** Il testo di un numero, per le prove. */
    static String plain(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }
}
