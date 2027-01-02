package deer.client.app.routinetest;

import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.ui.A11y;
import deer.client.db.RoutineProfiler.CallNode;
import deer.client.db.RoutineProfiler.Line;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import javafx.beans.property.SimpleStringProperty;
import javafx.scene.Scene;
import javafx.scene.control.CheckBox;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeTableColumn;
import javafx.scene.control.TreeTableView;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;

/** Il profilo di un caso: le righe dalla più lenta, o l'albero delle chiamate. */
final class ProfileWindow {
    private ProfileWindow() {}

    private static String millis(long nanos) {
        return String.format(Locale.getDefault(), "%.3f", nanos / 1_000_000.0);
    }

    /** @param before il profilo precedente degli stessi casi, vuoto al primo giro */
    static void lines(Window owner, String title, List<Line> lines, Map<String, Line> before) {
        TableView<Line> table = A11y.name(new TableView<>(), title);
        table.getColumns().add(column("routineprofile.unit", l -> l.unit()));
        table.getColumns().add(column("routineprofile.line", l -> String.valueOf(l.line())));
        table.getColumns().add(column("routineprofile.calls", l -> String.valueOf(l.calls())));
        table.getColumns().add(column("routineprofile.time", l -> millis(l.nanos())));
        if (!before.isEmpty()) {
            table.getColumns().add(column("routineprofile.delta", l -> {
                Line old = before.get(key(l));
                return old == null ? "" : millis(l.nanos() - old.nanos());
            }));
        }
        table.getColumns().add(column("routineprofile.text", Line::text));
        table.getItems().setAll(lines);
        CheckBox never = new CheckBox(I18n.t("routineprofile.never"));
        never.setOnAction(e -> table.getItems().setAll(
                never.isSelected() ? lines.stream().filter(l -> l.calls() == 0).toList() : lines));
        VBox.setVgrow(table, Priority.ALWAYS);
        show(owner, title, new VBox(8, never, table));
    }

    static String key(Line l) {
        return l.unit() + ":" + l.line();
    }

    static void calls(Window owner, String title, List<CallNode> roots) {
        TreeTableView<CallNode> tree = A11y.name(new TreeTableView<>(), title);
        tree.getColumns().add(treeColumn("routineprofile.unit", CallNode::name, 380));
        tree.getColumns().add(treeColumn("routineprofile.calls", n -> String.valueOf(n.calls()), 100));
        tree.getColumns().add(treeColumn("routineprofile.self", n -> millis(n.selfMicros() * 1000), 120));
        tree.getColumns().add(treeColumn("routineprofile.total", n -> millis(n.totalMicros() * 1000), 120));
        TreeItem<CallNode> root = new TreeItem<>();
        roots.forEach(n -> root.getChildren().add(item(n)));
        tree.setRoot(root);
        tree.setShowRoot(false);
        VBox.setVgrow(tree, Priority.ALWAYS);
        show(owner, title, new VBox(tree));
    }

    private static TreeItem<CallNode> item(CallNode node) {
        TreeItem<CallNode> out = new TreeItem<>(node);
        node.children().forEach(c -> out.getChildren().add(item(c)));
        out.setExpanded(true);
        return out;
    }

    private static TableColumn<Line, String> column(String key, Function<Line, String> value) {
        TableColumn<Line, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new SimpleStringProperty(value.apply(d.getValue())));
        return c;
    }

    private static TreeTableColumn<CallNode, String> treeColumn(String key, Function<CallNode, String> value,
            double width) {
        TreeTableColumn<CallNode, String> c = new TreeTableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new SimpleStringProperty(value.apply(d.getValue().getValue())));
        c.setPrefWidth(width);
        return c;
    }

    private static void show(Window owner, String title, VBox root) {
        root.setStyle("-fx-padding: 10;");
        root.getStyleClass().add("tool-window");
        Scene scene = new Scene(root, 900, 550);
        Stage stage = new Stage();
        if (owner != null && owner.getScene() != null) {
            scene.getStylesheets().addAll(owner.getScene().getStylesheets());
            stage.initOwner(owner);
        }
        stage.setScene(scene);
        stage.setTitle(title);
        HelpContext.tag(stage, HelpTopic.ROUTINE_TESTS);
        stage.show();
    }
}
