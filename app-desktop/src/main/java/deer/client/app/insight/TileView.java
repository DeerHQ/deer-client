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
import deer.client.app.ui.JavaFxTexts;
import deer.client.core.ConnectionProfile;
import deer.client.engine.TextRows;
import java.sql.SQLException;
import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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

    private final AppContext app;
    private final Tile tile;
    private final TileHistory history;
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

    private double firstValue(TextRows rows) {
        if (rows.rows().isEmpty()) {
            return Double.NaN;
        }
        List<String> row = rows.rows().getFirst();
        return tile.valueColumn() < row.size() ? TileHistory.number(row.get(tile.valueColumn())) : Double.NaN;
    }

    String format(double v) {
        if (Double.isNaN(v)) {
            return "—";
        }
        if ("bytes".equals(tile.unit())) {
            return DatabaseMapWindow.bytes((long) v);
        }
        String n = Math.abs(v - Math.rint(v)) < 1e-9 && Math.abs(v) < 1e15
                ? NumberFormat.getIntegerInstance(I18n.locale()).format((long) v)
                : String.format(I18n.locale(), "%,.2f", v);
        return tile.unit().isEmpty() ? n : "%".equals(tile.unit()) ? n + " %" : n + " " + tile.unit();
    }

    private Node number(TextRows rows) {
        double v = tile.rate() ? history.add(Instant.now(), firstValue(rows)) : firstValue(rows);
        Label l = new Label(format(v));
        l.getStyleClass().add("tile-number");
        l.setFocusTraversable(true);
        l.setAccessibleText(title.getText() + ": " + l.getText());
        return new StackPane(l);
    }

    private Node gauge(TextRows rows) {
        double v = firstValue(rows);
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
        Label l = new Label(format(v));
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
    private List<String[]> pairs(TextRows rows) {
        return pairs(rows, tile);
    }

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

    private Node bar(TextRows rows) {
        CategoryAxis x = new CategoryAxis();
        NumberAxis y = new NumberAxis();
        BarChart<String, Number> chart = new BarChart<>(x, y);
        chart.setAnimated(false);
        chart.setLegendVisible(false);
        XYChart.Series<String, Number> s = new XYChart.Series<>();
        StringBuilder text = new StringBuilder(title.getText());
        for (String[] p : pairs(rows)) {
            double v = TileHistory.number(p[1]);
            if (!Double.isNaN(v)) {
                s.getData().add(new XYChart.Data<>(p[0], v));
                text.append("; ").append(p[0]).append(' ').append(format(v));
            }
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
        for (String[] p : pairs(rows)) {
            double v = TileHistory.number(p[1]);
            if (!Double.isNaN(v) && v > 0) {
                chart.getData().add(new PieChart.Data(p[0], v));
                text.append("; ").append(p[0]).append(' ').append(format(v));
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
