package deer.client.app.admin;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.engine.SystemProbe;
import deer.client.engine.SystemSample;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Label;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;

/** CPU, memoria, scambio, disco e rete letti ogni pochi secondi finché la finestra è aperta. */
final class SystemTrend {
    private static final int SECONDS = 5;
    private static final int POINTS = 120;

    private SystemTrend() {}

    static void show(ConnectionProfile profile, Supplier<CompletableFuture<SystemProbe.Reading>> sample) {
        XYChart.Series<Number, Number> cpu = series("system.trend.cpu");
        XYChart.Series<Number, Number> memory = series("system.trend.memory");
        XYChart.Series<Number, Number> swap = series("system.trend.swap");
        XYChart.Series<Number, Number> disk = series("system.trend.disk");
        XYChart.Series<Number, Number> received = series("system.trend.received");
        XYChart.Series<Number, Number> sent = series("system.trend.sent");
        LineChart<Number, Number> use = chart("%", List.of(cpu, memory, swap, disk));
        LineChart<Number, Number> network = chart("KB/s", List.of(received, sent));
        Label status = new Label();
        status.setWrapText(true);
        VBox root = new VBox(8, use, network, status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(use, Priority.ALWAYS);
        VBox.setVgrow(network, Priority.ALWAYS);
        Stage stage = AdminWindows.open(I18n.t("system.trend") + " — " + profile.name(), root, 800, 600);
        int[] tick = {0};
        boolean[] busy = {false};
        long[] before = {-1, -1};
        Runnable step = () -> {
            if (busy[0]) {
                return;
            }
            busy[0] = true;
            Fx.on(sample.get(), reading -> {
                busy[0] = false;
                SystemSample s = SystemSample.parse(reading.output());
                int at = SECONDS * tick[0]++;
                add(cpu, at, s.cpu());
                add(memory, at, s.memory());
                add(swap, at, s.swap());
                add(disk, at, s.disk());
                if (before[0] >= 0 && s.received() >= before[0]) {
                    add(received, at, (s.received() - before[0]) / 1024.0 / SECONDS);
                    add(sent, at, (s.sent() - before[1]) / 1024.0 / SECONDS);
                }
                before[0] = s.received();
                before[1] = s.sent();
                status.setText(reading.exit() == 0 ? "" : I18n.t("system.failed", reading.exit(), reading.error()));
            }, e -> {
                busy[0] = false;
                status.setText(Fx.message(e));
            });
        };
        Timeline every = new Timeline(new KeyFrame(Duration.seconds(SECONDS), e -> step.run()));
        every.setCycleCount(Timeline.INDEFINITE);
        stage.setOnHidden(e -> every.stop());
        step.run();
        every.play();
    }

    private static XYChart.Series<Number, Number> series(String key) {
        XYChart.Series<Number, Number> s = new XYChart.Series<>();
        s.setName(I18n.t(key));
        return s;
    }

    /** I valori mancanti non si disegnano: meglio un buco di un numero inventato. */
    private static void add(XYChart.Series<Number, Number> series, int at, double value) {
        if (value >= 0) {
            series.getData().add(new XYChart.Data<>(at, value));
            if (series.getData().size() > POINTS) {
                series.getData().removeFirst();
            }
        }
    }

    private static LineChart<Number, Number> chart(String unit, List<XYChart.Series<Number, Number>> series) {
        NumberAxis time = new NumberAxis();
        time.setLabel("s");
        time.setForceZeroInRange(false);
        NumberAxis value = new NumberAxis();
        value.setLabel(unit);
        LineChart<Number, Number> chart = new LineChart<>(time, value);
        chart.getData().addAll(series);
        chart.setAnimated(false);
        chart.setCreateSymbols(false);
        A11y.name(chart, I18n.t("system.trend") + " " + unit);
        return chart;
    }
}
