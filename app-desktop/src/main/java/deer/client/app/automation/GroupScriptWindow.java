package deer.client.app.automation;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.help.Help;
import deer.client.app.help.HelpTopic;
import deer.client.app.shell.FileDialogs;
import deer.client.app.tools.SavedTasks;
import deer.client.app.ui.A11y;
import deer.client.connections.ConnectionGroups;
import deer.client.connections.ConnectionGroups.Group;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.GroupRun;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * Uno script, anche con modifiche, su un gruppo di connessioni o di schemi.
 * Prima si vede il piano e si conferma; poi ogni destinazione ha il suo esito
 * e il suo registro, e si può ripartire da quelle non riuscite.
 */
public final class GroupScriptWindow {
    /** Una connessione, con lo schema se chiesto. */
    private static final class Target {
        private final ConnectionProfile profile;
        private final String schema;
        private final StringBuffer log = new StringBuffer();
        private GroupRun.State state = GroupRun.State.PENDING;

        private Target(ConnectionProfile profile, String schema) {
            this.profile = profile;
            this.schema = schema;
        }

        private String name() {
            return schema.isEmpty() ? profile.name() : profile.name() + " · " + schema;
        }
    }

    private final AppContext app;
    private final ComboBox<Group> group = new ComboBox<>();
    private final ListView<ConnectionProfile> connections = new ListView<>();
    private final TextArea script = new TextArea();
    private final TextField schemas = new TextField();
    private final Spinner<Integer> parallel = new Spinner<>(1, 16, 1);
    private final ComboBox<GroupRun.OnError> onError = new ComboBox<>();
    private final CheckBox tryOne = new CheckBox(I18n.t("groupScript.tryOne"));
    private final Button run = new Button(I18n.t("groupScript.run"));
    private final Button retry = new Button(I18n.t("groupScript.retry"));
    private final Button stop = new Button(I18n.t("groupScript.stop"));
    private final TableView<Target> table = new TableView<>();
    private final TextArea log = new TextArea();
    private final Label status = new Label();
    /** Lo script e la regola dell'ultima esecuzione: «Riprova» ripete quelli. */
    private String lastScript = "";
    private volatile boolean stopped;
    private boolean busy;

    private GroupScriptWindow(AppContext app) {
        this.app = app;
    }

    public static Stage show(AppContext app) {
        GroupScriptWindow w = new GroupScriptWindow(app);
        Stage stage = new Stage();
        BorderPane root = w.build();
        root.getStyleClass().add("tool-window");
        Scene scene = new Scene(root, 1000, 720);
        if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("groupScript.title"));
        // Chiusa la finestra non parte niente di nuovo; ciò che è in corso finisce.
        stage.setOnHidden(e -> w.stopped = true);
        stage.show();
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return new ConnectionGroups(app.platform().directories().config()).all();
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }), all -> w.group.getItems().setAll(all), e -> Fx.error(I18n.t("groupScript.title"), e));
        return stage;
    }

    private BorderPane build() {
        group.setPromptText(I18n.t("groupScript.group"));
        group.setConverter(converter(Group::name));
        A11y.name(group, I18n.t("groupScript.group"));
        connections.getItems().setAll(app.sqlConnections());
        connections.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        connections.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(ConnectionProfile p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null : p.name() + " · " + p.environment().name());
            }
        });
        connections.setPrefHeight(130);
        A11y.name(connections, I18n.t("groupScript.connections"));
        group.valueProperty().addListener((o, a, g) -> {
            if (g != null) {
                // L'ordine è quello del gruppo.
                List<ConnectionProfile> all = app.sqlConnections();
                List<ConnectionProfile> first = g.members().stream()
                        .flatMap(id -> all.stream().filter(p -> p.id().equals(id))).toList();
                List<ConnectionProfile> items = new ArrayList<>(first);
                all.stream().filter(p -> !g.members().contains(p.id())).forEach(items::add);
                connections.getSelectionModel().clearSelection();
                connections.getItems().setAll(items);
                for (int i = 0; i < first.size(); i++) {
                    connections.getSelectionModel().select(i);
                }
            }
        });

        script.setPromptText(I18n.t("groupScript.script"));
        script.getStyleClass().add("feature-code");
        A11y.name(script, I18n.t("groupScript.script"));
        Button open = new Button(I18n.t("groupScript.open"));
        open.setOnAction(e -> openFile());
        schemas.setPromptText(I18n.t("groupScript.schemasHint"));
        schemas.setPrefColumnCount(22);
        parallel.setPrefWidth(80);
        onError.getItems().setAll(GroupRun.OnError.values());
        onError.setValue(GroupRun.OnError.STOP);
        onError.setConverter(converter(r -> {
            String key = "groupScript.onError." + r.name();
            return I18n.t(key);
        }));
        tryOne.setSelected(true);
        run.setOnAction(e -> prepare());
        retry.setOnAction(e -> retry());
        stop.setOnAction(e -> stopped = true);
        FlowPane options = new FlowPane(8, 8, open, label("groupScript.schemas", schemas), schemas,
                label("groupScript.parallel", parallel), parallel, label("groupScript.onError", onError), onError,
                tryOne, run, retry, stop, Help.button(HelpTopic.MULTI_RUN));

        column("groupScript.column.target", Target::name, 320);
        column("groupScript.column.environment", t -> t.profile.environment().name(), 100);
        column("groupScript.column.state", t -> {
            String key = "groupScript.state." + t.state.name();
            return I18n.t(key);
        }, 160);
        A11y.name(table, I18n.t("groupScript.results"));
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> showLog());
        log.setEditable(false);
        A11y.name(log, I18n.t("groupScript.log"));
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");

        VBox top = new VBox(8, group, connections, script, options);
        VBox.setVgrow(script, Priority.ALWAYS);
        SplitPane results = new SplitPane(table, log);
        SplitPane main = new SplitPane(top, results);
        main.setOrientation(Orientation.VERTICAL);
        main.setDividerPositions(0.6);
        BorderPane root = new BorderPane(main);
        root.setBottom(status);
        root.setPadding(new Insets(8));
        refresh();
        return root;
    }

    private static Label label(String key, javafx.scene.Node field) {
        Label l = new Label(I18n.t(key));
        A11y.labelled(l, field);
        return l;
    }

    private static <T> StringConverter<T> converter(Function<T, String> text) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? "" : text.apply(value);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }

    private void column(String key, Function<Target, String> value, double width) {
        TableColumn<Target, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        c.setPrefWidth(width);
        table.getColumns().add(c);
    }

    private void openFile() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("SQL", "*.sql"));
        File file = FileDialogs.open(FileDialogs.Kind.SCRIPT, chooser, script.getScene().getWindow());
        if (file != null) {
            Fx.on(CompletableFuture.supplyAsync(() -> {
                try {
                    return Files.readString(file.toPath());
                } catch (IOException e) {
                    throw new CompletionException(e);
                }
            }), script::setText, e -> Fx.error(I18n.t("groupScript.title"), e));
        }
    }

    private SqlFlavor flavor(ConnectionProfile p) {
        return app.plugins().byId(p.driverId()).map(DatabasePlugin::flavor).orElse(SqlFlavor.STANDARD);
    }

    /** Il piano: destinazioni, istruzioni, chi modifica e chi rifiuterà. Nulla parte senza conferma. */
    private void prepare() {
        String text = script.getText();
        List<ConnectionProfile> chosen = connections.getItems().stream()
                .filter(connections.getSelectionModel().getSelectedItems()::contains).toList();
        if (chosen.isEmpty() || text.isBlank()) {
            status.setText(I18n.t("groupScript.nothing"));
            return;
        }
        List<String> names = Arrays.stream(schemas.getText().split(",")).map(String::strip)
                .filter(s -> !s.isEmpty()).toList();
        List<Target> targets = new ArrayList<>();
        for (ConnectionProfile p : chosen) {
            for (String schema : names.isEmpty() ? List.of("") : names) {
                targets.add(new Target(p, schema));
            }
        }
        if (!confirm(targets, text)) {
            return;
        }
        lastScript = text;
        table.getItems().setAll(targets);
        start(targets);
    }

    private void retry() {
        List<Target> again = table.getItems().stream()
                .filter(t -> t.state == GroupRun.State.FAILED || t.state == GroupRun.State.SKIPPED).toList();
        if (!again.isEmpty() && confirm(again, lastScript)) {
            again.forEach(t -> t.state = GroupRun.State.PENDING);
            start(again);
        }
    }

    private boolean confirm(List<Target> targets, String text) {
        StringBuilder plan = new StringBuilder();
        for (Target t : targets) {
            SqlFlavor flavor = flavor(t.profile);
            List<String> statements = new SqlScriptSplitter(flavor).split(text).stream().map(SqlStatement::text)
                    .filter(s -> !s.isBlank()).toList();
            long modifying = statements.stream().filter(s -> SqlClassifier.classify(s, flavor).modifies()).count();
            plan.append(I18n.t("groupScript.plan.line", t.name(), t.profile.environment().name(),
                    statements.size(), modifying));
            Optional<String> refusal = WriteGuard.refusal(t.profile, statements, flavor, true);
            refusal.ifPresent(r -> plan.append(" — ").append(r));
            plan.append('\n');
        }
        if (!Fx.confirm(I18n.t("groupScript.plan.title"), I18n.t("groupScript.plan.text", targets.size(), plan))) {
            return false;
        }
        String production = String.join(", ", targets.stream().filter(t -> t.profile.environment() == Environment.PROD)
                .map(Target::name).toList());
        return production.isEmpty()
                || Fx.confirm(I18n.t("groupScript.prod.title"), I18n.t("groupScript.prod.text", production));
    }

    private void start(List<Target> targets) {
        busy = true;
        stopped = false;
        refresh();
        String text = lastScript;
        int limit = parallel.getValue();
        GroupRun.OnError rule = onError.getValue();
        boolean first = tryOne.isSelected();
        int fetch = app.settings().fetchSize();
        int page = app.settings().pageSize();
        Thread.ofVirtual().name("script-su-gruppo").start(() -> {
            try {
                GroupRun.run(targets, limit, rule, first, t -> execute(t, text, fetch, page), () -> stopped,
                        this::ask, (t, state) -> Fx.later(() -> {
                            t.state = state;
                            table.refresh();
                        }));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                Fx.later(this::finished);
            }
        });
    }

    private boolean ask(Target failed) {
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        Fx.later(() -> answer.complete(!stopped
                && Fx.confirm(I18n.t("groupScript.title"), I18n.t("groupScript.ask", failed.name()))));
        return answer.join();
    }

    /** Lo script su una destinazione, con una connessione sua; le protezioni sono quelle delle attività. */
    private boolean execute(Target t, String text, int fetch, int page) {
        if (t.log.length() > 0) {
            t.log.append("— ").append(I18n.t("groupScript.again")).append(" —\n");
        }
        java.util.function.Consumer<String> out = line -> {
            t.log.append(line).append('\n');
            Fx.later(this::showLog);
        };
        try (TaskSessions sessions = new TaskSessions(app.sessions())) {
            TaskEngine.SessionOpener opener = p -> {
                DatabaseSession s = sessions.open(p);
                if (!t.schema.isEmpty()) {
                    String sql = app.plugins().byId(p.driverId()).flatMap(plugin -> plugin.setSchemaSql(t.schema))
                            .orElseThrow(() -> new IOException(I18n.t("groupScript.noSchema", p.name())));
                    s.execute(sql, new ExecutionOptions(fetch, page, true)).join();
                }
                return s;
            };
            TaskEngine.ScriptResult result = new TaskEngine(app.connections()::byId, opener,
                    new SavedTasks(app.platform().directories().config()), fetch, page, true)
                    .withFlavors(this::flavor).runScript(t.profile, text, null, out);
            if (result.failed() > 0) {
                fate(result.changes(), out);
            }
            return result.failed() == 0;
        } catch (TaskEngine.CommitFailedException e) {
            out.accept(Fx.message(e));
            fate(e.changes(), out);
            return false;
        } catch (Exception e) {
            out.accept(Fx.message(e));
            return false;
        }
    }

    private static void fate(ScriptChanges.State changes, java.util.function.Consumer<String> out) {
        if (changes != ScriptChanges.State.NONE) {
            String key = "groupScript.changes." + changes.name();
            out.accept(I18n.t(key));
        }
    }

    private void finished() {
        busy = false;
        long ok = table.getItems().stream().filter(t -> t.state == GroupRun.State.OK).count();
        long failed = table.getItems().stream().filter(t -> t.state == GroupRun.State.FAILED).count();
        long skipped = table.getItems().stream().filter(t -> t.state == GroupRun.State.SKIPPED).count();
        status.setText(I18n.t("groupScript.summary", ok, failed, skipped));
        table.refresh();
        showLog();
        refresh();
    }

    private void showLog() {
        Target t = table.getSelectionModel().getSelectedItem();
        String text = t == null ? "" : t.log.toString();
        if (!text.equals(log.getText())) {
            log.setText(text);
        }
    }

    private void refresh() {
        run.setDisable(busy);
        stop.setDisable(!busy);
        retry.setDisable(busy || table.getItems().stream()
                .noneMatch(t -> t.state == GroupRun.State.FAILED || t.state == GroupRun.State.SKIPPED));
    }
}
