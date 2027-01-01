package deer.client.app.tools;

import deer.client.app.I18n;
import deer.client.db.deadlock.DeadlockReport;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Line;
import javafx.scene.shape.Polygon;

/**
 * Il disegno di un deadlock: processi e risorse in cerchio, nell'ordine delle
 * attese, così un ciclo si legge girando. Freccia piena: la risorsa è del
 * processo; tratteggiata: il processo la aspetta.
 */
final class DeadlockGraph {
    private static final double WIDTH = 170;
    private static final double HEIGHT = 74;

    private DeadlockGraph() {}

    static Pane draw(DeadlockReport report, Consumer<String> selected) {
        List<String> order = order(report);
        double radius = Math.max(190, order.size() * (WIDTH + 30) / (2 * Math.PI));
        double center = radius + WIDTH / 2 + 10;
        Map<String, double[]> at = new HashMap<>();
        for (int i = 0; i < order.size(); i++) {
            double angle = 2 * Math.PI * i / order.size() - Math.PI / 2;
            at.put(order.get(i), new double[] {center + radius * Math.cos(angle), center + radius * Math.sin(angle)});
        }
        Pane pane = new Pane();
        pane.setPrefSize(center * 2, center * 2);
        for (DeadlockReport.Resource r : report.resources()) {
            String key = "r:" + r.id();
            r.owners().forEach(l -> edge(pane, at.get(key), at.get("p:" + l.process()), l.mode(), false));
            r.waiters().forEach(l -> edge(pane, at.get("p:" + l.process()), at.get(key), l.mode(), true));
        }
        for (DeadlockReport.Process p : report.processes()) {
            String title = DeadlockTexts.process(p);
            if (p.victim()) {
                title += "\n" + I18n.t("deadlock.victim");
            }
            Label node = node(pane, at.get("p:" + p.id()), title, p.statement());
            node.getStyleClass().add("deadlock-process");
            if (p.victim()) {
                node.getStyleClass().add("deadlock-victim");
            }
            String details = title + "\n\n" + p.statement();
            node.setOnMouseClicked(e -> node.requestFocus());
            node.focusedProperty().addListener((o, a, on) -> {
                if (on) {
                    selected.accept(details);
                }
            });
        }
        for (DeadlockReport.Resource r : report.resources()) {
            String title = DeadlockTexts.resource(r) + "\n" + r.type();
            Label node = node(pane, at.get("r:" + r.id()), title, title);
            node.getStyleClass().add("deadlock-resource");
        }
        return pane;
    }

    /** Processo, risorsa che aspetta, chi la tiene, e così via; poi ciò che resta. */
    private static List<String> order(DeadlockReport report) {
        Set<String> seen = new LinkedHashSet<>();
        for (DeadlockReport.Process p : report.processes()) {
            String process = p.id();
            while (process != null && seen.add("p:" + process)) {
                String current = process;
                process = null;
                for (DeadlockReport.Resource r : report.resources()) {
                    if (r.waiters().stream().anyMatch(l -> l.process().equals(current))
                            && seen.add("r:" + r.id())) {
                        process = r.owners().stream().map(DeadlockReport.Lock::process)
                                .filter(o -> report.processes().stream().anyMatch(x -> x.id().equals(o)))
                                .findFirst().orElse(null);
                        break;
                    }
                }
            }
        }
        report.resources().forEach(r -> seen.add("r:" + r.id()));
        return new ArrayList<>(seen);
    }

    private static Label node(Pane pane, double[] at, String text, String help) {
        Label label = new Label(text);
        label.setAlignment(Pos.CENTER);
        label.setWrapText(true);
        label.setMinSize(WIDTH, HEIGHT);
        label.setMaxSize(WIDTH, HEIGHT);
        label.setPrefSize(WIDTH, HEIGHT);
        label.setFocusTraversable(true);
        label.setAccessibleText(text + "\n" + help);
        label.setTooltip(new Tooltip(help.length() > 600 ? help.substring(0, 600) + "…" : help));
        label.relocate(at[0] - WIDTH / 2, at[1] - HEIGHT / 2);
        pane.getChildren().add(label);
        return label;
    }

    private static void edge(Pane pane, double[] from, double[] to, String mode, boolean waits) {
        if (from == null || to == null) {
            return;
        }
        double dx = to[0] - from[0];
        double dy = to[1] - from[1];
        double length = Math.hypot(dx, dy);
        if (length < 1) {
            return;
        }
        double ux = dx / length;
        double uy = dy / length;
        // Le due frecce di una stessa coppia restano distinte.
        double sx = -uy * 6;
        double sy = ux * 6;
        // Dove la linea esce dal riquadro.
        double out = Math.min(WIDTH / 2 / Math.max(Math.abs(ux), 1e-6), HEIGHT / 2 / Math.max(Math.abs(uy), 1e-6));
        double x1 = from[0] + ux * out + sx;
        double y1 = from[1] + uy * out + sy;
        double x2 = to[0] - ux * out + sx;
        double y2 = to[1] - uy * out + sy;
        Line line = new Line(x1, y1, x2, y2);
        line.getStyleClass().add("deadlock-edge");
        if (waits) {
            line.getStrokeDashArray().addAll(7.0, 5.0);
        }
        Polygon head = new Polygon(x2, y2, x2 - ux * 11 - uy * 5, y2 - uy * 11 + ux * 5,
                x2 - ux * 11 + uy * 5, y2 - uy * 11 - ux * 5);
        head.getStyleClass().add("deadlock-arrow");
        String what = I18n.t(waits ? "deadlock.edge.waits" : "deadlock.edge.owns");
        Label label = new Label(mode.isEmpty() ? what : what + " " + mode);
        label.getStyleClass().add("deadlock-edge-label");
        label.relocate((x1 + x2) / 2 + sx, (y1 + y2) / 2 + sy - 8);
        pane.getChildren().addAll(line, head, label);
    }
}
