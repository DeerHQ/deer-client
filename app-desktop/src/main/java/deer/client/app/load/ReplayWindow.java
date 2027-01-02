package deer.client.app.load;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.load.LoadSessions;
import deer.client.engine.load.ReplayReport;
import deer.client.engine.load.ReplayWorkload;
import deer.client.engine.load.Replayer;
import deer.client.sql.SqlFlavor;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/** «Riesegui carico»: un carico registrato su un server di prova, e il confronto con una riesecuzione salvata. */
public final class ReplayWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final SqlFlavor flavor;
    private final ComboBox<ConnectionProfile> origin = new ComboBox<>();
    private final Spinner<Double> speed = new Spinner<>(0.1, 100, 1, 0.5);
    private final Spinner<Integer> sessions = new Spinner<>(1, 500, 50);
    private final Spinner<Integer> seconds = new Spinner<>(1, 86_400, 600);
    private final CheckBox writes = new CheckBox(I18n.t("replay.writes"));
    private final TextArea output = new TextArea();
    private final Button cache = new Button(I18n.t("replay.fromCache"));
    private final Button export = new Button(I18n.t("replay.saveWorkload"));
    private final CheckBox mask = new CheckBox(I18n.t("replay.mask"));
    private final Button choose = new Button(I18n.t("replay.open"));
    private final Button start = new Button(I18n.t("load.start"));
    private final Button stop = new Button(I18n.t("load.stop"));
    private final Button save = new Button(I18n.t("load.save"));
    private final Button compare = new Button(I18n.t("load.compare"));
    private final Stage stage = new Stage();
    private ReplayWorkload workload;
    private volatile Replayer replayer;
    private ReplayReport report;

    private ReplayWindow(AppContext app, ConnectionProfile profile, SqlFlavor flavor) {
        this.app = app;
        this.profile = profile;
        this.flavor = flavor;
    }

    /** @param known le connessioni fra cui indicare l'origine */
    public static void show(AppContext app, ConnectionProfile profile, SqlFlavor flavor,
            List<ConnectionProfile> known) {
        ReplayWindow w = OpenWindows.find(ReplayWindow.class, profile).orElse(null);
        if (w == null) {
            w = new ReplayWindow(app, profile, flavor);
            w.open(known);
        }
        w.stage.toFront();
    }

    private void open(List<ConnectionProfile> known) {
        origin.getItems().setAll(known);
        origin.setConverter(new StringConverter<>() {
            @Override
            public String toString(ConnectionProfile p) {
                return p == null ? "" : p.name();
            }

            @Override
            public ConnectionProfile fromString(String name) {
                return null;
            }
        });
        speed.setEditable(true);
        choose.setOnAction(e -> openWorkload());
        start.setOnAction(e -> start());
        stop.setOnAction(e -> stop());
        save.setOnAction(e -> saveReport());
        compare.setOnAction(e -> compare());
        cache.setOnAction(e -> fromCache());
        export.setOnAction(e -> saveWorkload());
        export.setDisable(true);
        start.setDisable(true);
        stop.setDisable(true);
        save.setDisable(true);
        compare.setDisable(true);
        output.setEditable(false);
        A11y.name(origin, I18n.t("replay.origin"));
        A11y.name(speed, I18n.t("replay.speed"));
        A11y.name(sessions, I18n.t("replay.sessions"));
        A11y.name(seconds, I18n.t("replay.seconds"));
        A11y.name(output, I18n.t("load.report"));
        VBox root = new VBox(8, new Label(I18n.t("replay.help")),
                new HBox(8, new Label(I18n.t("replay.origin")), origin, choose, cache),
                new HBox(8, export, mask),
                new HBox(8, new Label(I18n.t("replay.speed")), speed, new Label(I18n.t("replay.sessions")),
                        sessions, new Label(I18n.t("replay.seconds")), seconds),
                writes, new HBox(8, start, stop, save, compare), output);
        VBox.setVgrow(output, Priority.ALWAYS);
        root.setPadding(new Insets(10));
        root.getStyleClass().add("tool-window");
        Scene scene = new Scene(root, 850, 650);
        if (Fx.mainWindow() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("replay.title", profile.name()));
        stage.setOnHidden(e -> stop());
        stage.show();
        OpenWindows.opened(stage, this, profile);
    }

    private void openWorkload() {
        File file = FileDialogs.open(FileDialogs.Kind.IMPORT, new FileChooser(), stage);
        if (file == null) {
            return;
        }
        read(file.toPath(), text -> ReplayWorkload.isTrace(text)
                        ? new Loaded(ReplayWorkload.parse(text), "replay.missing.trace")
                        : new Loaded(ReplayWorkload.parse(text), null),
                loaded -> loaded(loaded.workload(), loaded.missing()));
    }

    private record Loaded(ReplayWorkload workload, String missing) {}

    /** Mostra il carico letto, e che cosa gli manca rispetto al lavoro vero. */
    private void loaded(ReplayWorkload parsed, String missing) {
        workload = parsed;
        start.setDisable(false);
        export.setDisable(false);
        StringBuilder text = new StringBuilder(I18n.t("replay.loaded", parsed.total(),
                parsed.sessions().size(), parsed.skipped().size()));
        if (missing != null) {
            text.append('\n').append(I18n.t(missing));
        }
        parsed.skipped().forEach(s -> text.append("\n- ").append(s.sql()));
        output.setText(text.toString());
    }

    /** Le istruzioni più costose nella cache dei piani dell'origine: solo una lettura. */
    private void fromCache() {
        ConnectionProfile source = origin.getValue();
        var activity = source == null ? java.util.Optional.<deer.client.db.ServerActivity>empty()
                : app.plugins().all().stream().filter(x -> x.id().equals(source.driverId())).findFirst()
                        .flatMap(x -> x.serverActivity());
        if (activity.isEmpty()) {
            output.setText(I18n.t("replay.noCache"));
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                var session = app.sessions().connectTask(source).get();
                try {
                    var rows = (deer.client.db.ExecutionResult.Rows) session.execute(activity.get().costlySql(),
                            deer.client.engine.ExecutionOptions.DEFAULT).get();
                    int at = 0;
                    while (!rows.columns().get(at).label().equalsIgnoreCase("istruzione")) {
                        at++;
                    }
                    int column = at;
                    return ReplayWorkload.of("cache", rows.rows().stream()
                            .map(r -> String.valueOf(r.get(column))).toList());
                } finally {
                    app.sessions().releaseTask(session);
                }
            } catch (Exception e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, app.background()), parsed -> loaded(parsed, "replay.missing.cache"), e -> output.setText(Fx.message(e)));
    }

    private void saveWorkload() {
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, new FileChooser(), stage);
        if (file != null) {
            write(file.toPath(), workload.toCsv(mask.isSelected()));
        }
    }

    private void write(Path file, String text) {
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                Files.writeString(file, text);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), v -> { }, e -> output.setText(Fx.message(e)));
    }

    private <T> void read(Path file, java.util.function.Function<String, T> parse, Consumer<T> then) {
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return parse.apply(Files.readString(file));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), then::accept, e -> output.setText(I18n.t("replay.badFile", Fx.message(e))));
    }

    private void start() {
        if (profile.environment() == Environment.PROD) {
            output.setText(I18n.t("load.refused.prod", profile.name()));
            return;
        }
        if (origin.getValue() == null || LoadSessions.sameDatabase(origin.getValue(), profile)) {
            output.setText(I18n.t("replay.sameOrigin"));
            return;
        }
        if (writes.isSelected() && (profile.readOnly() || !Fx.confirm(I18n.t("replay.writes"),
                I18n.t("replay.confirmWrites", profile.name(), profile.environment().name())))) {
            writes.setSelected(false);
            return;
        }
        Replayer current = new Replayer(workload,
                new Replayer.Limits(speed.getValue(), sessions.getValue(), seconds.getValue(), writes.isSelected()),
                flavor, () -> LoadSessions.replayClient(app.sessions().connectTask(profile).get(),
                        app.sessions()::releaseTask));
        replayer = current;
        start.setDisable(true);
        choose.setDisable(true);
        stop.setDisable(false);
        output.setText(I18n.t("load.running"));
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return current.run();
            } catch (Exception e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, task -> Thread.ofPlatform().daemon().start(task)), done -> {
            finished();
            report = done;
            save.setDisable(false);
            compare.setDisable(false);
            output.setText(String.join("\n", done.lines()));
        }, e -> {
            finished();
            output.setText(Fx.message(e));
        });
    }

    private void stop() {
        Replayer current = replayer;
        if (current != null) {
            stop.setDisable(true);
            app.background().execute(current::stop);
        }
    }

    private void finished() {
        replayer = null;
        start.setDisable(false);
        choose.setDisable(false);
        stop.setDisable(true);
    }

    private void saveReport() {
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, new FileChooser(), stage);
        if (file == null) {
            return;
        }
        write(file.toPath(), report.save());
    }

    private void compare() {
        File file = FileDialogs.open(FileDialogs.Kind.IMPORT, new FileChooser(), stage);
        if (file != null) {
            read(file.toPath(), ReplayReport::read,
                    before -> output.setText(String.join("\n", report.compare(before))));
        }
    }
}
