package deer.client.app.admin;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Rectangle;

/** Gli intervalli di una vista (KIND, FROM_TIME, TO_TIME, DETAIL) disegnati su un asse del tempo, una corsia per tipo. */
final class TimelinePane extends Pane {
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final double LABEL = 130;
    private static final double ROW = 18;

    private record Bar(int lane, LocalDateTime from, LocalDateTime to, Rectangle shape) {}

    private final List<Bar> bars = new ArrayList<>();
    private final List<Label> lanes = new ArrayList<>();
    private final Label start = new Label();
    private final Label end = new Label();
    private LocalDateTime min;
    private LocalDateTime max;

    TimelinePane() {
        A11y.name(this, I18n.t("instance.timeline"));
        setVisible(false);
        setManaged(false);
    }

    /** Ridisegna; senza colonne del tempo resta nascosta. */
    void show(List<Map<String, String>> rows) {
        getChildren().clear();
        bars.clear();
        lanes.clear();
        min = null;
        max = null;
        Map<String, Integer> kinds = new LinkedHashMap<>();
        for (Map<String, String> r : rows) {
            LocalDateTime from = time(r.get("FROM_TIME"));
            LocalDateTime to = time(r.get("TO_TIME"));
            if (from == null || to == null) {
                continue;
            }
            String kind = r.getOrDefault("KIND", "");
            int lane = kinds.computeIfAbsent(kind, k -> kinds.size());
            Rectangle shape = new Rectangle(0, ROW - 6);
            shape.setStyle("-fx-fill: -dc-accent;");
            Tooltip.install(shape, new Tooltip(kind + " " + r.getOrDefault("DETAIL", "") + "\n"
                    + r.get("FROM_TIME") + " - " + r.get("TO_TIME")));
            bars.add(new Bar(lane, from, to, shape));
            min = min == null || from.isBefore(min) ? from : min;
            max = max == null || to.isAfter(max) ? to : max;
        }
        setVisible(!bars.isEmpty());
        setManaged(!bars.isEmpty());
        if (bars.isEmpty()) {
            return;
        }
        kinds.keySet().forEach(k -> lanes.add(new Label(k)));
        start.setText(FORMAT.format(min));
        end.setText(FORMAT.format(max));
        getChildren().addAll(lanes);
        getChildren().addAll(bars.stream().map(Bar::shape).toList());
        getChildren().addAll(start, end);
        setMinHeight(ROW * (lanes.size() + 1));
        setPrefHeight(ROW * (lanes.size() + 1));
        requestLayout();
    }

    private static LocalDateTime time(String text) {
        try {
            return text == null || text.isEmpty() ? null : LocalDateTime.parse(text, FORMAT);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        if (bars.isEmpty()) {
            return;
        }
        double width = Math.max(100, getWidth() - LABEL);
        double total = Math.max(1, Duration.between(min, max).toSeconds());
        for (int i = 0; i < lanes.size(); i++) {
            lanes.get(i).resizeRelocate(0, i * ROW, LABEL - 6, ROW);
        }
        for (Bar b : bars) {
            double x = LABEL + width * Duration.between(min, b.from()).toSeconds() / total;
            double w = Math.max(3, width * Duration.between(b.from(), b.to()).toSeconds() / total);
            b.shape().setX(Math.min(x, LABEL + width - w));
            b.shape().setY(b.lane() * ROW + 3);
            b.shape().setWidth(w);
        }
        double bottom = lanes.size() * ROW;
        start.resizeRelocate(LABEL, bottom, start.prefWidth(-1), ROW);
        end.resizeRelocate(LABEL + width - end.prefWidth(-1), bottom, end.prefWidth(-1), ROW);
    }
}
