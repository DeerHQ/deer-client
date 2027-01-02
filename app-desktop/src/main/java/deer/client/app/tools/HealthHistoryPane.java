package deer.client.app.tools;

import deer.client.analysis.monitor.MonitorStore;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import javafx.scene.Node;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** Le letture salvate: che cosa è successo in un intervallo scelto. */
final class HealthHistoryPane {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private HealthHistoryPane() {}

    static Node of(MonitorStore store, String profile, List<String> indicators, Function<String, String> name) {
        ComboBox<String> indicator = A11y.name(new ComboBox<>(), I18n.t("health.col.indicator"));
        indicator.getItems().setAll(indicators);
        indicator.setConverter(new StringConverter<>() {
            @Override
            public String toString(String id) {
                return id == null ? "" : name.apply(id);
            }

            @Override
            public String fromString(String s) {
                return null;
            }
        });
        indicator.getSelectionModel().selectFirst();
        TextField from = A11y.name(new TextField(LocalDateTime.now().minusHours(1).format(WHEN)),
                I18n.t("health.log.from"));
        TextField to = A11y.name(new TextField(LocalDateTime.now().plusMinutes(1).format(WHEN)),
                I18n.t("health.log.to"));
        XYChart.Series<Number, Number> series = new XYChart.Series<>();
        LineChart<Number, Number> chart = ServerDashboard.chart(I18n.t("health.history"), series);
        TextArea values = A11y.name(new TextArea(), I18n.t("health.tab.history"));
        values.setEditable(false);
        values.getStyleClass().add("mono");
        Label status = new Label();
        Button load = new Button(I18n.t("health.load"));
        load.setOnAction(e -> {
            long start;
            long end;
            try {
                start = millis(from.getText());
                end = millis(to.getText());
            } catch (DateTimeParseException x) {
                status.setText(I18n.t("health.history.badTime"));
                return;
            }
            String id = indicator.getValue();
            Fx.on(CompletableFuture.supplyAsync(() -> {
                try {
                    return store.history(profile, id, start, end);
                } catch (IOException x) {
                    throw new UncheckedIOException(x);
                }
            }), samples -> {
                series.getData().clear();
                StringBuilder text = new StringBuilder();
                for (var s : samples) {
                    series.getData().add(new XYChart.Data<>((s.millis() - start) / 1000.0, s.value()));
                    text.append(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(s.millis()),
                            ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))
                            .append("  ").append(s.value()).append('\n');
                }
                values.setText(text.toString());
                status.setText(I18n.t("health.rows", samples.size()));
            }, x -> status.setText(Fx.message(x)));
        });
        chart.setPrefHeight(240);
        VBox.setVgrow(values, Priority.ALWAYS);
        return new VBox(8, new FlowPane(8, 6, indicator, new Label(I18n.t("health.log.from")), from,
                new Label(I18n.t("health.log.to")), to, load), chart, values, status);
    }

    private static long millis(String text) {
        return LocalDateTime.parse(text.strip(), WHEN).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
