package deer.client.app.insight;

import deer.client.analysis.graph.SchemaGraph;
import deer.client.analysis.graph.TableKey;
import deer.client.analysis.graph.Treemap;
import deer.client.analysis.growth.TableStat;
import deer.client.analysis.growth.TableStats;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.AnalysisStyles;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import java.text.NumberFormat;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Group;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.RadioButton;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;
import javafx.stage.Stage;

/**
 * La mappa di uno schema: un rettangolo per tabella, grande quanto le sue
 * righe stimate (o i suoi byte, con un minimo perché anche le tabelle piccole si
 * vedano), colorato secondo quante chiavi esterne la
 * toccano; accanto, le tabelle più collegate e quelle senza chiavi. Il clic
 * su una tabella la apre.
 */
public final class DatabaseMapWindow {
    private final AppContext app;
    private final InsightHost host;
    private final DatabaseSession session;
    private final String schema;
    private final Pane canvas = new Pane();
    private final Label status = new Label();
    private final ListView<SchemaGraph.Degree> hubs = A11y.name(new ListView<>(), I18n.t("map.hubs"));
    private final ListView<TableKey> noPk = A11y.name(new ListView<>(), I18n.t("map.noPk"));
    private final ListView<TableKey> keyless = A11y.name(new ListView<>(), I18n.t("map.keyless"));
    private final RadioButton byRows = new RadioButton(I18n.t("map.byRows"));
    private final RadioButton byBytes = new RadioButton(I18n.t("map.byBytes"));
    private SchemaGraph graph;
    private Map<TableKey, TableStat> stats = Map.of();
    private int maxDegree = 1;
    private Stage stage;

    private DatabaseMapWindow(AppContext app, InsightHost host, DatabaseSession session, String schema) {
        this.app = app;
        this.host = host;
        this.session = session;
        this.schema = schema;
    }

    /** Apre la mappa dello schema ({@code null} per un database senza schemi). */
    public static java.util.concurrent.CompletableFuture<DatabaseMapWindow> show(AppContext app, InsightHost host,
            ConnectionProfile profile, String catalog, String schema) {
        java.util.concurrent.CompletableFuture<DatabaseMapWindow> out = new java.util.concurrent.CompletableFuture<>();
        Fx.on(app.sessions().connect(profile), s -> {
            DatabaseMapWindow already = OpenWindows.find(DatabaseMapWindow.class, s, catalog, schema).orElse(null);
            if (already != null) {
                out.complete(already);
                return;
            }
            DatabaseMapWindow w = new DatabaseMapWindow(app, host, s, schema);
            try {
                w.open(catalog);
                OpenWindows.opened(w.stage, w, s, catalog, schema);
                out.complete(w);
            } catch (RuntimeException ex) {
                org.slf4j.LoggerFactory.getLogger(DatabaseMapWindow.class).error("Finestra non aperta", ex);
                out.completeExceptionally(ex);
            }
        }, e -> {
            Fx.error(I18n.t("map.title", profile.name()), e);
            out.completeExceptionally(e);
        });
        return out;
    }

    /** Vero quando tabelle e statistiche sono lette. */
    boolean loaded() {
        return graph != null;
    }

    /** I rettangoli disegnati. */
    int cells() {
        return canvas.getChildren().size();
    }

    /** Le tabelle più collegate. */
    List<SchemaGraph.Degree> hubs() {
        return List.copyOf(hubs.getItems());
    }

    /** La finestra aperta, per le prove. */
    Stage stage() {
        return stage;
    }

    private void open(String catalog) {
        String title = I18n.t("map.title", SchemaLoad.scope(session, schema));
        canvas.getStyleClass().add("map-canvas");
        canvas.setMinSize(200, 200);
        canvas.widthProperty().addListener((o, a, b) -> draw());
        canvas.heightProperty().addListener((o, a, b) -> draw());
        ToggleGroup metric = new ToggleGroup();
        byRows.setToggleGroup(metric);
        byBytes.setToggleGroup(metric);
        byRows.setSelected(true);
        metric.selectedToggleProperty().addListener((o, a, b) -> draw());
        Label legend = new Label(I18n.t("map.legend"));
        HBox top = new HBox(12, new Label(I18n.t("map.size")), byRows, byBytes, legend);
        top.getStyleClass().add("map-legend");
        top.setPadding(new Insets(0, 0, 6, 0));
        hubs.setCellFactory(v -> A11y.readGraphic(new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(SchemaGraph.Degree d, boolean empty) {
                super.updateItem(d, empty);
                setText(empty || d == null ? null : I18n.t("map.hubLine", graph.label(d.table()), d.incoming(),
                        d.outgoing()));
            }
        }));
        openOnClick(hubs, d -> host.openObject(session.profile(), d.table().node()));
        openOnClick(noPk, k -> host.openObject(session.profile(), k.node()));
        openOnClick(keyless, k -> host.openObject(session.profile(), k.node()));
        for (ListView<?> l : List.of(hubs, noPk, keyless)) {
            l.setPlaceholder(new Label(I18n.t("map.none")));
        }
        VBox side = new VBox(new TitledPane(I18n.t("map.hubs"), hubs), new TitledPane(I18n.t("map.noPk"), noPk),
                new TitledPane(I18n.t("map.keyless"), keyless));
        SplitPane split = new SplitPane(canvas, side);
        split.setOrientation(Orientation.HORIZONTAL);
        split.setDividerPositions(0.72);
        status.getStyleClass().addAll("tool-status", "status-message");
        status.setText(I18n.t("map.loading"));
        BorderPane root = new BorderPane(split, top, null, status, null);
        root.setPadding(new Insets(10));
        stage = AnalysisStyles.window(title, root, 1100, 720);
        var model = SchemaLoad.load(app, session, catalog, schema);
        var sizes = TableStats.collect(session);
        Fx.on(model.thenCombine(sizes, (m, s) -> new Object[] {m, s}), pair -> {
            SchemaLoad.Loaded loaded = (SchemaLoad.Loaded) pair[0];
            @SuppressWarnings("unchecked")
            List<TableStat> list = (List<TableStat>) pair[1];
            show(loaded, list);
        }, e -> status.setText(I18n.t("map.failed", Fx.message(e))));
    }

    private static <T> void openOnClick(ListView<T> list, Consumer<T> open) {
        list.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2
                    && list.getSelectionModel().getSelectedItem() != null) {
                open.accept(list.getSelectionModel().getSelectedItem());
            }
        });
        list.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER && list.getSelectionModel().getSelectedItem() != null) {
                open.accept(list.getSelectionModel().getSelectedItem());
            }
        });
    }

    private void show(SchemaLoad.Loaded loaded, List<TableStat> list) {
        graph = loaded.graph();
        Map<TableKey, TableStat> byKey = new HashMap<>();
        // Senza schemi, lo «schema» delle statistiche è il catalogo.
        boolean schemas = session.plugin().usesSchemas();
        for (TableStat s : list) {
            graph.resolve(schemas ? new TableKey(null, s.schema(), s.table())
                    : new TableKey(s.schema(), "", s.table())).ifPresent(k -> byKey.put(k, s));
        }
        stats = byKey;
        maxDegree = Math.max(1, graph.degrees().stream().mapToInt(SchemaGraph.Degree::total).max().orElse(1));
        hubs.getItems().setAll(graph.hubs(30));
        noPk.getItems().setAll(graph.withoutPrimaryKey());
        keyless.getItems().setAll(graph.keyless());
        cellText(noPk);
        cellText(keyless);
        status.setText(I18n.t("map.status", graph.tables().size(), graph.links().size(), loaded.virtualLinks()));
        draw();
    }

    private void cellText(ListView<TableKey> list) {
        list.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(TableKey k, boolean empty) {
                super.updateItem(k, empty);
                setText(empty || k == null ? null : graph.label(k));
            }
        });
    }

    /** Quanto pesa una tabella: righe o byte, almeno 1 perché si veda anche vuota. */
    private double weight(TableKey key) {
        TableStat s = stats.get(key);
        long v = s == null ? -1 : byBytes.isSelected() ? s.bytes() : s.rows();
        return Math.max(1, v);
    }

    private void draw() {
        canvas.getChildren().clear();
        if (graph == null) {
            return;
        }
        Map<TableKey, SchemaGraph.Degree> degrees = new HashMap<>();
        graph.degrees().forEach(d -> degrees.put(d.table(), d));
        double sum = graph.tables().stream().mapToDouble(this::weight).sum();
        // Anche le tabelle piccolissime restano visibili e cliccabili: almeno il 2% dell'area.
        double floor = sum * 0.02;
        List<Treemap.Item<TableKey>> items = graph.tables().stream()
                .map(k -> new Treemap.Item<>(k, Math.max(weight(k), floor))).toList();
        NumberFormat nf = NumberFormat.getIntegerInstance(I18n.locale());
        for (Treemap.Cell<TableKey> c : Treemap.layout(items, 0, 0, canvas.getWidth(), canvas.getHeight())) {
            SchemaGraph.Degree d = degrees.get(c.key());
            int total = d == null ? 0 : d.total();
            Rectangle r = new Rectangle(c.x(), c.y(), c.width(), c.height());
            r.getStyleClass().add("map-cell");
            r.setFill(colour(total));
            TableStat s = stats.get(c.key());
            String rows = s == null || s.rows() < 0 ? "?" : nf.format(s.rows());
            String bytes = s == null || s.bytes() < 0 ? "?" : bytes(s.bytes());
            String tip = I18n.t("map.tip", graph.label(c.key()), rows, bytes, d == null ? 0 : d.incoming(),
                    d == null ? 0 : d.outgoing());
            Tooltip.install(r, new Tooltip(tip));
            r.setAccessibleText(tip);
            r.setOnMouseClicked(e -> host.openObject(session.profile(), c.key().node()));
            r.setCursor(javafx.scene.Cursor.HAND);
            Group g = new Group(r);
            if (c.width() > 40 && c.height() > 16) {
                Text t = new Text(c.x() + 4, c.y() + 14,
                        graph.severalCatalogs() ? graph.label(c.key()) : c.key().name());
                t.getStyleClass().add("map-cell-label");
                t.setFill(total * 2 > maxDegree ? Color.WHITE : Color.BLACK);
                t.setMouseTransparent(true);
                t.setClip(new Rectangle(c.x(), c.y(), c.width() - 2, c.height()));
                g.getChildren().add(t);
            }
            canvas.getChildren().add(g);
        }
    }

    /** Dal grigio chiaro (nessuna chiave esterna) al blu (la tabella più collegata). */
    private Color colour(int total) {
        double f = Math.min(1, (double) total / maxDegree);
        return Color.rgb(225, 228, 232).interpolate(Color.rgb(31, 94, 168), f);
    }

    static String bytes(long b) {
        if (b < 1024) {
            return b + " B";
        }
        String[] units = {"KB", "MB", "GB", "TB"};
        double v = b;
        int i = -1;
        while (v >= 1024 && i < units.length - 1) {
            v /= 1024;
            i++;
        }
        return String.format(I18n.locale(), "%.1f %s", v, units[i]);
    }
}
