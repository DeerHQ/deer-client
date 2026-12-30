package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.sqleditor.PlanComparison;
import deer.client.app.sqleditor.PlanTree;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.stage.Stage;

/**
 * Il piano fissato e quello nuovo affiancati, nodo per nodo: a sinistra
 * operazione e costo del piano fissato, a destra quelli del nuovo, e la
 * differenza di costo. Le righe con il costo salito, sceso o con
 * un'operazione diversa sono colorate.
 */
public final class PlanCompareWindow {
    private final Stage stage = new Stage();
    private final TableView<PlanComparison.Row> table = A11y.name(JavaFxTexts.placeholder(new TableView<>()),
            I18n.t("exec.plan.compareTable"));

    private PlanCompareWindow(PinnedPlan pinned, PinnedPlan current) {
        List<PlanComparison.Row> rows = PlanComparison.compare(pinned.nodes(), current.nodes());
        table.getStyleClass().add("plan-compare");
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getColumns().add(column(I18n.t("exec.plan.pinnedOp"), r -> indent(r.depth(), r.left()), 320));
        table.getColumns().add(column(I18n.t("exec.plan.pinnedCost"), r -> r.left() == null ? "" : r.left().cost(),
                110));
        table.getColumns().add(column(I18n.t("exec.plan.currentOp"), r -> indent(r.depth(), r.right()), 320));
        table.getColumns().add(column(I18n.t("exec.plan.currentCost"),
                r -> r.right() == null ? "" : r.right().cost(), 110));
        table.getColumns().add(column(I18n.t("exec.plan.delta"), PlanCompareWindow::delta, 110));
        table.getColumns().add(column(I18n.t("exec.plan.change"), PlanCompareWindow::change, 120));
        table.setRowFactory(t -> new TableRow<>() {
            @Override
            protected void updateItem(PlanComparison.Row row, boolean empty) {
                super.updateItem(row, empty);
                getStyleClass().removeAll("plan-higher", "plan-lower", "plan-different", "plan-added",
                        "plan-removed");
                if (empty || row == null) {
                    return;
                }
                switch (row.change()) {
                    case HIGHER -> getStyleClass().add("plan-higher");
                    case LOWER -> getStyleClass().add("plan-lower");
                    case DIFFERENT -> getStyleClass().add("plan-different");
                    case ADDED -> getStyleClass().add("plan-added");
                    case REMOVED -> getStyleClass().add("plan-removed");
                    case SAME -> { }
                }
            }
        });
        table.getItems().setAll(rows);
        GridPane head = new GridPane();
        head.setHgap(10);
        head.setVgap(4);
        head.setPadding(new Insets(8));
        head.addRow(0, new Label(I18n.t("exec.plan.pinned")), sqlLabel(pinned.sql()));
        head.addRow(1, new Label(I18n.t("exec.plan.current")), sqlLabel(current.sql()));
        Label total = new Label(totals(rows));
        head.add(total, 1, 2);
        BorderPane root = new BorderPane(table);
        root.setTop(head);
        ExecutionStyles.apply(root);
        Scene scene = new Scene(root, 1100, 560);
        ExecutionStyles.style(scene);
        stage.setScene(scene);
        stage.setTitle(I18n.t("exec.plan.compareTitle"));
        if (Fx.mainWindow() != null) {
            stage.initOwner(Fx.mainWindow());
        }
    }

    /**
     * Un piano tenuto da parte: l'SQL e l'albero.
     *
     * @param sql l'istruzione
     * @param nodes le radici del piano
     */
    public record PinnedPlan(String sql, List<PlanTree.Node> nodes) {
        public PinnedPlan {
            nodes = List.copyOf(nodes);
        }
    }

    /** Apre la finestra del confronto. */
    public static PlanCompareWindow show(PinnedPlan pinned, PinnedPlan current) {
        PlanCompareWindow w = new PlanCompareWindow(pinned, current);
        w.stage.show();
        return w;
    }

    /** @return la tabella del confronto, per le prove */
    public TableView<PlanComparison.Row> table() {
        return table;
    }

    /** @return la finestra */
    public Stage stage() {
        return stage;
    }

    private static Label sqlLabel(String sql) {
        Label l = new Label(deer.client.app.ui.OneLine.of(sql, 140));
        l.setTooltip(new Tooltip(sql.length() > 2000 ? sql.substring(0, 2000) + "…" : sql));
        return l;
    }

    private static String totals(List<PlanComparison.Row> rows) {
        long higher = rows.stream().filter(r -> r.change() == PlanComparison.Change.HIGHER).count();
        long lower = rows.stream().filter(r -> r.change() == PlanComparison.Change.LOWER).count();
        long other = rows.stream().filter(r -> r.change() == PlanComparison.Change.DIFFERENT
                || r.change() == PlanComparison.Change.ADDED || r.change() == PlanComparison.Change.REMOVED).count();
        return I18n.t("exec.plan.totals", higher, lower, other);
    }

    private static String indent(int depth, PlanTree.Node node) {
        return node == null ? "" : "  ".repeat(depth) + node.operation();
    }

    private static String delta(PlanComparison.Row r) {
        return r.delta().map(d -> (d > 0 ? "+" : "") + String.format(Locale.ROOT, "%.2f", d)).orElse("");
    }

    private static String change(PlanComparison.Row r) {
        return switch (r.change()) {
            case SAME -> "";
            case HIGHER -> I18n.t("exec.plan.higher");
            case LOWER -> I18n.t("exec.plan.lower");
            case DIFFERENT -> I18n.t("exec.plan.different");
            case ADDED -> I18n.t("exec.plan.added");
            case REMOVED -> I18n.t("exec.plan.removed");
        };
    }

    private static TableColumn<PlanComparison.Row, String> column(String title,
            Function<PlanComparison.Row, String> value, double width) {
        TableColumn<PlanComparison.Row, String> c = new TableColumn<>(title);
        c.setPrefWidth(width);
        c.setSortable(false);
        c.setCellValueFactory(f -> new ReadOnlyStringWrapper(f.getValue() == null ? "" : value.apply(f.getValue())));
        return c;
    }
}
