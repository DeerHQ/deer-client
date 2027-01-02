package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.admin.AdminRunDialog;
import deer.client.app.FxPeriodic;
import deer.client.app.ui.A11y;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.SessionTrace;
import deer.client.db.TraceReport;
import deer.client.engine.DatabaseSession;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/** La traccia di una sessione: accensione con scadenza, lettura del file e istruzioni man mano. */
public final class SessionTraceWindow {
    /** Oltre, il file si apre da una copia sul computer. */
    private static final int MAX_LINES = 500_000;

    private final AppContext app;
    private final DatabaseSession session;
    private final SessionTrace api;
    private final String id;
    private final TableView<TraceReport.Statement> table = new TableView<>();
    private final TextArea detail = new TextArea();
    private final TextArea followed = new TextArea();
    private final Label status = new Label();
    private final Set<String> seen = new LinkedHashSet<>();
    private Stage stage;

    private SessionTraceWindow(AppContext app, DatabaseSession session, SessionTrace api, String id) {
        this.app = app;
        this.session = session;
        this.api = api;
        this.id = id;
    }

    public static void show(AppContext app, ConnectionProfile profile, SessionTrace api, String id) {
        String title = I18n.t("sesstrace.title", id);
        Fx.on(app.sessions().connect(profile), s -> new SessionTraceWindow(app, s, api, id).open(title),
                e -> Fx.error(title, e));
    }

    private void open(String title) {
        A11y.name(table, I18n.t("sesstrace.statements"));
        A11y.name(detail, I18n.t("sesstrace.detail"));
        A11y.name(followed, I18n.t("sesstrace.follow"));
        column("sesstrace.col.text", s -> s.text.replace('\n', ' '), 360);
        column("sesstrace.col.executions", s -> s.executions, 90);
        column("sesstrace.col.elapsed", s -> s.elapsed / 1000, 90);
        column("sesstrace.col.cpu", s -> s.cpu / 1000, 90);
        column("sesstrace.col.waited", s -> s.waited / 1000, 90);
        column("sesstrace.col.buffers", s -> s.buffers, 90);
        column("sesstrace.col.disk", s -> s.disk, 90);
        column("sesstrace.col.rows", s -> s.rows, 80);
        detail.setEditable(false);
        detail.getStyleClass().add("mono");
        followed.setEditable(false);
        followed.getStyleClass().add("mono");
        table.getSelectionModel().selectedItemProperty().addListener((o, a, s) -> detail.setText(s == null ? ""
                : s.text + "\n\n" + s.plan() + "\n\n" + String.join("\n", s.waits.entrySet().stream()
                        .map(w -> w.getKey() + "  " + w.getValue() / 1000 + " ms").toList())));

        TextField minutes = A11y.name(new TextField("10"), I18n.t("sesstrace.minutes"));
        minutes.setPrefColumnCount(4);
        CheckBox waits = new CheckBox(I18n.t("sesstrace.waits"));
        waits.setSelected(true);
        CheckBox binds = new CheckBox(I18n.t("sesstrace.binds"));
        FlowPane bar = new FlowPane(8, 6);
        if (!session.profile().readOnly()) {
            bar.getChildren().addAll(new Label(I18n.t("sesstrace.minutes")), minutes, waits, binds,
                    button("sesstrace.start", () -> start(minutes.getText().strip(), waits.isSelected(),
                            binds.isSelected())),
                    button("sesstrace.stop", () -> Fx.on(TraceRecordings.stop(app, session, api, id),
                            done -> status.setText(I18n.t("sesstrace.stopped")),
                            e -> status.setText(I18n.t("features.sessions.limited", api.permissions(),
                                    Fx.message(e))))));
        }
        ToggleButton follow = new ToggleButton(I18n.t("sesstrace.follow"));
        FxPeriodic timer = new FxPeriodic(java.time.Duration.ofSeconds(1), this::follow);
        follow.selectedProperty().addListener((o, a, on) -> {
            if (on) {
                status.setText(I18n.t("sesstrace.follow.partial"));
                timer.play();
            } else {
                timer.stop();
            }
        });
        bar.getChildren().addAll(button("sesstrace.read", this::readServer), button("sesstrace.openFile", this::openFile),
                follow);

        SplitPane report = new SplitPane(table, detail);
        report.setOrientation(Orientation.VERTICAL);
        TabPane tabs = new TabPane(new Tab(I18n.t("sesstrace.statements"), report),
                new Tab(I18n.t("sesstrace.follow"), followed));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        Label privacy = new Label(I18n.t("sesstrace.privacy"));
        privacy.setWrapText(true);
        privacy.getStyleClass().add("muted");
        status.setWrapText(true);
        VBox root = new VBox(8, bar, privacy, tabs, status);
        root.setPadding(new Insets(10));
        stage = ToolWindow.open(title, root, 1000, 640);
        stage.setOnHidden(e -> timer.stop());
    }

    private void column(String key, Function<TraceReport.Statement, Object> value, double width) {
        TableColumn<TraceReport.Statement, Object> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        table.getColumns().add(c);
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private void start(String minutes, boolean waits, boolean binds) {
        if (!minutes.matches("[1-9]\\d{0,2}")) {
            status.setText(I18n.t("sesstrace.minutes"));
            return;
        }
        int n = Integer.parseInt(minutes);
        AdminRunDialog.show(app, session.profile(), new AdminRunDialog.Request(I18n.t("sesstrace.start"),
                I18n.t("sesstrace.risk", n), null, () -> api.start(id, waits, binds), List.of()), sql -> { },
                () -> TraceRecordings.started(app, session, api, id, n));
    }

    private void readServer() {
        CompletableFuture<List<String>> f;
        try {
            f = session.metadata().read(c -> {
                List<String> names = lines(c, api.fileSql(id));
                return names.isEmpty() || names.getFirst() == null ? List.of()
                        : lines(c, api.contentSql(names.getFirst()));
            });
        } catch (DatabaseException e) {
            status.setText(Fx.message(e));
            return;
        }
        load(f.thenApplyAsync(TraceReport::of, app.background()));
    }

    private void openFile() {
        FileChooser chooser = new FileChooser();
        var file = FileDialogs.open(FileDialogs.Kind.SCRIPT, chooser, stage);
        if (file != null) {
            Path path = file.toPath();
            load(CompletableFuture.supplyAsync(() -> {
                try (var read = Files.lines(path, StandardCharsets.ISO_8859_1)) {
                    return TraceReport.of(read::iterator);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, app.background()));
        }
    }

    private void load(CompletableFuture<TraceReport> report) {
        Fx.on(report, r -> {
            table.getItems().setAll(r.statements());
            status.setText(I18n.t("sesstrace.loaded", r.statements().size()));
        }, e -> status.setText(I18n.t("features.sessions.limited", api.permissions(), Fx.message(e))));
    }

    private static List<String> lines(Connection c, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = c.createStatement()) {
            st.setFetchSize(2000);
            try (ResultSet rs = st.executeQuery(sql)) {
                while (rs.next() && out.size() < MAX_LINES) {
                    String line = rs.getString(1);
                    // La vista dà le righe con il ritorno a capo in fondo.
                    out.add(line == null ? null : line.stripTrailing());
                }
            }
        }
        return out;
    }

    private void follow() {
        try {
            Fx.on(session.metadata().query(api.followSql(id), 10), rows -> rows.rows().forEach(r -> {
                if (seen.add(r.get(1))) {
                    followed.appendText(r.get(0) + "  " + r.get(2) + "\n");
                }
            }), e -> status.setText(I18n.t("features.sessions.limited", api.permissions(), Fx.message(e))));
        } catch (DatabaseException e) {
            status.setText(Fx.message(e));
        }
    }
}
