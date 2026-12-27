package deer.client.app.insight;

import deer.client.analysis.graph.JoinSql;
import deer.client.analysis.graph.SchemaGraph;
import deer.client.analysis.graph.TableKey;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.AnalysisStyles;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import java.util.List;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * «Come collego A a B?»: i percorsi più corti tra due tabelle attraverso le
 * chiavi esterne (vere e virtuali), al più cinque, e la SELECT con le JOIN
 * del percorso scelto, da aprire in un editor. Non esegue niente.
 */
public final class JoinPathDialog {
    /** Percorsi mostrati. */
    static final int PATHS = 5;
    /** Passi massimi di un percorso. */
    static final int MAX_STEPS = 6;

    private final DatabaseSession session;
    private final InsightHost host;
    private final ComboBox<TableKey> from = A11y.name(new ComboBox<>(), I18n.t("join.from"));
    private final ComboBox<TableKey> to = A11y.name(new ComboBox<>(), I18n.t("join.to"));
    private final ListView<List<SchemaGraph.Step>> paths = A11y.name(new ListView<>(), I18n.t("join.paths"));
    private final TextArea sql = A11y.name(new TextArea(), I18n.t("join.sql"));
    private final Label status = new Label();
    private SchemaGraph graph;
    private Stage stage;

    private JoinPathDialog(DatabaseSession session, InsightHost host) {
        this.session = session;
        this.host = host;
    }

    /**
     * Apre la finestra.
     *
     * @param start la tabella di partenza già scelta, o {@code null}
     */
    public static java.util.concurrent.CompletableFuture<JoinPathDialog> show(AppContext app, InsightHost host,
            ConnectionProfile profile, String catalog, String schema, TableKey start) {
        java.util.concurrent.CompletableFuture<JoinPathDialog> out = new java.util.concurrent.CompletableFuture<>();
        Fx.on(app.sessions().connect(profile), s -> {
            JoinPathDialog already = OpenWindows.find(JoinPathDialog.class, s, catalog, schema, start).orElse(null);
            if (already != null) {
                out.complete(already);
                return;
            }
            JoinPathDialog d = new JoinPathDialog(s, host);
            try {
                d.open(app, catalog, schema, start);
                OpenWindows.opened(d.stage, d, s, catalog, schema, start);
                out.complete(d);
            } catch (RuntimeException ex) {
                org.slf4j.LoggerFactory.getLogger(JoinPathDialog.class).error("Finestra non aperta", ex);
                out.completeExceptionally(ex);
            }
        }, e -> {
            Fx.error(I18n.t("join.title", profile.name()), e);
            out.completeExceptionally(e);
        });
        return out;
    }

    /** La finestra aperta, per le prove. */
    Stage stage() {
        return stage;
    }

    private void open(AppContext app, String catalog, String schema, TableKey start) {
        StringConverter<TableKey> names = new StringConverter<>() {
            @Override
            public String toString(TableKey k) {
                return k == null ? "" : graph == null ? k.label() : graph.label(k);
            }

            @Override
            public TableKey fromString(String s) {
                return graph == null || s == null ? null : graph.find(s).orElse(null);
            }
        };
        from.setConverter(names);
        to.setConverter(names);
        from.setEditable(true);
        to.setEditable(true);
        from.setMaxWidth(Double.MAX_VALUE);
        to.setMaxWidth(Double.MAX_VALUE);
        Button find = new Button(I18n.t("join.find"));
        find.setDefaultButton(true);
        find.setOnAction(e -> find());
        Button swap = new Button(I18n.t("join.swap"));
        swap.setOnAction(e -> {
            TableKey a = from.getValue();
            from.setValue(to.getValue());
            to.setValue(a);
            find();
        });
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(8);
        form.addRow(0, deer.client.app.automation.AnalysisStyles.label(I18n.t("join.from"), from), from);
        form.addRow(1, deer.client.app.automation.AnalysisStyles.label(I18n.t("join.to"), to), to, new HBox(6, find, swap));
        GridPane.setHgrow(from, Priority.ALWAYS);
        GridPane.setHgrow(to, Priority.ALWAYS);
        paths.setPlaceholder(new Label(I18n.t("join.noPaths")));
        paths.setPrefHeight(150);
        paths.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(List<SchemaGraph.Step> p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null : I18n.t("join.pathLine", p.size(), graph.chain(p)));
            }
        });
        paths.getSelectionModel().selectedItemProperty().addListener((o, a, p) -> sql.setText(p == null ? ""
                : JoinSql.select(p, k -> session.plugin().qualified(k.node()), session.plugin()::quoteIdentifier)));
        sql.setEditable(false);
        sql.getStyleClass().add("code-area");
        sql.setPrefRowCount(10);
        Button openEditor = new Button(I18n.t("join.openEditor"));
        openEditor.disableProperty().bind(sql.textProperty().isEmpty());
        openEditor.setOnAction(e -> host.openEditor(session.profile(), sql.getText() + ";\n"));
        Button close = new Button(I18n.t("an.close"));
        close.setCancelButton(true);
        close.setOnAction(e -> stage.close());
        status.getStyleClass().addAll("tool-status", "status-message");
        status.setText(I18n.t("map.loading"));
        VBox center = new VBox(8, form, new Label(I18n.t("join.paths")), paths, new Label(I18n.t("join.sql")), sql);
        VBox.setVgrow(sql, Priority.ALWAYS);
        HBox buttons = new HBox(8, status, new javafx.scene.layout.Region(), openEditor, close);
        HBox.setHgrow(buttons.getChildren().get(1), Priority.ALWAYS);
        BorderPane root = new BorderPane(center, null, null, buttons, null);
        BorderPane.setMargin(buttons, new Insets(8, 0, 0, 0));
        root.setPadding(new Insets(12));
        stage = AnalysisStyles.window(I18n.t("join.title", SchemaLoad.scope(session, schema)), root, 760, 600);
        Fx.on(SchemaLoad.load(app, session, catalog, schema), loaded -> {
            graph = loaded.graph();
            from.getItems().setAll(graph.tables());
            to.getItems().setAll(graph.tables());
            if (start != null) {
                graph.resolve(start).ifPresent(from::setValue);
            }
            status.setText(I18n.t("map.status", graph.tables().size(), graph.links().size(), loaded.virtualLinks()));
            (start == null ? from : to).requestFocus();
        }, e -> status.setText(I18n.t("map.failed", Fx.message(e))));
    }

    /** Cerca i percorsi tra le due tabelle scelte. */
    void find() {
        paths.getItems().clear();
        sql.clear();
        TableKey a = from.getValue();
        TableKey b = to.getValue();
        if (graph == null || a == null || b == null) {
            status.setText(I18n.t("join.choose"));
            return;
        }
        if (a.equals(b)) {
            status.setText(I18n.t("join.same"));
            return;
        }
        List<List<SchemaGraph.Step>> found = graph.paths(a, b, PATHS, MAX_STEPS);
        paths.getItems().setAll(found);
        if (found.isEmpty()) {
            status.setText(I18n.t("join.notLinked", graph.label(a), graph.label(b)));
        } else {
            status.setText(I18n.t("join.found", found.size()));
            paths.getSelectionModel().selectFirst();
        }
    }

    /** Sceglie le due tabelle e cerca: per le prove. */
    void choose(TableKey a, TableKey b) {
        graph.resolve(a).ifPresent(from::setValue);
        graph.resolve(b).ifPresent(to::setValue);
        find();
    }

    /** Il testo SQL proposto, per le prove. */
    String sqlText() {
        return sql.getText();
    }

    /** Quanti percorsi sono in lista, per le prove. */
    int pathCount() {
        return paths.getItems().size();
    }

    /** Vero quando il modello è caricato. */
    boolean loaded() {
        return graph != null;
    }
}
