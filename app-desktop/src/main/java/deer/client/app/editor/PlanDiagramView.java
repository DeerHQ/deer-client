package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.sqleditor.PlanGraph;
import deer.client.app.shell.FileDialogs;
import deer.client.app.sqleditor.PlanTree;
import deer.client.app.ui.A11y;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import javafx.geometry.Insets;
import javafx.geometry.Rectangle2D;
import javafx.scene.Group;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Polyline;
import javafx.scene.transform.Scale;
import javafx.scene.transform.Transform;
import javafx.stage.FileChooser;
import javax.imageio.ImageIO;

/**
 * Il diagramma del piano: un riquadro per operazione, collegamenti più spessi
 * dove passano più righe, dettagli dell'operazione scelta, zoom, ricerca ed
 * esportazione in PNG. Avvisi e costo si leggono come testo e bordo, mai solo
 * dal colore. Frecce: padre, figlia, sorelle.
 */
public final class PlanDiagramView extends BorderPane {
    /** Oltre questi pixel l'immagine si riduce, per non esaurire la memoria. */
    private static final double MAX_PIXELS = 40_000_000;
    private static final int TILE = 2048;

    private final Pane canvas = new Pane();
    private final Label query = new Label();
    private final VBox paper = new VBox(query, canvas);
    private final Group zoomed = new Group(paper);
    private final ScrollPane scroll = new ScrollPane(new Group(zoomed));
    private final TextArea details = A11y.name(new TextArea(), I18n.t("plan.diagram.details"));
    private final TextField search = A11y.name(new TextField(), I18n.t("plan.diagram.search"));
    private final CheckBox withQuery = new CheckBox(I18n.t("plan.diagram.withQuery"));
    private final Label status = new Label();
    private final Scale zoom = new Scale(1, 1);
    private final javafx.beans.value.ChangeListener<Number> uiListener;
    private final List<VBox> views = new ArrayList<>();
    private PlanGraph graph = PlanGraph.of(List.of());
    private List<String> sqls = List.of();
    private int selected = -1;

    /** Crea un diagramma vuoto. */
    public PlanDiagramView() {
        getStyleClass().add("plan-diagram");
        getStylesheets().add(PlanDiagramView.class.getResource("/deer/client/app/sqleditor.css").toExternalForm());
        paper.getStyleClass().add("plan-paper");
        query.getStyleClass().add("plan-query");
        query.setManaged(false);
        query.setVisible(false);
        zoomed.getTransforms().add(zoom);
        var factor = deer.client.app.ui.Theme.scaleFactor();
        zoom(factor.get());
        uiListener = (o, a, b) -> zoom(zoom.getX() * b.doubleValue() / a.doubleValue());
        factor.addListener(new javafx.beans.value.WeakChangeListener<>(uiListener));
        scroll.setPannable(true);
        details.setEditable(false);
        details.setWrapText(true);
        search.setPromptText(I18n.t("plan.diagram.search"));
        search.setOnAction(e -> search(search.getText()));
        Button out = button("−", "plan.diagram.zoomOut", () -> zoom(zoom.getX() / 1.2));
        Button in = button("+", "plan.diagram.zoomIn", () -> zoom(zoom.getX() * 1.2));
        Button whole = button(I18n.t("plan.diagram.fit"), "plan.diagram.fit", this::fit);
        Button real = button("1:1", "plan.diagram.actualSize", () -> zoom(1));
        Button costly = button(I18n.t("plan.diagram.costliest"), "plan.diagram.costliest", this::selectCostliest);
        Button export = button(I18n.t("plan.diagram.export"), "plan.diagram.export", this::export);
        FlowPane bar = new FlowPane(8, 4, out, in, real, whole, search, costly, export, withQuery, status);
        bar.setPadding(new Insets(4, 6, 4, 6));
        setTop(bar);
        SplitPane split = new SplitPane(scroll, details);
        split.setDividerPositions(0.75);
        setCenter(split);
        addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.isShortcutDown() && (e.getCode() == KeyCode.PLUS || e.getCode() == KeyCode.ADD
                    || e.getCode() == KeyCode.EQUALS)) {
                zoom(zoom.getX() * 1.2);
            } else if (e.isShortcutDown() && (e.getCode() == KeyCode.MINUS || e.getCode() == KeyCode.SUBTRACT)) {
                zoom(zoom.getX() / 1.2);
            } else if (e.isShortcutDown() && e.getCode() == KeyCode.F) {
                search.requestFocus();
            } else {
                return;
            }
            e.consume();
        });
        scroll.addEventFilter(ScrollEvent.SCROLL, e -> {
            if (e.isShortcutDown()) {
                zoom(zoom.getX() * (e.getDeltaY() > 0 ? 1.1 : 1 / 1.1));
                e.consume();
            }
        });
    }

    private static Button button(String text, String nameKey, Runnable action) {
        Button b = A11y.name(new Button(text), I18n.t(nameKey));
        b.setOnAction(e -> action.run());
        return b;
    }

    /**
     * Mostra il piano di una o più istruzioni.
     *
     * @param plans le radici di ogni istruzione
     * @param statements il testo di ogni istruzione
     */
    public void show(List<List<PlanTree.Node>> plans, List<String> statements) {
        int keep = selected;
        boolean focused = views.stream().anyMatch(javafx.scene.Node::isFocused);
        graph = PlanGraph.of(plans);
        sqls = List.copyOf(statements);
        canvas.getChildren().clear();
        views.clear();
        selected = -1;
        details.clear();
        status.setText("");
        for (int i = 0; i < graph.statements().size(); i++) {
            PlanGraph.Statement s = graph.statements().get(i);
            String weight = s.weight().isPresent()
                    ? I18n.t("plan.diagram.weight", String.format(Locale.ROOT, "%.1f", s.weight().getAsDouble() * 100))
                    : I18n.t("plan.diagram.noWeight");
            Label header = new Label(I18n.t("plan.diagram.statement", i + 1) + " · " + weight);
            header.getStyleClass().add("plan-statement");
            header.relocate(0, s.top());
            canvas.getChildren().add(header);
        }
        for (PlanGraph.Box b : graph.boxes()) {
            if (b.parent() != null) {
                double from = b.parent().x() + PlanGraph.WIDTH;
                double to = b.x();
                double middle = (from + to) / 2;
                double y1 = b.parent().y() + PlanGraph.HEIGHT / 2;
                double y2 = b.y() + PlanGraph.HEIGHT / 2;
                Polyline edge = new Polyline(from, y1, middle, y1, middle, y2, to, y2);
                edge.getStyleClass().add("plan-edge");
                edge.setStrokeWidth(PlanGraph.thickness(b.node()));
                canvas.getChildren().add(edge);
            }
        }
        for (PlanGraph.Box b : graph.boxes()) {
            VBox view = node(b, views.size());
            views.add(view);
            canvas.getChildren().add(view);
        }
        canvas.setMinSize(graph.width(), graph.height());
        canvas.setPrefSize(graph.width(), graph.height());
        canvas.setMaxSize(graph.width(), graph.height());
        if (!views.isEmpty()) {
            int again = keep >= 0 && keep < views.size() ? keep : 0;
            select(again, false);
            if (focused) {
                views.get(again).requestFocus();
            }
        }
    }

    private VBox node(PlanGraph.Box b, int index) {
        PlanTree.Node n = b.node();
        Label title = new Label(n.operation());
        title.getStyleClass().add("plan-node-title");
        Label rows = new Label(rowsText(n));
        String marks = marks(b);
        Label flags = new Label(marks);
        flags.getStyleClass().add("plan-node-flags");
        VBox view = new VBox(2, title, rows, new Label(n.cost().isEmpty() ? "" : I18n.t("sqleditor.plan.cost") + " "
                + n.cost()), flags);
        view.getStyleClass().add("plan-node");
        if (!b.warnings().isEmpty()) {
            view.getStyleClass().add("plan-node-warning");
        }
        if (b.costliest()) {
            view.getStyleClass().add("plan-node-costliest");
        }
        view.setMinSize(PlanGraph.WIDTH, PlanGraph.HEIGHT);
        view.setPrefSize(PlanGraph.WIDTH, PlanGraph.HEIGHT);
        view.setMaxSize(PlanGraph.WIDTH, PlanGraph.HEIGHT);
        view.relocate(b.x(), b.y());
        view.setFocusTraversable(false);
        view.setAccessibleRole(javafx.scene.AccessibleRole.BUTTON);
        view.setAccessibleText(I18n.t("plan.diagram.node", n.operation(), b.depth() + 1, b.statement() + 1,
                b.children().size()) + ". " + rowsText(n) + (marks.isEmpty() ? "" : ". " + marks));
        view.setOnMouseClicked(e -> select(index, true));
        view.focusedProperty().addListener((o, a, focused) -> {
            if (focused && selected != index) {
                select(index, false);
            }
        });
        view.setOnKeyPressed(e -> {
            PlanGraph.Box to = switch (e.getCode()) {
                case LEFT -> b.parent();
                case RIGHT -> b.children().isEmpty() ? null : b.children().getFirst();
                case UP -> sibling(index, -1);
                case DOWN -> sibling(index, 1);
                default -> null;
            };
            if (to != null) {
                select(graph.boxes().indexOf(to), true);
            }
            if (e.getCode().isArrowKey()) {
                e.consume();
            }
        });
        return view;
    }

    /** L'operazione sopra o sotto allo stesso livello. */
    private PlanGraph.Box sibling(int index, int step) {
        int depth = graph.boxes().get(index).depth();
        for (int i = index + step; i >= 0 && i < graph.boxes().size(); i += step) {
            if (graph.boxes().get(i).depth() == depth) {
                return graph.boxes().get(i);
            }
        }
        return null;
    }

    private static String rowsText(PlanTree.Node n) {
        List<String> parts = new ArrayList<>();
        if (!n.rows().isEmpty()) {
            parts.add(I18n.t("sqleditor.plan.rows") + " " + n.rows());
        }
        if (!n.actualRows().isEmpty()) {
            parts.add(I18n.t("sqleditor.plan.actualRows") + " " + n.actualRows());
        }
        return String.join(" · ", parts);
    }

    private static String marks(PlanGraph.Box b) {
        List<String> out = new ArrayList<>();
        if (b.costliest()) {
            out.add("▲ " + I18n.t("plan.diagram.isCostliest"));
        }
        for (PlanGraph.Warning w : b.warnings()) {
            String key = "plan.diagram.warning." + w.name();
            out.add("! " + I18n.t(key));
        }
        return String.join("  ", out);
    }

    private static void measure(List<String> lines, String key, String value) {
        if (!value.isEmpty()) {
            lines.add(I18n.t(key) + " " + value);
        }
    }

    private void select(int index, boolean focus) {
        if (selected >= 0) {
            views.get(selected).getStyleClass().remove("plan-node-selected");
            views.get(selected).setFocusTraversable(false);
        }
        selected = index;
        VBox view = views.get(index);
        view.getStyleClass().add("plan-node-selected");
        // Una sola fermata di Tab: dentro il diagramma ci si muove con le frecce.
        view.setFocusTraversable(true);
        PlanGraph.Box b = graph.boxes().get(index);
        PlanTree.Node n = b.node();
        List<String> lines = new ArrayList<>();
        lines.add(n.operation());
        lines.add(rowsText(n));
        if (!n.cost().isEmpty()) {
            lines.add(I18n.t("sqleditor.plan.cost") + " " + n.cost());
        }
        measure(lines, "sqleditor.plan.deviation", n.deviation());
        measure(lines, "sqleditor.plan.executions", n.executions());
        measure(lines, "sqleditor.plan.elapsed", n.elapsed());
        measure(lines, "sqleditor.plan.cpu", n.cpu());
        measure(lines, "sqleditor.plan.logicalReads", n.logicalReads());
        measure(lines, "sqleditor.plan.physicalReads", n.physicalReads());
        measure(lines, "sqleditor.plan.memory", n.memory());
        lines.add(marks(b));
        lines.addAll(n.details());
        details.setText(String.join("\n", lines.stream().filter(l -> !l.isEmpty()).toList()));
        if (focus) {
            view.requestFocus();
            reveal(b);
        }
    }

    /** Porta l'operazione al centro della vista. */
    private void reveal(PlanGraph.Box b) {
        double w = graph.width() * zoom.getX();
        double h = graph.height() * zoom.getY();
        double seenW = scroll.getViewportBounds().getWidth();
        double seenH = scroll.getViewportBounds().getHeight();
        scroll.setHvalue(w <= seenW ? 0 : clamp(((b.x() + PlanGraph.WIDTH / 2) * zoom.getX() - seenW / 2) / (w - seenW)));
        scroll.setVvalue(h <= seenH ? 0 : clamp(((b.y() + PlanGraph.HEIGHT / 2) * zoom.getY() - seenH / 2) / (h - seenH)));
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private void zoom(double factor) {
        double f = Math.max(0.05, Math.min(3, factor));
        zoom.setX(f);
        zoom.setY(f);
    }

    /** Tutto il diagramma nella parte visibile: la panoramica. */
    private void fit() {
        if (graph.width() > 0) {
            zoom(Math.min(scroll.getViewportBounds().getWidth() / graph.width(),
                    scroll.getViewportBounds().getHeight() / graph.height()));
        }
    }

    private void search(String text) {
        int found = graph.find(text, selected);
        status.setText(found < 0 ? I18n.t("plan.diagram.notFound") : "");
        if (found >= 0) {
            select(found, true);
        }
    }

    private void selectCostliest() {
        for (int i = 0; i < graph.boxes().size(); i++) {
            if (graph.boxes().get(i).costliest()) {
                select(i, true);
            }
        }
    }

    /** Il diagramma come si stampa: riquadri con il loro testo e titoli delle istruzioni. */
    record Printed(List<deer.client.app.print.DiagramPages.Box> boxes, List<String> titles, List<Double> titleTops) {}

    Printed printed() {
        var made = new java.util.IdentityHashMap<PlanGraph.Box, deer.client.app.print.DiagramPages.Box>();
        List<deer.client.app.print.DiagramPages.Box> boxes = new ArrayList<>();
        for (PlanGraph.Box b : graph.boxes()) {
            PlanTree.Node n = b.node();
            var box = new deer.client.app.print.DiagramPages.Box(b.x(), b.y(), PlanGraph.WIDTH, PlanGraph.HEIGHT,
                    List.of(n.operation(), rowsText(n),
                            n.cost().isEmpty() ? "" : I18n.t("sqleditor.plan.cost") + " " + n.cost(), marks(b)),
                    b.parent() == null ? null : made.get(b.parent()));
            made.put(b, box);
            boxes.add(box);
        }
        List<String> titles = new ArrayList<>();
        List<Double> tops = new ArrayList<>();
        for (int i = 0; i < graph.statements().size(); i++) {
            titles.add(I18n.t("plan.diagram.statement", i + 1));
            tops.add(graph.statements().get(i).top());
        }
        return new Printed(boxes, titles, tops);
    }

    private void export() {
        if (graph.boxes().isEmpty()
                || !Fx.confirm(I18n.t("plan.diagram.export"), I18n.t("plan.diagram.exportWarning"))) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("piano.png");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG", "*.png"));
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, getScene().getWindow());
        if (file == null) {
            return;
        }
        BufferedImage image = image(withQuery.isSelected());
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                if (!ImageIO.write(image, "png", file)) {
                    throw new IOException(I18n.t("png.noWriter"));
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), done -> status.setText(I18n.t("plan.diagram.exported", file.getName())),
                e -> status.setText(Fx.message(e)));
    }

    /** L'immagine di tutto il diagramma, non della parte visibile, letta a riquadri. */
    BufferedImage image(boolean includeQuery) {
        query.setText(String.join("\n\n", sqls));
        query.setManaged(includeQuery);
        query.setVisible(includeQuery);
        try {
            paper.applyCss();
            paper.autosize();
            paper.layout();
            double w = paper.getLayoutBounds().getWidth();
            double h = paper.getLayoutBounds().getHeight();
            double scale = Math.min(1, Math.sqrt(MAX_PIXELS / Math.max(1, w * h)));
            int width = (int) Math.max(1, Math.ceil(w * scale));
            int height = (int) Math.max(1, Math.ceil(h * scale));
            BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < height; y += TILE) {
                for (int x = 0; x < width; x += TILE) {
                    int tw = Math.min(TILE, width - x);
                    int th = Math.min(TILE, height - y);
                    SnapshotParameters params = new SnapshotParameters();
                    params.setTransform(Transform.scale(scale, scale));
                    params.setViewport(new Rectangle2D(x, y, tw, th));
                    WritableImage tile = paper.snapshot(params, null);
                    int[] pixels = new int[tw * th];
                    tile.getPixelReader().getPixels(0, 0, tw, th,
                            javafx.scene.image.PixelFormat.getIntArgbInstance(), pixels, 0, tw);
                    out.setRGB(x, y, tw, th, pixels, 0, tw);
                }
            }
            return out;
        } finally {
            query.setManaged(false);
            query.setVisible(false);
        }
    }

    /** @return il diagramma mostrato, per le prove */
    public PlanGraph graph() {
        return graph;
    }
}
