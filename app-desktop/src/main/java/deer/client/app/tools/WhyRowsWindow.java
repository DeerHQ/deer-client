package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.Fx;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import deer.client.engine.InstanceQuery;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.why.FunnelRun;
import deer.client.sqltools.why.RowFunnel;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * «Perché queste righe?»: l'imbuto dei passi di una SELECT. Si vede l'SQL di ogni conteggio prima di partire;
 * i conteggi girano sulla connessione laterale in sola lettura, con un limite di tempo e un pulsante per fermarsi.
 */
public final class WhyRowsWindow {
    private static final int SAMPLE_ROWS = 20;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final String schema;
    private final java.util.function.Consumer<String> openInEditor;
    private final ComboBox<RowFunnel.Query> queries = new ComboBox<>();
    private final TableView<Integer> table = new TableView<>();
    private final TextArea details = new TextArea();
    private final Spinner<Integer> seconds = new Spinner<>(5, 3600, 60, 5);
    private final Button count = new Button(I18n.t("why.count"));
    private final Button stop = new Button(I18n.t("why.stop"));
    private final Button sample = new Button(I18n.t("why.sample"));
    private final Button open = new Button(I18n.t("why.openSql"));
    private final Label status = new Label();
    private final Map<Integer, FunnelRun.Result> results = new HashMap<>();
    private volatile boolean stopped;
    private volatile InstanceQuery current;
    private boolean running;
    private int generation;
    private Stage stage;

    private WhyRowsWindow(AppContext app, ConnectionProfile profile, String schema, String sql, SqlFlavor flavor,
            java.util.function.Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.schema = schema;
        this.openInEditor = openInEditor;
        queries.getItems().setAll(RowFunnel.of(sql, flavor));
    }

    /** Apre la finestra sulla query; non esegue niente finché non si preme «Conta». */
    public static WhyRowsWindow show(AppContext app, ConnectionProfile profile, String schema, String sql,
            SqlFlavor flavor, java.util.function.Consumer<String> openInEditor) {
        WhyRowsWindow w = new WhyRowsWindow(app, profile, schema, sql, flavor, openInEditor);
        w.stage = ToolWindow.open(I18n.t("why.title"), w.build(), 1000, 700);
        w.stage.setOnHidden(e -> w.stop());
        w.count.requestFocus();
        return w;
    }

    public Stage stage() {
        return stage;
    }

    /** Conta i passi della query scelta. */
    public void count() {
        RowFunnel.Query query = queries.getValue();
        if (running || query.steps().isEmpty()) {
            return;
        }
        running = true;
        stopped = false;
        int mine = ++generation;
        results.clear();
        table.refresh();
        showDetails();
        updateButtons();
        status.setText(I18n.t("why.running"));
        CompletableFuture<Void> timer = new CompletableFuture<Void>().orTimeout(seconds.getValue(), TimeUnit.SECONDS);
        timer.whenComplete((v, e) -> {
            if (e instanceof java.util.concurrent.TimeoutException) {
                Platform.runLater(() -> {
                    if (mine == generation && running) {
                        stop();
                    }
                });
            }
        });
        CompletableFuture<DatabaseSession> connection = app.sessions().connect(profile);
        Fx.on(connection, session -> Thread.ofVirtual().name("perche-righe").start(() -> {
            FunnelRun.run(query.steps(), sql -> number(read(session, sql, 1)), () -> stopped,
                    r -> Platform.runLater(() -> {
                        if (mine == generation) {
                            results.put(r.index(), r);
                            table.refresh();
                            showDetails();
                        }
                    }));
            timer.complete(null);
            Platform.runLater(() -> finished(mine, stopped ? I18n.t("why.stopped") : I18n.t("why.done")));
        }), e -> {
            timer.complete(null);
            finished(mine, Fx.message(e));
        });
    }

    public void stop() {
        stopped = true;
        InstanceQuery query = current;
        if (query != null) {
            query.cancel();
        }
    }

    public boolean busy() {
        return running;
    }

    /** Le righe contate per passo: serve alle prove. */
    public List<Long> counts() {
        return table.getItems().stream().filter(results::containsKey).map(i -> results.get(i).rows()).toList();
    }

    private void finished(int mine, String text) {
        if (mine == generation) {
            running = false;
            status.setText(text);
            updateButtons();
        }
    }

    private InstanceQuery.Rows read(DatabaseSession session, String sql, int max) throws Exception {
        String schemaSql = schema == null ? null
                : app.plugins().byId(profile.driverId()).flatMap(p -> p.setSchemaSql(schema)).orElse(null);
        InstanceQuery query = new InstanceQuery(sql, schemaSql, max);
        current = query;
        if (stopped) {
            query.cancel();
        }
        return query.run(session).get();
    }

    private static long number(InstanceQuery.Rows rows) {
        return new BigDecimal(String.valueOf(rows.rows().getFirst().getFirst())).longValue();
    }

    private void showSample() {
        RowFunnel.Step step = selected();
        FunnelRun.Result result = results.get(table.getSelectionModel().getSelectedIndex());
        if (step == null || result == null || running) {
            return;
        }
        String sql = result.verdict() == FunnelRun.Verdict.MULTIPLIES ? step.repeatedSql() : step.droppedSql();
        if (sql == null) {
            status.setText(I18n.t("why.noSample"));
            return;
        }
        running = true;
        stopped = false;
        int mine = ++generation;
        updateButtons();
        app.sessions().connect(profile).thenAccept(session -> Thread.ofVirtual().start(() -> {
            String text;
            try {
                InstanceQuery.Rows rows = read(session, sql, SAMPLE_ROWS);
                text = rows.columns().stream().map(c -> c.label()).collect(Collectors.joining("\t"))
                        + rows.rows().stream().map(r -> "\n" + r.stream().map(String::valueOf)
                                .collect(Collectors.joining("\t"))).collect(Collectors.joining());
            } catch (Exception e) {
                text = Fx.message(e);
            }
            String shown = text;
            Platform.runLater(() -> {
                if (mine == generation) {
                    details.setText(sql + "\n\n" + shown);
                    finished(mine, I18n.t("why.done"));
                }
            });
        })).exceptionally(e -> {
            Platform.runLater(() -> finished(mine, Fx.message(e)));
            return null;
        });
    }

    private RowFunnel.Step selected() {
        int i = table.getSelectionModel().getSelectedIndex();
        return i < 0 || i >= queries.getValue().steps().size() ? null : queries.getValue().steps().get(i);
    }

    /** Senza un passo scelto, l'SQL di tutti i conteggi previsti. */
    private void showDetails() {
        RowFunnel.Query query = queries.getValue();
        if (query.reason() != null) {
            String key = "why.reason." + query.reason().name();
            details.setText(I18n.t(key, query.detail()));
            return;
        }
        RowFunnel.Step step = selected();
        if (step == null) {
            details.setText(query.steps().stream().map(s -> s.countSql() + ";").collect(Collectors.joining("\n\n")));
            return;
        }
        StringBuilder text = new StringBuilder(step.countSql()).append(';');
        FunnelRun.Result result = results.get(table.getSelectionModel().getSelectedIndex());
        if (result != null && !result.error().isEmpty()) {
            text.append("\n\n").append(result.error());
        }
        if (result != null) {
            for (FunnelRun.Finding f : result.findings()) {
                String key = "why.cause." + f.cause().name();
                text.append("\n\n• ").append(I18n.t(key, f.rows()));
                if (f.sql() != null) {
                    text.append('\n').append(f.sql()).append(';');
                }
            }
        }
        details.setText(text.toString());
    }

    private void updateButtons() {
        count.setDisable(running || queries.getValue().steps().isEmpty());
        stop.setDisable(!running);
        sample.setDisable(running);
        queries.setDisable(running);
        open.setDisable(selected() == null);
    }

    private BorderPane build() {
        queries.setConverter(new StringConverter<>() {
            @Override
            public String toString(RowFunnel.Query q) {
                return q == null ? "" : q.name() == null ? I18n.t("why.mainQuery") : q.name();
            }

            @Override
            public RowFunnel.Query fromString(String s) {
                return null;
            }
        });
        TableColumn<Integer, String> step = column("why.column.step", 520, i -> {
            RowFunnel.Step s = queries.getValue().steps().get(i);
            String key = "why.kind." + s.kind().name();
            return I18n.t(key) + ": " + s.label().replaceAll("\\s+", " ");
        });
        TableColumn<Integer, String> rows = column("why.column.rows", 120, i -> {
            FunnelRun.Result r = results.get(i);
            return r == null || r.rows() < 0 ? "" : String.valueOf(r.rows());
        });
        TableColumn<Integer, String> verdict = column("why.column.verdict", 220, i -> {
            FunnelRun.Result r = results.get(i);
            if (r == null || r.verdict() == FunnelRun.Verdict.SAME) {
                return "";
            }
            String key = "why.verdict." + r.verdict().name();
            return I18n.t(key);
        });
        table.getColumns().add(step);
        table.getColumns().add(rows);
        table.getColumns().add(verdict);
        table.setRowFactory(t -> new TableRow<>() {
            @Override
            protected void updateItem(Integer item, boolean empty) {
                super.updateItem(item, empty);
                FunnelRun.Result r = empty || item == null ? null : results.get(item);
                // In grassetto il passo che azzera e quelli che moltiplicano; il testo lo dice comunque.
                setStyle(r != null && (r.verdict() == FunnelRun.Verdict.ZEROES
                        || r.verdict() == FunnelRun.Verdict.MULTIPLIES) ? "-fx-font-weight: bold;" : "");
            }
        });
        A11y.name(table, I18n.t("why.title"));
        A11y.name(details, I18n.t("why.details"));
        A11y.name(queries, I18n.t("why.query"));
        A11y.name(seconds, I18n.t("why.seconds"));
        details.setEditable(false);
        details.getStyleClass().add("mono");
        queries.valueProperty().addListener((o, a, q) -> {
            generation++;
            results.clear();
            table.setItems(FXCollections.observableArrayList(
                    java.util.stream.IntStream.range(0, q.steps().size()).boxed().toList()));
            showDetails();
            updateButtons();
        });
        table.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> {
            showDetails();
            updateButtons();
        });
        count.setOnAction(e -> count());
        stop.setOnAction(e -> stop());
        sample.setOnAction(e -> showSample());
        open.setOnAction(e -> openInEditor.accept(selected().countSql() + ";"));
        queries.getSelectionModel().selectFirst();
        Label note = new Label(I18n.t("why.note"));
        note.setWrapText(true);
        VBox top = new VBox(8, new HBox(8, queries, new Label(I18n.t("why.seconds")), seconds, count, stop, sample,
                open), note);
        top.setPadding(new Insets(8));
        SplitPane split = new SplitPane(table, details);
        split.setOrientation(Orientation.VERTICAL);
        BorderPane root = new BorderPane(split);
        root.setTop(top);
        status.setPadding(new Insets(4, 8, 4, 8));
        root.setBottom(status);
        return root;
    }

    private static TableColumn<Integer, String> column(String key, double width,
            java.util.function.IntFunction<String> value) {
        TableColumn<Integer, String> c = new TableColumn<>(I18n.t(key));
        c.setPrefWidth(width);
        c.setSortable(false);
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        return c;
    }
}
