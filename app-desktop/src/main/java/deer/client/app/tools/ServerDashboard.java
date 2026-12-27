package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.FxPeriodic;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.geometry.Insets;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Label;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * La dashboard del server: tre grafici a linee (sessioni attive,
 * transazioni al secondo, letture al secondo) dalla query delle statistiche
 * del plugin, aggiornati ogni 2 secondi, con gli ultimi due minuti.
 */
public final class ServerDashboard {
    /** Punti tenuti per ogni grafico: due minuti a una lettura ogni 2 secondi. */
    static final int POINTS = 60;

    private ServerDashboard() {}

    /** Apre la finestra. */
    public static void show(AppContext app, ConnectionProfile profile) {
        String title = I18n.t("tools.dashboard.title", profile.name());
        Fx.on(app.sessions().connect(profile), s -> open(s, title), e -> Fx.error(title, e));
    }

    private static void open(DatabaseSession session, String title) {
        if (OpenWindows.front(ServerDashboard.class, session)) {
            return;
        }
        Optional<String> query = session.plugin().statsQuery();
        if (query.isEmpty()) {
            Fx.info(title, I18n.t("tools.dashboard.unsupported", PluginNames.of(session.plugin())));
            return;
        }
        XYChart.Series<Number, Number> sessions = new XYChart.Series<>();
        XYChart.Series<Number, Number> tx = new XYChart.Series<>();
        XYChart.Series<Number, Number> reads = new XYChart.Series<>();
        Label status = new Label();
        status.getStyleClass().addAll("tool-status", "status-message");
        // La riga con gli ultimi valori prende il fuoco: è l'alternativa in testo ai grafici.
        status.setFocusTraversable(true);
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.add(chart(I18n.t("tools.dashboard.sessions"), sessions), 0, 0);
        grid.add(chart(I18n.t("tools.dashboard.tx"), tx), 1, 0);
        grid.add(chart(I18n.t("tools.dashboard.reads"), reads), 0, 1, 2, 1);
        StatsSeries series = new StatsSeries();
        long start = System.nanoTime();
        AtomicBoolean busy = new AtomicBoolean();
        Runnable sample = () -> {
            if (!busy.compareAndSet(false, true)) {
                return;
            }
            try {
                Fx.on(session.metadata().query(query.get(), 1), rows -> {
                    busy.set(false);
                    if (rows.rows().isEmpty()) {
                        status.setText(I18n.t("tools.dashboard.empty"));
                        return;
                    }
                    var row = rows.rows().getFirst();
                    long now = System.nanoTime();
                    StatsSeries.Point p = series.add(StatsSeries.number(row.size() > 0 ? row.get(0) : null),
                            StatsSeries.number(row.size() > 1 ? row.get(1) : null),
                            StatsSeries.number(row.size() > 2 ? row.get(2) : null), now);
                    double x = (now - start) / 1e9;
                    add(sessions, x, p.sessions());
                    add(tx, x, p.transactionsPerSecond());
                    add(reads, x, p.readsPerSecond());
                    status.setText(I18n.t("tools.dashboard.last", format(p.sessions()),
                            format(p.transactionsPerSecond()), format(p.readsPerSecond())));
                }, err -> {
                    busy.set(false);
                    status.setText(Fx.message(err));
                });
            } catch (deer.client.db.DatabaseException e) {
                busy.set(false);
                status.setText(Fx.message(e));
            }
        };
        // Non una Timeline: finché gira tiene acceso l'impulso di JavaFX, 60 volte al secondo.
        FxPeriodic timer = new FxPeriodic(java.time.Duration.ofSeconds(2), sample);
        VBox root = new VBox(10, grid, status);
        VBox.setVgrow(grid, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        root.getStyleClass().add("server-dashboard");
        Stage stage = ToolWindow.open(title, root, 960, 640);
        OpenWindows.opened(stage, ServerDashboard.class, session);
        stage.setOnHidden(e -> timer.stop());
        sample.run();
        timer.play();
    }

    static LineChart<Number, Number> chart(String title, XYChart.Series<Number, Number> series) {
        NumberAxis x = new NumberAxis();
        x.setForceZeroInRange(false);
        x.setLabel(I18n.t("tools.dashboard.seconds"));
        NumberAxis y = new NumberAxis();
        // Gli estremi vengono dai dati: secondi e conteggi si scrivono interi.
        for (NumberAxis axis : new NumberAxis[] {x, y}) {
            axis.setAutoRanging(false);
            axis.setMinorTickVisible(false);
        }
        LineChart<Number, Number> chart = new LineChart<>(x, y);
        chart.setTitle(title);
        chart.setAnimated(false);
        chart.setCreateSymbols(false);
        chart.setLegendVisible(false);
        chart.getData().add(series);
        chart.getStyleClass().add("dashboard-chart");
        // Il grafico è un'immagine con un nome; i numeri si leggono nella riga di stato.
        deer.client.app.ui.A11y.describe(chart, javafx.scene.AccessibleRole.IMAGE_VIEW, I18n.t("access.chartRole"),
                title);
        chart.setAccessibleHelp(I18n.t("access.chartHelp"));
        GridPane.setHgrow(chart, Priority.ALWAYS);
        GridPane.setVgrow(chart, Priority.ALWAYS);
        return chart;
    }

    static void add(XYChart.Series<Number, Number> series, double x, double y) {
        if (Double.isNaN(y)) {
            return;
        }
        series.getData().add(new XYChart.Data<>(x, y));
        if (series.getData().size() > POINTS) {
            series.getData().removeFirst();
        }
        XYChart<Number, Number> chart = series.getChart();
        if (chart != null) {
            double top = series.getData().stream().mapToDouble(d -> d.getYValue().doubleValue()).max().orElse(0);
            double from = Math.floor(series.getData().getFirst().getXValue().doubleValue());
            double to = Math.max(from + 1, Math.ceil(x));
            double step = step(top / 5);
            range((NumberAxis) chart.getYAxis(), 0, Math.max(1, Math.ceil(top / step)) * step, step);
            range((NumberAxis) chart.getXAxis(), from, to, step((to - from) / 8));
        }
    }

    private static void range(NumberAxis axis, double lower, double upper, double step) {
        axis.setLowerBound(lower);
        axis.setUpperBound(upper);
        axis.setTickUnit(step);
    }

    /** Il passo tra due tacche: 1, 2 o 5 per una potenza di dieci, mai meno di 1. */
    private static double step(double atLeast) {
        double power = Math.pow(10, Math.floor(Math.log10(Math.max(1, atLeast))));
        for (int m : new int[] {1, 2, 5}) {
            if (m * power >= atLeast) {
                return m * power;
            }
        }
        return 10 * power;
    }

    private static String format(double v) {
        return Double.isNaN(v) ? "—" : v == Math.rint(v) ? String.valueOf((long) v) : String.format("%.1f", v);
    }
}
