package deer.client.app.insight;

import deer.client.analysis.lineage.ColumnKey;
import deer.client.analysis.lineage.Lineage;
import deer.client.analysis.lineage.LineageGraph;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.AnalysisStyles;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.sql.ColumnLineage.Use;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.CubicCurve;
import javafx.stage.Stage;

/**
 * Il lineage di una colonna: a sinistra le colonne da cui prende il valore,
 * fino alle tabelle; a destra le colonne che lo prendono da lei e gli oggetti
 * e gli script che la leggono. Una linea tratteggiata è una condizione
 * ({@code WHERE}, {@code JOIN}, {@code GROUP BY}): decide le righe, non il
 * valore. Un clic su una colonna la mette al centro.
 */
public final class LineageWindow {
    private static final double NODE_WIDTH = 230;
    private static final double NODE_HEIGHT = 30;
    private static final double COLUMN_GAP = 90;
    private static final double ROW_GAP = 10;
    private static final double MARGIN = 24;

    private final AppContext app;
    private final InsightHost host;
    private final DatabaseSession session;
    private final String catalog;
    private final String schema;
    private final Pane canvas = new Pane();
    private final Label status = new Label();
    private final TextField filter = new TextField();
    private final ComboBox<ColumnKey> chooser = new ComboBox<>();
    private final CheckBox conditions = new CheckBox(I18n.t("lineage.conditions"));
    private LineageGraph graph;
    private ColumnKey root;
    private LineageGraph.Trace up;
    private LineageGraph.Trace down;
    private boolean choosing;
    /** Che cosa apre il doppio clic, dopo il primo clic su una colonna; {@code null} se il clic non era lì. */
    private Runnable centered;
    private Stage stage;

    private LineageWindow(AppContext app, InsightHost host, DatabaseSession session, String catalog, String schema) {
        this.app = app;
        this.host = host;
        this.session = session;
        this.catalog = catalog;
        this.schema = schema;
    }

    /**
     * Apre il lineage di una colonna.
     *
     * @param host chi apre gli oggetti con un doppio clic, o {@code null}
     * @param schema lo schema, {@code null} per un database senza schemi
     * @param table la tabella o la vista da cui partire, o {@code null}
     * @param column la colonna da cui partire; {@code null} per la prima della tabella
     */
    public static CompletableFuture<LineageWindow> show(AppContext app, InsightHost host, ConnectionProfile profile,
            String catalog, String schema, String table, String column) {
        CompletableFuture<LineageWindow> out = new CompletableFuture<>();
        Fx.on(app.sessions().connect(profile), s -> {
            LineageWindow already = OpenWindows.find(LineageWindow.class, s, catalog, schema, table, column).orElse(null);
            if (already != null) {
                out.complete(already);
                return;
            }
            LineageWindow w = new LineageWindow(app, host, s, catalog, schema);
            try {
                w.open(table, column);
                OpenWindows.opened(w.stage, w, s, catalog, schema, table, column);
                out.complete(w);
            } catch (RuntimeException ex) {
                org.slf4j.LoggerFactory.getLogger(LineageWindow.class).error("Finestra non aperta", ex);
                out.completeExceptionally(ex);
            }
        }, e -> {
            Fx.error(I18n.t("lineage.title", profile.name()), e);
            out.completeExceptionally(e);
        });
        return out;
    }

    /** Vero quando il grafo è stato letto, bene o male. */
    boolean loaded() {
        return graph != null;
    }

    /** La colonna al centro, o {@code null}. */
    ColumnKey root() {
        return root;
    }

    /** I nomi delle colonne a monte, dalle più vicine. */
    List<String> upstream() {
        return up == null ? List.of() : visible(up).stream().map(s -> s.column().label()).toList();
    }

    /** I nomi delle colonne e degli oggetti a valle, dai più vicini. */
    List<String> downstream() {
        return down == null ? List.of() : visible(down).stream().map(s -> s.column().label()).toList();
    }

    /** I nodi disegnati, colonna al centro compresa. */
    int nodes() {
        return (int) canvas.getChildren().stream().filter(n -> n instanceof Button).count();
    }

    /** Le linee disegnate. */
    int curves() {
        return (int) canvas.getChildren().stream().filter(n -> n instanceof CubicCurve).count();
    }

    /** Il nodo disegnato di una colonna, per le prove; {@code null} se non c'è. */
    Button node(String label) {
        return canvas.getChildren().stream().filter(n -> n instanceof Button b && b.getText().equals(label))
                .map(Button.class::cast).findFirst().orElse(null);
    }

    /** Mette una colonna al centro. */
    void center(ColumnKey column) {
        choosing = true;
        chooser.getSelectionModel().select(column);
        choosing = false;
        root = column;
        up = graph.upstream(column);
        down = graph.downstream(column);
        draw();
    }

    /** Mostra o nasconde le condizioni. */
    void showConditions(boolean show) {
        conditions.setSelected(show);
    }

    /** La finestra aperta, per le prove. */
    Stage stage() {
        return stage;
    }

    private void open(String table, String column) {
        canvas.getStyleClass().add("lineage-canvas");
        filter.setPromptText(I18n.t("lineage.filter"));
        A11y.name(filter, I18n.t("lineage.filter"));
        A11y.name(chooser, I18n.t("lineage.column"));
        chooser.setPrefWidth(320);
        chooser.setVisibleRowCount(18);
        chooser.setCellFactory(v -> cell());
        chooser.setButtonCell(cell());
        chooser.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null && !choosing && graph != null) {
                center(b);
            }
        });
        filter.textProperty().addListener((o, a, b) -> fillChooser());
        conditions.setSelected(true);
        conditions.selectedProperty().addListener((o, a, b) -> draw());
        HBox top = new HBox(10, AnalysisStyles.label(I18n.t("lineage.column"), chooser), chooser, filter, conditions);
        top.setAlignment(Pos.CENTER_LEFT);
        Label legend = new Label(I18n.t("lineage.legend"));
        legend.setWrapText(true);
        legend.getStyleClass().add("map-legend");
        ScrollPane scroll = new ScrollPane(canvas);
        scroll.setPannable(true);
        scroll.addEventFilter(MouseEvent.MOUSE_PRESSED, this::secondClick);
        scroll.addEventFilter(MouseEvent.MOUSE_CLICKED, this::secondClick);
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        A11y.name(scroll, I18n.t("lineage.graph"));
        status.getStyleClass().addAll("tool-status", "status-message");
        status.setWrapText(true);
        status.setText(I18n.t("lineage.loading"));
        VBox head = new VBox(6, top, legend);
        head.setPadding(new Insets(0, 0, 8, 0));
        BorderPane root = new BorderPane(scroll, head, null, status, null);
        BorderPane.setMargin(status, new Insets(8, 0, 0, 0));
        root.setPadding(new Insets(10));
        stage = AnalysisStyles.window(I18n.t("lineage.title", SchemaLoad.scope(session, schema)), root, 1180, 700);
        Fx.on(Lineage.load(session, catalog, schema, app.scriptsFolder()), g -> {
            graph = g;
            fillChooser();
            ColumnKey start = table == null ? null : column == null
                    ? g.columns().stream().filter(c -> c.schema().isEmpty() && c.object().equalsIgnoreCase(table))
                            .findFirst().orElse(null)
                    : g.find(null, table, column).orElse(new ColumnKey("", table, column));
            if (start != null) {
                center(start);
            } else {
                status.setText(I18n.t(g.columns().isEmpty() ? "lineage.empty" : "lineage.choose"));
            }
        }, e -> {
            graph = LineageGraph.EMPTY;
            status.setText(I18n.t("lineage.failed", Fx.message(e)));
        });
    }

    private static ListCell<ColumnKey> cell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(ColumnKey k, boolean empty) {
                super.updateItem(k, empty);
                setText(empty || k == null ? null : k.label());
            }
        };
    }

    private void fillChooser() {
        if (graph == null) {
            return;
        }
        String wanted = filter.getText() == null ? "" : filter.getText().strip().toLowerCase(Locale.ROOT);
        List<ColumnKey> items = graph.columns().stream().filter(c -> wanted.isEmpty()
                || c.label().toLowerCase(Locale.ROOT).contains(wanted)).toList();
        choosing = true;
        chooser.setItems(FXCollections.observableArrayList(items));
        if (root != null && items.contains(root)) {
            chooser.getSelectionModel().select(root);
        }
        choosing = false;
    }

    private List<LineageGraph.Step> visible(LineageGraph.Trace trace) {
        return trace.steps().stream().filter(s -> conditions.isSelected() || !s.filter()).toList();
    }

    // ------------------------------------------------------------------ disegno

    private void draw() {
        canvas.getChildren().clear();
        if (root == null || up == null || down == null) {
            return;
        }
        List<LineageGraph.Step> left = visible(up);
        List<LineageGraph.Step> right = visible(down);
        int leftDepth = left.stream().mapToInt(LineageGraph.Step::depth).max().orElse(0);
        int rightDepth = right.stream().mapToInt(LineageGraph.Step::depth).max().orElse(0);
        int tallest = 1;
        for (int d = 1; d <= Math.max(leftDepth, rightDepth); d++) {
            int depth = d;
            tallest = Math.max(tallest, (int) Math.max(left.stream().filter(s -> s.depth() == depth).count(),
                    right.stream().filter(s -> s.depth() == depth).count()));
        }
        double height = tallest * (NODE_HEIGHT + ROW_GAP);
        double step = NODE_WIDTH + COLUMN_GAP;
        double centerX = MARGIN + leftDepth * step;
        Button center = node(root, 0, false, null, true);
        place(center, centerX, MARGIN + (height - NODE_HEIGHT) / 2);
        center.getStyleClass().add("lineage-root");
        Map<ColumnKey, Button> leftNodes = side(left, up, true, centerX, step, height);
        Map<ColumnKey, Button> rightNodes = side(right, down, false, centerX, step, height);
        leftNodes.put(root, center);
        rightNodes.put(root, center);
        List<CubicCurve> curves = new ArrayList<>();
        curves.addAll(curves(up, leftNodes));
        curves.addAll(curves(down, rightNodes));
        canvas.getChildren().addAll(0, curves);
        canvas.getChildren().add(center);
        canvas.setMinSize(centerX + NODE_WIDTH + rightDepth * step + MARGIN, height + 2 * MARGIN);
        long origins = up.ends().size();
        long uses = right.size();
        String text = left.isEmpty() && right.isEmpty() ? I18n.t("lineage.alone", root.label())
                : I18n.t("lineage.status", root.label(), left.size(), origins, uses);
        if (graph.unreadable() > 0) {
            text += " " + I18n.t("lineage.unreadable", graph.unreadable());
        }
        if (graph.skipped() > 0) {
            text += " " + I18n.t("lineage.skipped", graph.skipped());
        }
        status.setText(text);
    }

    private Map<ColumnKey, Button> side(List<LineageGraph.Step> steps, LineageGraph.Trace trace, boolean left,
            double centerX, double step, double height) {
        Map<ColumnKey, Button> out = new LinkedHashMap<>();
        Map<Integer, Integer> rows = new LinkedHashMap<>();
        for (LineageGraph.Step s : steps) {
            int depth = s.depth();
            long inColumn = steps.stream().filter(o -> o.depth() == depth).count();
            int row = rows.merge(depth, 1, Integer::sum) - 1;
            double x = centerX + (left ? -depth : depth) * step;
            double y = MARGIN + (height - inColumn * (NODE_HEIGHT + ROW_GAP) + ROW_GAP) / 2
                    + row * (NODE_HEIGHT + ROW_GAP);
            Button b = node(s.column(), depth, s.filter(), trace.linkTo(s.column()).orElse(null), left);
            place(b, x, y);
            canvas.getChildren().add(b);
            out.put(s.column(), b);
        }
        return out;
    }

    private static void place(Button b, double x, double y) {
        b.setLayoutX(x);
        b.setLayoutY(y);
    }

    private Button node(ColumnKey key, int depth, boolean filter, LineageGraph.Link link, boolean left) {
        Button b = new Button(key.label());
        // Nei nomi delle colonne il trattino basso è un carattere, non una scorciatoia.
        b.setMnemonicParsing(false);
        b.setMinSize(NODE_WIDTH, NODE_HEIGHT);
        b.setPrefSize(NODE_WIDTH, NODE_HEIGHT);
        b.setMaxSize(NODE_WIDTH, NODE_HEIGHT);
        b.getStyleClass().add("lineage-node");
        if (filter) {
            b.getStyleClass().add("lineage-condition");
        }
        if (key.wholeObject()) {
            b.getStyleClass().add("lineage-object");
        }
        String tip;
        if (depth == 0) {
            tip = I18n.t("lineage.tip.root", key.label());
        } else {
            String where = link == null ? "" : I18n.t("lineage.tip.via", link.via(), link.viaType(), link.line());
            String key18 = filter ? "lineage.tip.condition" : left ? "lineage.tip.up" : key.wholeObject()
                    ? "lineage.tip.reads" : "lineage.tip.down";
            tip = I18n.t(key18, key.label(), depth) + (where.isEmpty() ? "" : " " + where);
        }
        b.setTooltip(new Tooltip(tip));
        b.setAccessibleText(tip);
        // Con il tasto destro o il doppio clic si apre l'oggetto in cui l'arco è scritto.
        Runnable open = host != null && key.schema().isEmpty() && link != null ? () -> openVia(link) : () -> { };
        if (!key.wholeObject() && depth > 0) {
            b.setOnAction(e -> {
                centered = open;
                center(key);
            });
        }
        b.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                open.run();
            }
        });
        return b;
    }

    /**
     * Il doppio clic su una colonna: il primo clic l'ha messa al centro e ha rifatto il disegno, quindi il
     * secondo cade su un altro nodo, o sul vuoto. Vale per il nodo del primo, e quello che c'è sotto non lo
     * riceve.
     */
    private void secondClick(MouseEvent e) {
        if (e.getButton() != MouseButton.PRIMARY) {
            return;
        }
        if (e.getEventType() == MouseEvent.MOUSE_PRESSED && e.getClickCount() == 1) {
            centered = null;
        } else if (centered != null && e.getClickCount() > 1) {
            e.consume();
            if (e.getEventType() == MouseEvent.MOUSE_CLICKED && e.getClickCount() == 2) {
                centered.run();
            }
        }
    }

    private void openVia(LineageGraph.Link link) {
        MetaKind kind;
        try {
            kind = MetaKind.valueOf(link.viaType().replace(' ', '_'));
        } catch (IllegalArgumentException e) {
            // Uno script non è un oggetto del database.
            return;
        }
        host.openObject(session.profile(), new MetaNode(kind, link.via(), catalog, schema, null, null, "", false));
    }

    private List<CubicCurve> curves(LineageGraph.Trace trace, Map<ColumnKey, Button> nodes) {
        List<CubicCurve> out = new ArrayList<>();
        for (LineageGraph.Link l : trace.links()) {
            if (l.use() == Use.FILTER && !conditions.isSelected()) {
                continue;
            }
            Button from = find(nodes, l.from());
            Button to = find(nodes, l.to());
            if (from == null || to == null || from == to) {
                continue;
            }
            double x1 = from.getLayoutX() + NODE_WIDTH;
            double y1 = from.getLayoutY() + NODE_HEIGHT / 2;
            double x2 = to.getLayoutX();
            double y2 = to.getLayoutY() + NODE_HEIGHT / 2;
            double bend = Math.max(40, Math.abs(x2 - x1) / 2);
            CubicCurve c = new CubicCurve(x1, y1, x1 + bend, y1, x2 - bend, y2, x2, y2);
            c.getStyleClass().add("lineage-link");
            if (l.use() == Use.FILTER) {
                c.getStyleClass().add("lineage-link-condition");
                c.getStrokeDashArray().setAll(6.0, 5.0);
            }
            c.setFill(null);
            c.setMouseTransparent(true);
            out.add(c);
        }
        return out;
    }

    /** Il nodo di una colonna; per un oggetto intero, quello di una sua colonna dalla stessa parte. */
    private static Button find(Map<ColumnKey, Button> nodes, ColumnKey key) {
        Button exact = nodes.get(key);
        if (exact != null || !key.wholeObject()) {
            return exact;
        }
        for (Map.Entry<ColumnKey, Button> e : nodes.entrySet()) {
            if (e.getKey().schema().equalsIgnoreCase(key.schema())
                    && e.getKey().object().equalsIgnoreCase(key.object())) {
                return e.getValue();
            }
        }
        return null;
    }
}
