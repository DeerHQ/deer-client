package deer.client.app.tools;

import java.util.ArrayList;
import java.util.List;
import javafx.scene.Scene;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;

/**
 * Gli assi dei grafici della dashboard del server: secondi e conteggi
 * interi. Vuole il toolkit: la lancia {@code SpazioSmoke} sul thread JavaFX.
 */
public final class ServerDashboardTacche {
    private ServerDashboardTacche() {}

    /** @return che cosa non va, vuoto se le tacche sono tutte intere */
    public static List<String> problemi() {
        List<String> out = new ArrayList<>();
        check(out, new double[] {0.0025, 2.0025}, new double[] {1, 1});
        check(out, new double[] {2.0025}, new double[] {0});
        check(out, new double[] {2.0025, 4.01}, new double[] {0.35, 0.99});
        check(out, new double[] {100.4, 219.9}, new double[] {12.5, 48_731});
        return out;
    }

    private static void check(List<String> out, double[] xs, double[] ys) {
        XYChart.Series<Number, Number> series = new XYChart.Series<>();
        LineChart<Number, Number> chart = ServerDashboard.chart("prova", series);
        for (int i = 0; i < xs.length; i++) {
            ServerDashboard.add(series, xs[i], ys[i]);
        }
        new Scene(chart, 900, 300);
        chart.applyCss();
        chart.layout();
        double top = java.util.Arrays.stream(ys).max().orElseThrow();
        for (var axis : new NumberAxis[] {(NumberAxis) chart.getXAxis(), (NumberAxis) chart.getYAxis()}) {
            axis.layout();
            List<Double> ticks = axis.getTickMarks().stream().map(t -> t.getValue().doubleValue()).toList();
            if (ticks.size() < 2 || ticks.stream().anyMatch(v -> v != Math.rint(v)) || axis.isMinorTickVisible()) {
                out.add("asse con tacche non intere o mancanti: " + ticks);
            }
        }
        NumberAxis y = (NumberAxis) chart.getYAxis();
        if (y.getLowerBound() > 0 || y.getUpperBound() < top) {
            out.add("l'asse " + y.getLowerBound() + "-" + y.getUpperBound() + " non contiene " + top);
        }
    }
}
