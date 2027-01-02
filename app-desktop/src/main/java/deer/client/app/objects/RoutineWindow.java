package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.debug.DebugLauncher;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.transfer.ExportTask;
import deer.client.app.ui.A11y;
import deer.client.app.editor.ResultsView;
import deer.client.core.ConnectionProfile;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaNode;
import deer.client.db.Routines;
import deer.client.db.ServerMessage;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RoutineRunner;
import deer.client.sql.StatementKind;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/** «Esegui…»: il modulo di una procedura o funzione, con la chiamata in vista e tutti i risultati. */
public final class RoutineWindow {
    private static final String MASK = "***";

    /** I controlli di un parametro. */
    private record Row(ComboBox<Routines.Choice> choice, TextField plain, PasswordField hidden, CheckBox secret) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final MetaNode node;
    private final Routines routines;
    private final BiConsumer<ConnectionProfile, String> openSql;
    private final RoutineCases cases;
    private final Stage stage = new Stage();
    private final ComboBox<Routines.Routine> versions = new ComboBox<>();
    private final ComboBox<String> saved = new ComboBox<>();
    private final GridPane form = new GridPane();
    private final TextArea preview = new TextArea();
    private final TabPane results = new TabPane();
    private final Label status = new Label();
    private final Button run = new Button(I18n.t("routine.run"));
    private final Button trial = new Button(I18n.t("routine.trial"));
    private final Button editor = new Button(I18n.t("routine.openEditor"));
    private final Button cancel = new Button(I18n.t("routine.cancel"));
    private final Button debug = new Button(I18n.t("debug.start"));
    private final List<Row> rows = new ArrayList<>();
    private Map<String, List<Routines.Argument>> savedCases = Map.of();
    private DatabaseSession session;
    private boolean closed;

    private RoutineWindow(AppContext app, ConnectionProfile profile, MetaNode node, Routines routines,
            BiConsumer<ConnectionProfile, String> openSql) {
        this.app = app;
        this.profile = profile;
        this.node = node;
        this.routines = routines;
        this.openSql = openSql;
        this.cases = new RoutineCases(app.platform().directories().data().resolve("routine-cases.json"));
    }

    /** Apre il modulo, se il motore della connessione ha routine eseguibili. */
    public static void show(AppContext app, ConnectionProfile profile, MetaNode node,
            BiConsumer<ConnectionProfile, String> openSql, javafx.stage.Window owner) {
        app.plugins().byId(profile.driverId()).flatMap(p -> p.routines()).ifPresent(r -> {
            RoutineWindow w = new RoutineWindow(app, profile, node, r, openSql);
            w.open(owner);
        });
    }

    private void open(javafx.stage.Window owner) {
        A11y.name(versions, I18n.t("routine.version"));
        A11y.name(saved, I18n.t("routine.case"));
        A11y.name(preview, I18n.t("routine.preview"));
        versions.setMaxWidth(Double.MAX_VALUE);
        versions.setConverter(new StringConverter<>() {
            @Override
            public String toString(Routines.Routine r) {
                return r == null ? "" : r.signature();
            }

            @Override
            public Routines.Routine fromString(String s) {
                return null;
            }
        });
        versions.valueProperty().addListener((o, a, b) -> choose(b));
        saved.setEditable(true);
        saved.setPromptText(I18n.t("routine.case"));
        saved.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> apply(savedCases.get(b)));
        Button save = new Button(I18n.t("routine.saveCase"));
        save.setOnAction(e -> saveCase(caseName()));
        Button delete = new Button(I18n.t("routine.deleteCase"));
        delete.setOnAction(e -> deleteCase(caseName()));
        form.setHgap(8);
        form.setVgap(6);
        preview.setEditable(false);
        preview.setPrefRowCount(6);
        run.setOnAction(e -> confirmAndRun(false));
        trial.setOnAction(e -> confirmAndRun(true));
        editor.setOnAction(e -> {
            Routines.Routine r = versions.getValue();
            if (r != null) {
                openSql.accept(profile, routines.call(r, arguments(true)).script());
            }
        });
        cancel.setOnAction(e -> {
            if (session != null) {
                session.cancel();
            }
        });
        var plugin = app.plugins().byId(profile.driverId()).filter(p -> p.debugger().isPresent());
        debug.setVisible(plugin.isPresent() && !DebugLauncher.forbidden(profile));
        debug.setManaged(debug.isVisible());
        debug.setOnAction(e -> {
            Routines.Routine r = versions.getValue();
            if (r != null) {
                // Il «/» finale serve agli script, non a JDBC.
                DebugLauncher.launch(app, stage, profile, plugin.orElseThrow(), node, new DebugLauncher.Prepared(
                        routines.call(r, arguments(false)).script().replaceFirst("\\n/\\s*$", ""),
                        routines.call(r, arguments(true)).script().replaceFirst("\\n/\\s*$", ""), r.name()));
            }
        });
        busy(true);
        ScrollPane fields = new ScrollPane(form);
        fields.setFitToWidth(true);
        fields.setPrefHeight(200);
        VBox box = new VBox(8, versions, new HBox(8, saved, save, delete), fields,
                new Label(I18n.t("routine.preview")), preview, new HBox(8, run, trial, debug, editor, cancel), status,
                results);
        VBox.setVgrow(results, Priority.ALWAYS);
        box.setStyle("-fx-padding: 12;");
        Scene scene = new Scene(box, 820, 760);
        if (owner != null && owner.getScene() != null) {
            scene.getStylesheets().addAll(owner.getScene().getStylesheets());
            stage.initOwner(owner);
        }
        stage.setTitle(I18n.t("routine.title", node.name(), profile.name()));
        stage.setScene(scene);
        HelpContext.tag(stage, HelpTopic.ROUTINE);
        stage.setOnHidden(e -> close());
        stage.show();
        connect();
    }

    private void connect() {
        status.setText(I18n.t("routine.loading"));
        Fx.on(app.sessions().connectTask(profile).thenCompose(s -> {
            session = s;
            return RoutineRunner.describe(s, node);
        }), list -> {
            if (closed) {
                close();
                return;
            }
            versions.getItems().setAll(list);
            status.setText(list.isEmpty() ? I18n.t("routine.none") : "");
            if (!list.isEmpty()) {
                versions.getSelectionModel().selectFirst();
            }
        }, error -> status.setText(Fx.message(error)));
    }

    private void close() {
        closed = true;
        if (session != null) {
            DatabaseSession s = session;
            session = null;
            s.cancel();
            app.sessions().releaseTask(s);
        }
    }

    private void busy(boolean busy) {
        Routines.Routine r = versions.getValue();
        boolean off = busy || r == null || routines.unsupportedType(r).isPresent();
        run.setDisable(off || profile.readOnly());
        trial.setDisable(off || profile.readOnly());
        editor.setDisable(r == null);
        debug.setDisable(off || profile.readOnly());
        cancel.setDisable(!busy);
        versions.setDisable(busy);
    }

    private void choose(Routines.Routine r) {
        form.getChildren().clear();
        rows.clear();
        results.getTabs().clear();
        saved.getItems().clear();
        saved.getEditor().clear();
        if (r == null) {
            return;
        }
        int line = 0;
        for (Routines.Parameter p : r.parameters()) {
            String name = p.name().isEmpty() ? "#" + (line + 1) : p.name();
            ComboBox<Routines.Choice> choice = new ComboBox<>();
            choice.getItems().setAll(Routines.Choice.VALUE, Routines.Choice.NULL, Routines.Choice.EMPTY);
            if (p.hasDefault()) {
                choice.getItems().add(Routines.Choice.DEFAULT);
            }
            choice.setConverter(new StringConverter<>() {
                @Override
                public String toString(Routines.Choice c) {
                    String key = c == null ? "routine.choice.VALUE" : "routine.choice." + c.name();
                    return I18n.t(key);
                }

                @Override
                public Routines.Choice fromString(String s) {
                    return Routines.Choice.VALUE;
                }
            });
            choice.setValue(p.hasDefault() ? Routines.Choice.DEFAULT : Routines.Choice.VALUE);
            TextField plain = new TextField();
            PasswordField hidden = new PasswordField();
            hidden.textProperty().bindBidirectional(plain.textProperty());
            CheckBox secret = new CheckBox(I18n.t("routine.secret"));
            plain.visibleProperty().bind(secret.selectedProperty().not());
            hidden.visibleProperty().bind(secret.selectedProperty());
            plain.disableProperty().bind(choice.valueProperty().isNotEqualTo(Routines.Choice.VALUE));
            hidden.disableProperty().bind(plain.disableProperty());
            A11y.name(choice, name);
            A11y.name(plain, name);
            A11y.name(hidden, name);
            choice.valueProperty().addListener((o, a, b) -> refresh());
            plain.textProperty().addListener((o, a, b) -> refresh());
            secret.selectedProperty().addListener((o, a, b) -> refresh());
            javafx.scene.layout.StackPane value = new javafx.scene.layout.StackPane(plain, hidden);
            GridPane.setHgrow(value, Priority.ALWAYS);
            Label description = new Label(p.direction() + " " + p.type()
                    + (p.defaultText() == null ? "" : " = " + p.defaultText()));
            form.addRow(line++, new Label(name), description);
            if (p.direction() != Routines.Direction.OUT) {
                form.add(choice, 2, line - 1);
                form.add(value, 3, line - 1);
                form.add(secret, 4, line - 1);
            }
            rows.add(new Row(choice, plain, hidden, secret));
        }
        status.setText(routines.unsupportedType(r).map(t -> I18n.t("routine.unsupported", t))
                .orElse(profile.readOnly() ? I18n.t("routine.readOnly") : ""));
        refresh();
        busy(false);
        loadCases();
    }

    /** I valori del modulo; {@code masked} nasconde quelli riservati, per ciò che si mostra. */
    private List<Routines.Argument> arguments(boolean masked) {
        return rows.stream().map(r -> {
            boolean secret = r.secret().isSelected();
            String text = masked && secret ? MASK : r.plain().getText();
            return new Routines.Argument(r.choice().getValue(), text, secret);
        }).toList();
    }

    private void refresh() {
        Routines.Routine r = versions.getValue();
        if (r == null || rows.size() != r.parameters().size()) {
            return;
        }
        try {
            preview.setText(routines.call(r, arguments(true)).script());
        } catch (IllegalArgumentException e) {
            preview.setText(Fx.message(e));
        }
    }

    private void apply(List<Routines.Argument> values) {
        if (values == null || values.size() != rows.size()) {
            return;
        }
        for (int i = 0; i < values.size(); i++) {
            Routines.Argument a = values.get(i);
            Row row = rows.get(i);
            row.secret().setSelected(a.secret());
            row.choice().setValue(a.choice());
            row.plain().setText(a.text());
        }
    }

    private String key() {
        Routines.Routine r = versions.getValue();
        return String.join("|", profile.id(), String.valueOf(r.catalog()), String.valueOf(r.schema()), r.signature());
    }

    private String caseName() {
        return saved.getEditor().getText().strip();
    }

    private <T> CompletableFuture<T> disk(Callable<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return work.call();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }, app.background());
    }

    private void loadCases() {
        Routines.Routine r = versions.getValue();
        String key = key();
        Fx.on(disk(() -> cases.read(key)), found -> {
            if (versions.getValue() != r) {
                return;
            }
            savedCases = found;
            apply(found.get(RoutineCases.LAST));
            saved.getItems().setAll(found.keySet().stream().filter(n -> !n.equals(RoutineCases.LAST)).toList());
        }, error -> status.setText(Fx.message(error)));
    }

    private void saveCase(String name) {
        if (versions.getValue() == null || name.isEmpty()) {
            return;
        }
        String key = key();
        List<Routines.Argument> values = arguments(false);
        Fx.on(disk(() -> {
            cases.save(key, name, values);
            return cases.read(key);
        }), found -> {
            savedCases = found;
            if (!saved.getItems().contains(name)) {
                saved.getItems().add(name);
            }
        }, error -> status.setText(Fx.message(error)));
    }

    private void deleteCase(String name) {
        if (versions.getValue() == null || name.isEmpty()) {
            return;
        }
        String key = key();
        Fx.on(disk(() -> {
            cases.delete(key, name);
            return cases.read(key);
        }), found -> {
            savedCases = found;
            saved.getItems().remove(name);
            saved.getEditor().clear();
        }, error -> status.setText(Fx.message(error)));
    }

    private void confirmAndRun(boolean dry) {
        Routines.Routine r = versions.getValue();
        if (r == null || session == null) {
            return;
        }
        String question = I18n.t(dry ? "routine.confirmTrial" : "routine.confirm");
        if (!Fx.confirm(I18n.t("editor.confirm.title"), question + "\n\n" + preview.getText())) {
            return;
        }
        execute(routines.call(r, arguments(false)), ExecutionOptions.DEFAULT, dry);
        String key = key();
        List<Routines.Argument> values = arguments(false);
        disk(() -> {
            cases.save(key, RoutineCases.LAST, values);
            return null;
        });
    }

    private void execute(Routines.Call call, ExecutionOptions options, boolean dry) {
        busy(true);
        results.getTabs().clear();
        status.setText(I18n.t("routine.running"));
        Fx.on(RoutineRunner.run(session, call, options, dry), outcome -> {
            busy(false);
            status.setText(I18n.t(dry ? "routine.trialDone" : "routine.done"));
            show(outcome);
        }, error -> {
            busy(false);
            if (Fx.unwrap(error) instanceof ConfirmationRequiredException c && !options.confirmed()) {
                status.setText("");
                if (Fx.confirm(I18n.t("editor.confirm.title"), Fx.message(c))) {
                    execute(call, options.confirm(), dry);
                }
                return;
            }
            status.setText(Fx.message(error));
        });
    }

    private void show(RoutineRunner.Outcome outcome) {
        int number = 0;
        for (RoutineRunner.Table table : outcome.tables()) {
            ResultsView view = new ResultsView();
            view.setMaskingProfile(() -> profile);
            view.setFileWork(app.fileWork());
            app.plugins().byId(profile.driverId()).ifPresent(view::setDialect);
            view.setExportLoaded(f -> ExportTask.exportLoaded(app, view, f));
            if (table.truncated()) {
                view.showSnapshot(table.columns(), table.rows(), I18n.t("routine.truncated", RoutineRunner.MAX_ROWS));
            } else {
                view.show(new ExecutionResult.Rows(node.name(), StatementKind.QUERY, Duration.ZERO, List.of(),
                        table.columns(), table.rows(), false), () -> { });
            }
            String title = table.values() ? I18n.t("routine.values") : I18n.t("routine.result", ++number);
            tab(title, view);
        }
        if (!outcome.messages().isEmpty()) {
            TextArea text = new TextArea(String.join("\n",
                    outcome.messages().stream().map(ServerMessage::text).toList()));
            text.setEditable(false);
            A11y.name(text, I18n.t("routine.messages"));
            tab(I18n.t("routine.messages"), text);
        }
    }

    private void tab(String title, javafx.scene.Node content) {
        Tab tab = new Tab(title, content);
        tab.setClosable(false);
        results.getTabs().add(tab);
    }
}
