package deer.client.app.load;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.engine.load.LoadParameters;
import deer.client.engine.load.LoadReport;
import deer.client.engine.load.LoadRunner;
import deer.client.engine.load.LoadScenario;
import deer.client.engine.load.LoadSessions;
import deer.client.engine.load.ReadyLoads;
import deer.client.engine.load.ServerProbe;
import deer.client.sql.SqlFlavor;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/** «Prova di carico»: lo scenario, «Avvia», «Ferma», il rapporto e il confronto con uno salvato. */
public final class LoadTestWindow {
    private static final String EXAMPLE = """
            utenti=1,5
            durata=30
            riscaldamento=5
            pausa=100
            massimo=50
            modifiche=annulla
            --- lettura peso=80
            SELECT 1;
            --- seconda peso=20
            SELECT 2;
            """;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final SqlFlavor flavor;
    private final TextArea scenario = new TextArea(EXAMPLE);
    private final TextArea output = new TextArea();
    private final Button start = new Button(I18n.t("load.start"));
    private final Button stop = new Button(I18n.t("load.stop"));
    private final Button save = new Button(I18n.t("load.save"));
    private final Button compare = new Button(I18n.t("load.compare"));
    private final Stage stage = new Stage();
    private volatile LoadRunner runner;
    private LoadReport report;
    private Path folder;
    private Consumer<String> editor;

    private LoadTestWindow(AppContext app, ConnectionProfile profile, SqlFlavor flavor) {
        this.app = app;
        this.profile = profile;
        this.flavor = flavor;
    }

    public static void show(AppContext app, ConnectionProfile profile, SqlFlavor flavor, Consumer<String> editor) {
        LoadTestWindow w = OpenWindows.find(LoadTestWindow.class, profile).orElse(null);
        if (w == null) {
            w = new LoadTestWindow(app, profile, flavor);
            w.open();
        }
        w.editor = editor;
        w.stage.toFront();
    }

    private void open() {
        Button openFile = new Button(I18n.t("load.open"));
        openFile.setOnAction(e -> openScenario());
        start.setOnAction(e -> start());
        stop.setOnAction(e -> stop());
        save.setOnAction(e -> saveReport());
        compare.setOnAction(e -> compare());
        Button ready = new Button(I18n.t("load.ready"));
        ready.setOnAction(e -> ready());
        stop.setDisable(true);
        save.setDisable(true);
        compare.setDisable(true);
        output.setEditable(false);
        A11y.name(scenario, I18n.t("load.scenario"));
        A11y.name(output, I18n.t("load.report"));
        VBox root = new VBox(8, new Label(I18n.t("load.help")), scenario,
                new HBox(8, openFile, ready, start, stop, save, compare), output);
        VBox.setVgrow(scenario, Priority.ALWAYS);
        VBox.setVgrow(output, Priority.ALWAYS);
        root.setPadding(new Insets(10));
        root.getStyleClass().add("tool-window");
        Scene scene = new Scene(root, 800, 700);
        if (Fx.mainWindow() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("load.title", profile.name()));
        stage.setOnHidden(e -> stop());
        stage.show();
        OpenWindows.opened(stage, this, profile);
    }

    private void openScenario() {
        File file = FileDialogs.open(FileDialogs.Kind.SCRIPT, new FileChooser(), stage);
        if (file != null) {
            folder = file.toPath().getParent();
            read(file.toPath(), scenario::setText);
        }
    }

    /** Un carico pronto: lo scenario qui, lo script delle tabelle e dei dati nell'editor. */
    private void ready() {
        String transactional = I18n.t("load.ready.transactional");
        String analytic = I18n.t("load.ready.analytic");
        var dialog = new javafx.scene.control.ChoiceDialog<>(transactional, transactional, analytic);
        dialog.initOwner(stage);
        dialog.setTitle(I18n.t("load.ready"));
        dialog.setHeaderText(I18n.t("load.ready.help"));
        dialog.showAndWait().ifPresent(chosen -> {
            ReadyLoads.Kind kind = chosen.equals(transactional)
                    ? ReadyLoads.Kind.TRANSACTIONAL : ReadyLoads.Kind.ANALYTIC;
            scenario.setText(ReadyLoads.scenario(kind));
            editor.accept(ReadyLoads.setup(kind, 4));
        });
    }

    private void read(Path file, Consumer<String> then) {
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return Files.readString(file);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), then::accept, e -> output.setText(Fx.message(e)));
    }

    private void start() {
        LoadScenario parsed;
        try {
            parsed = LoadScenario.parse(scenario.getText());
        } catch (IllegalArgumentException e) {
            output.setText(I18n.t("load.badScenario", e.getMessage()));
            return;
        }
        LoadSessions.Refusal refusal = LoadSessions.refusal(profile, parsed, flavor);
        if (refusal != null) {
            String key = refusal == LoadSessions.Refusal.PRODUCTION ? "load.refused.prod" : "load.refused.readOnly";
            output.setText(I18n.t(key, profile.name()));
            return;
        }
        if (LoadSessions.modifies(parsed, flavor)) {
            String key = parsed.commit() ? "load.confirm.commit" : "load.confirm.rollback";
            if (!Fx.confirm(I18n.t("load.title", profile.name()),
                    I18n.t(key, profile.name(), profile.environment().name()) + "\n\n" + scenario.getText())) {
                return;
            }
        }
        var parameters = new java.util.concurrent.atomic.AtomicReference<>(LoadParameters.NONE);
        LoadRunner current = new LoadRunner(parsed, () -> LoadSessions.client(
                app.sessions().connectTask(profile).get(), parsed.commit(), parameters.get(),
                app.sessions()::releaseTask));
        Path base = folder;
        runner = current;
        start.setDisable(true);
        stop.setDisable(false);
        output.setText(I18n.t("load.running"));
        Map<String, String> config = config(profile, parsed);
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                var own = app.sessions().connectTask(profile).get();
                try {
                    parameters.set(LoadParameters.load(parsed.parameters(), base, own));
                    parameters.get().check(parsed);
                    ServerProbe probe = new ServerProbe(own);
                    var configuration = probe.configuration();
                    probe.start(parsed.warmupSeconds());
                    try {
                        LoadReport measured = current.run(config).with(configuration);
                        return measured.with(probe.stop());
                    } finally {
                        probe.stop();
                    }
                } finally {
                    app.sessions().releaseTask(own);
                }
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

    /** Le impostazioni scritte nel rapporto: mai utenti del database né indirizzi. */
    public static Map<String, String> config(ConnectionProfile profile, LoadScenario s) {
        Map<String, String> config = new LinkedHashMap<>();
        config.put("connessione", profile.name());
        config.put("ambiente", profile.environment().name());
        config.put("utenti", s.users().toString());
        config.put("durata", Integer.toString(s.durationSeconds()));
        config.put("pausa", Integer.toString(s.pauseMillis()));
        config.put("modifiche", s.commit() ? "conferma" : "annulla");
        s.transactions().forEach(t -> config.put("peso." + t.name(), Integer.toString(t.weight())));
        return config;
    }

    private void stop() {
        LoadRunner current = runner;
        if (current != null) {
            stop.setDisable(true);
            app.background().execute(current::stop);
        }
    }

    private void finished() {
        runner = null;
        start.setDisable(false);
        stop.setDisable(true);
    }

    private void saveReport() {
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, new FileChooser(), stage);
        if (file == null) {
            return;
        }
        String text = report.save();
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                Files.writeString(file.toPath(), text);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), v -> { }, e -> output.setText(Fx.message(e)));
    }

    private void compare() {
        File file = FileDialogs.open(FileDialogs.Kind.IMPORT, new FileChooser(), stage);
        if (file != null) {
            read(file.toPath(), text -> {
                try {
                    output.setText(String.join("\n", report.compare(LoadReport.read(text))));
                } catch (IllegalArgumentException e) {
                    output.setText(I18n.t("load.badReport"));
                }
            });
        }
    }
}
