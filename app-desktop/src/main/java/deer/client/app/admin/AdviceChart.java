package deer.client.app.admin;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.db.admin.InstanceViews;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javafx.scene.Node;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;

/** La curva di una vista di consiglio sulla memoria: la stima del server per ogni dimensione, col punto attuale. */
final class AdviceChart {
    private AdviceChart() {}

    /** Il grafico, se la vista ha dimensione, fattore e una colonna stimata con almeno due punti. */
    static Optional<Node> of(List<String> columns, List<List<String>> rows) {
        String estimate = columns.stream().map(String::toUpperCase).filter(c -> c.startsWith("ESTIMATED_"))
                .findFirst().orElse(null);
        if (estimate == null || rows.size() < 2) {
            return Optional.empty();
        }
        Map<String, XYChart.Series<Number, Number>> series = new LinkedHashMap<>();
        XYChart.Series<Number, Number> current = new XYChart.Series<>();
        current.setName(I18n.t("memory.advice.current"));
        for (List<String> values : rows) {
            Map<String, String> row = InstanceViews.row(columns, values);
            Double size = number(row.get("SIZE_MB"));
            Double y = number(row.get(estimate));
            if (size == null || y == null) {
                continue;
            }
            String name = row.getOrDefault("POOL", estimate);
            series.computeIfAbsent(name, n -> {
                XYChart.Series<Number, Number> s = new XYChart.Series<>();
                s.setName(n);
                return s;
            }).getData().add(new XYChart.Data<>(size, y));
            Double factor = number(row.get("FACTOR"));
            if (factor != null && Math.abs(factor - 1) < 0.0001) {
                current.getData().add(new XYChart.Data<>(size, y));
            }
        }
        if (series.isEmpty()) {
            return Optional.empty();
        }
        NumberAxis x = new NumberAxis();
        x.setForceZeroInRange(false);
        x.setLabel("MB");
        NumberAxis y = new NumberAxis();
        y.setForceZeroInRange(false);
        y.setLabel(estimate);
        LineChart<Number, Number> chart = new LineChart<>(x, y);
        chart.setAnimated(false);
        chart.setPrefHeight(240);
        chart.setMinHeight(180);
        chart.getData().addAll(series.values());
        if (!current.getData().isEmpty()) {
            chart.getData().add(current);
        }
        A11y.name(chart, I18n.t("memory.advice.current"));
        return Optional.of(chart);
    }

    private static Double number(String text) {
        try {
            return text == null ? null : Double.valueOf(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
