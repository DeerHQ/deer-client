package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.ui.A11y;
import deer.client.db.RunStatistics.Metric;
import deer.client.engine.StatisticsRun.Run;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** Le ultime esecuzioni misurate affiancate: «—» dove il motore non fornisce il dato. */
final class StatisticsWindow {
    static final int KEPT = 5;
    private static final String MISSING = "—";

    private record Line(String name, List<String> values) {}

    private StatisticsWindow() {}

    static Stage show(List<Run> runs) {
        List<Line> lines = new ArrayList<>();
        lines.add(line("stats.elapsed", runs, r -> String.valueOf(r.elapsedMillis())));
        lines.add(line("stats.fetch", runs, r -> String.valueOf(r.fetchMillis())));
        lines.add(line("stats.rows", runs, r -> String.valueOf(r.rows())));
        for (Metric metric : Metric.values()) {
            String key = "stats." + metric.name();
            lines.add(line(key, runs, r -> r.values().containsKey(metric)
                    ? String.valueOf(r.values().get(metric)) : MISSING));
        }
        Set<String> tables = new LinkedHashSet<>();
        runs.forEach(r -> r.tables().forEach(t -> tables.add(t.table())));
        for (String table : tables) {
            lines.add(new Line(I18n.t("stats.table", table), runs.stream().map(r -> r.tables().stream()
                    .filter(t -> t.table().equals(table)).findFirst()
                    .map(t -> t.logical() + " / " + t.physical()).orElse(MISSING)).toList()));
        }
        TableView<Line> view = A11y.name(new TableView<>(), I18n.t("stats.title"));
        TableColumn<Line, String> name = new TableColumn<>(I18n.t("stats.measure"));
        name.setPrefWidth(280);
        name.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().name()));
        view.getColumns().add(name);
        for (int i = 0; i < runs.size(); i++) {
            int index = i;
            Run run = runs.get(i);
            TableColumn<Line, String> column = new TableColumn<>("#" + (i + 1) + " "
                    + java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
                            .format(run.at().atZone(java.time.ZoneId.systemDefault())));
            column.setPrefWidth(130);
            column.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().values().get(index)));
            view.getColumns().add(column);
        }
        view.getItems().setAll(lines);
        VBox.setVgrow(view, Priority.ALWAYS);
        Run last = runs.getLast();
        Label about = new Label(deer.client.app.ui.OneLine.of(last.sql(), 160)
                + (last.traceFile().isEmpty() ? "" : "\n" + I18n.t("stats.traceFile", last.traceFile())));
        about.setWrapText(true);
        VBox root = new VBox(8, about, view);
        root.setStyle("-fx-padding: 10;");
        ExecutionStyles.apply(root);
        Scene scene = new Scene(root, 900, 500);
        ExecutionStyles.style(scene);
        Stage stage = new Stage();
        stage.setScene(scene);
        stage.setTitle(I18n.t("stats.title"));
        if (Fx.mainWindow() != null) {
            stage.initOwner(Fx.mainWindow());
        }
        HelpContext.tag(stage, HelpTopic.PLAN);
        stage.show();
        return stage;
    }

    private static Line line(String key, List<Run> runs, java.util.function.Function<Run, String> value) {
        return new Line(I18n.t(key), runs.stream().map(value).toList());
    }
}
