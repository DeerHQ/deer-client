package deer.client.app.ui;

import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumnBase;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeTableView;
import javafx.scene.layout.Region;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Le misure fisse seguono la scala: larghezze di campi, pannelli e colonne, e la dimensione della finestra,
 * che però non supera lo schermo. Se il contenuto non ci sta, le finestre secondarie scorrono.
 */
final class ScaledWindows {
    private static final String SCALE = "scale.applied";

    private ScaledWindows() {}

    static void apply(Window w) {
        double factor = Icons.FACTOR.get();
        Object before = w.getProperties().get(SCALE);
        double previous = before instanceof Double d ? d : 1;
        if (w.getScene() == null || w.getScene().getRoot() == null || factor == 1 && previous == 1) {
            return;
        }
        w.getProperties().put(SCALE, factor);
        walk(w.getScene().getRoot(), factor);
        if (w instanceof Stage stage && !stage.isMaximized() && !stage.isFullScreen() && factor != previous) {
            Rectangle2D screen = Screen.getPrimary().getVisualBounds();
            var screens = Screen.getScreensForRectangle(w.getX(), w.getY(), w.getWidth(), w.getHeight());
            if (!screens.isEmpty()) {
                screen = screens.getFirst().getVisualBounds();
            }
            double width = Math.min(screen.getWidth(), w.getWidth() * factor / previous);
            double height = Math.min(screen.getHeight(), w.getHeight() * factor / previous);
            stage.setWidth(width);
            stage.setHeight(height);
            stage.setX(Math.max(screen.getMinX(), Math.min(stage.getX(), screen.getMaxX() - width)));
            stage.setY(Math.max(screen.getMinY(), Math.min(stage.getY(), screen.getMaxY() - height)));
            scrollable(stage, factor);
        }
    }

    /** Una finestra secondaria il cui contenuto non sta nello schermo si fa scorrere. */
    private static void scrollable(Stage stage, double factor) {
        var scene = stage.getScene();
        Parent root = scene.getRoot();
        if (factor <= 1 || stage.getOwner() == null || root instanceof ScrollPane
                || root instanceof javafx.scene.control.DialogPane || !(root instanceof Region region)) {
            return;
        }
        if (region.minHeight(-1) <= scene.getHeight() && region.minWidth(-1) <= scene.getWidth()) {
            return;
        }
        ScrollPane scroll = new ScrollPane();
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        scene.setRoot(scroll);
        scroll.setContent(region);
    }

    private static void walk(Node node, double factor) {
        if (node instanceof Region region && !node.getStyleClass().contains("icon")) {
            scale(region, "scale.pref", region.prefWidthProperty(), factor);
            scale(region, "scale.min", region.minWidthProperty(), factor);
        }
        if (node instanceof TableView<?> table) {
            table.getColumns().forEach(c -> column(c, factor));
        } else if (node instanceof TreeTableView<?> tree) {
            tree.getColumns().forEach(c -> column(c, factor));
        }
        if (node instanceof ScrollPane scroll && scroll.getContent() != null) {
            walk(scroll.getContent(), factor);
        } else if (node instanceof SplitPane split) {
            split.getItems().forEach(n -> walk(n, factor));
        } else if (node instanceof TabPane tabs) {
            for (Tab tab : tabs.getTabs()) {
                if (tab.getContent() != null) {
                    walk(tab.getContent(), factor);
                }
            }
        } else if (node instanceof Parent parent && !(node instanceof TableView<?>)) {
            parent.getChildrenUnmodifiable().forEach(n -> walk(n, factor));
        }
    }

    /** Solo le misure scritte a mano: quelle calcolate (valori negativi) e quelle legate restano. */
    private static void scale(Region region, String key, javafx.beans.property.DoubleProperty width, double factor) {
        if (width.isBound()) {
            return;
        }
        Object original = region.getProperties().get(key);
        double base = original instanceof Double d ? d : width.get();
        if (base > 0 && base < 2000) {
            region.getProperties().put(key, base);
            width.set(base * factor);
        }
    }

    private static void column(TableColumnBase<?, ?> column, double factor) {
        Object original = column.getProperties().get("scale.pref");
        double base = original instanceof Double d ? d : column.getPrefWidth();
        column.getProperties().put("scale.pref", base);
        column.setPrefWidth(base * factor);
        column.getColumns().forEach(c -> column(c, factor));
    }
}
