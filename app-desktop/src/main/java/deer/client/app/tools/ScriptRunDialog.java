package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import deer.client.app.shell.FileDialogs;
import deer.client.app.shell.ScriptFiles;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.db.ScriptDialect;
import deer.client.engine.EngineProblem;
import deer.client.engine.script.ScriptInterpreter;
import deer.client.engine.script.ScriptProgram;
import deer.client.sql.SqlWrites;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * Esegue uno script SQL da file su una connessione: un'istruzione dopo
 * l'altra, con avanzamento, fermandosi al primo errore o proseguendo.
 */
public final class ScriptRunDialog {
    private ScriptRunDialog() {}

    /**
     * Il testo dello script, letto fuori dal thread JavaFX dopo le scritture già in coda; se il
     * salvataggio in coda fallisce non si legge il testo di prima.
     */
    static CompletableFuture<String> readScript(WriteBehind writes, Path file) {
        return FileTurns.submitAfterSaves(writes, Map.of(), file, () -> ScriptFiles.read(file));
    }

    /** Apre la finestra; il file si sceglie dentro. */
    public static void show(AppContext app, ConnectionProfile profile) {
        show(app, profile, null, null);
    }

    /**
     * Apre la finestra sul testo di un editor.
     *
     * @param text il testo, o {@code null} per scegliere un file
     * @param source il file dell'editor, da cui partono i percorsi relativi; {@code null} se non è salvato
     */
    public static void show(AppContext app, ConnectionProfile profile, String text, Path source) {
        String title = I18n.t("tools.script.title", profile.name());
        Fx.on(app.sessions().connect(profile), s -> open(app, s, title, text, source), e -> Fx.error(title, e));
    }

    private static void open(AppContext app, DatabaseSession session, String title, String editorText, Path source) {
        // Il testo di un editor non si confonde con la finestra già aperta per un file.
        if (editorText == null && OpenWindows.front(ScriptRunDialog.class, session)) {
            return;
        }
        TextField file = new TextField();
        Button browse = new Button(I18n.t("conn.browse"));
        browse.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter("SQL", "*.sql"),
                    new FileChooser.ExtensionFilter("*", "*.*"));
            File f = FileDialogs.open(FileDialogs.Kind.SCRIPT, chooser, Fx.owner());
            if (f != null) {
                file.setText(f.getAbsolutePath());
            }
        });
        HBox.setHgrow(file, Priority.ALWAYS);
        CheckBox stop = new CheckBox(I18n.t("tools.script.stopOnError"));
        stop.setSelected(true);
        CheckBox sqlcmd = new CheckBox(I18n.t("tools.script.sqlcmd"));
        boolean hasSqlcmd = session.plugin().scriptDialect().style() == ScriptDialect.Style.SQLCMD;
        sqlcmd.setVisible(hasSqlcmd);
        sqlcmd.setManaged(hasSqlcmd);
        if (editorText != null) {
            file.setText(source == null ? I18n.t("tools.script.editorText") : source.toString());
            file.setEditable(false);
            browse.setDisable(true);
        }
        ProgressBar bar = new ProgressBar(0);
        bar.setMaxWidth(Double.MAX_VALUE);
        ListView<String> log = A11y.name(new ListView<>(), I18n.t("access.scriptLog"));
        log.getStyleClass().add("tool-log");
        Label status = new Label();
        status.getStyleClass().add("tool-status");
        Button run = new Button(I18n.t("tools.script.run"));
        Button cancel = new Button(I18n.t("export.cancel"));
        cancel.setDisable(true);
        VBox root = new VBox(10, new HBox(6, new Label(I18n.t("tools.connection")),
                new Label(session.profile().name())),
                new HBox(6, new Label(I18n.t("tools.script.file")), file, browse), stop, sqlcmd, bar, log,
                new HBox(8, run, cancel, saveLog(app, log, title)), status);
        VBox.setVgrow(log, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(title, root, 720, 520);
        if (editorText == null) {
            OpenWindows.opened(stage, ScriptRunDialog.class, session);
        }
        // Il file si legge fuori dal thread JavaFX. Il future non tiene la finestra: ciò che fa
        // con il testo sta tra le sue proprietà.
        Consumer<String> ready = text -> {
            Path written = editorText != null ? source : Path.of(file.getText().strip());
            var options = new ScriptProgram.Options(session.plugin().scriptDialect(), session.plugin().flavor(),
                    sqlcmd.isSelected(), written, called -> readScript(app.writes(), called).join());
            log.getItems().clear();
            run.setDisable(true);
            // I file chiamati si leggono fuori dal thread JavaFX.
            var reading = CompletableFuture.supplyAsync(() -> {
                ScriptProgram program = ScriptProgram.parse(text, options);
                return new Checked(program, program.overwritten());
            }, app.background());
            Fx.on(reading, checked -> {
                run.setDisable(false);
                if (stage.isShowing()) {
                    check(app, session, checked, stop.isSelected(), run, cancel, bar, log, status, title);
                }
            }, ex -> {
                run.setDisable(false);
                Fx.error(title, I18n.t("tools.err.file", Fx.message(ex)));
            });
        };
        stage.getProperties().put(READY, ready);
        Runnable idle = () -> {
            run.setDisable(false);
            cancel.setDisable(true);
        };
        stage.getProperties().put(IDLE, idle);
        run.setOnAction(e -> {
            if (editorText != null) {
                ready.accept(editorText);
                return;
            }
            String written = file.getText().strip();
            CompletableFuture<String> read;
            try {
                read = readScript(app.writes(), Path.of(written));
            } catch (InvalidPathException ex) {
                Fx.error(title, I18n.t("tools.err.file", Fx.message(ex)));
                return;
            }
            // Un secondo clic non chiede un'altra esecuzione.
            run.setDisable(true);
            cancel.setDisable(false);
            CompletableFuture<String> wanted = read.thenApply(text -> text);
            stage.getProperties().remove(CANCELLED);
            cancel.setOnAction(x -> {
                // A lettura appena finita il future non si annulla più: si segna.
                stage.getProperties().put(CANCELLED, true);
                wanted.cancel(false);
            });
            Fx.onWhileAlive(wanted, stage, ScriptRunDialog::read, (open, failure) -> {
                ((Runnable) open.getProperties().get(IDLE)).run();
                if (!(failure instanceof CancellationException)) {
                    Fx.error(title, I18n.t("tools.err.file", Fx.message(failure)));
                }
            });
        });
        stage.setOnHidden(e -> {
            cancel.fire();
            stage.getProperties().remove(READY);
        });
    }

    private static final String READY = "deer.scriptReady";
    private static final String IDLE = "deer.scriptIdle";
    private static final String CANCELLED = "deer.scriptCancelled";

    /** Il testo è arrivato: si prosegue, se la finestra è ancora aperta. */
    @SuppressWarnings("unchecked")
    private static void read(Stage stage, String text) {
        if (stage.getProperties().get(READY) instanceof Consumer<?> ready) {
            ((Runnable) stage.getProperties().get(IDLE)).run();
            if (!stage.getProperties().containsKey(CANCELLED)) {
                ((Consumer<String>) ready).accept(text);
            }
        }
    }

    /** Lo script letto e i file di uscita che esistono già. */
    private record Checked(ScriptProgram program, List<Path> overwritten) {}

    private static Button saveLog(AppContext app, ListView<String> log, String title) {
        Button save = new Button(I18n.t("tools.script.saveLog"));
        save.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Log", "*.log", "*.txt"));
            File target = FileDialogs.save(FileDialogs.Kind.SCRIPT, chooser, save.getScene().getWindow());
            if (target == null) {
                return;
            }
            String text = String.join(System.lineSeparator(), log.getItems()) + System.lineSeparator();
            Fx.on(CompletableFuture.runAsync(() -> {
                try {
                    Files.writeString(target.toPath(), text);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }, app.background()), done -> { }, ex -> Fx.error(title, ex));
        });
        return save;
    }

    /** Il controllo prima di partire: errori e avvisi nel registro, variabili e conferme. */
    private static void check(AppContext app, DatabaseSession session, Checked checked, boolean stopOnError,
            Button run, Button cancel, ProgressBar bar, ListView<String> log, Label status, String title) {
        ScriptProgram program = checked.program();
        for (ScriptProgram.Issue issue : program.issues()) {
            log.getItems().add(I18n.t("tools.script.issue", issue.file(), issue.line(),
                    ExplanationTexts.text(issue.what())));
        }
        Map<String, ConnectionProfile> targets = new LinkedHashMap<>();
        boolean blocked = program.blocked();
        for (String name : program.connections()) {
            var found = app.connections().all().stream().filter(p -> p.name().equals(name)).toList();
            if (found.size() == 1) {
                targets.put(name, found.getFirst());
            } else {
                log.getItems().add(ExplanationTexts.text(
                        Explanation.of(EngineProblem.SCRIPT_UNKNOWN_CONNECTION, name)));
                blocked = true;
            }
        }
        if (blocked) {
            Fx.error(title, I18n.t("tools.script.blocked"));
            return;
        }
        List<String> statements = program.statements();
        if (program.nodes().isEmpty()) {
            Fx.error(title, I18n.t("tools.script.empty"));
            return;
        }
        var flavor = session.plugin().flavor();
        boolean writes = statements.stream().anyMatch(s -> SqlWrites.writes(s, flavor));
        if (writes && deer.client.app.readonly.ReadOnlyNotice.blocked("script")) {
            return;
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (var variable : program.variables().entrySet()) {
            TextInputDialog ask = new TextInputDialog();
            ask.initOwner(run.getScene().getWindow());
            ask.setTitle(title);
            ask.setHeaderText(variable.getValue().isEmpty()
                    ? I18n.t("tools.script.variable", variable.getKey()) : variable.getValue());
            A11y.name(ask.getEditor(), I18n.t("tools.script.variable", variable.getKey()));
            var answer = ask.showAndWait();
            if (answer.isEmpty()) {
                return;
            }
            values.put(variable.getKey(), answer.get());
        }
        // Lo script si conferma prima di partire: dentro può cancellare o modificare dati.
        StringBuilder question = new StringBuilder(I18n.t("tools.script.confirm", statements.size(),
                session.profile().name()));
        if (!checked.overwritten().isEmpty()) {
            question.append("\n\n").append(I18n.t("tools.script.overwrite",
                    String.join(", ", checked.overwritten().stream().map(Path::toString).toList())));
        }
        if (!targets.isEmpty()) {
            question.append("\n\n").append(I18n.t("tools.script.connects", String.join(", ", targets.keySet())));
        }
        program.issues().forEach(i -> question.append("\n").append(I18n.t("tools.script.issue", i.file(), i.line(),
                ExplanationTexts.text(i.what()))));
        if (!Fx.confirm(title, question.toString())) {
            return;
        }
        // La conferma vale per la connessione: ogni ambiente protetto in cui si passa la chiede di nuovo.
        for (ConnectionProfile target : targets.values()) {
            if (writes && target.environment().isProtected() && !Fx.confirm(title,
                    I18n.t("tools.script.confirm", statements.size(), target.name()))) {
                return;
            }
        }
        start(app, session, program, targets, values, stopOnError, run, cancel, bar, log, status, title);
    }

    private static void start(AppContext app, DatabaseSession session, ScriptProgram program,
            Map<String, ConnectionProfile> targets, Map<String, String> values, boolean stopOnError, Button run,
            Button cancel, ProgressBar bar, ListView<String> log, Label status, String title) {
        ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), true);
        Consumer<String> line = text -> Fx.later(() -> {
            log.getItems().add(text);
            log.scrollTo(log.getItems().size() - 1);
        });
        ScriptInterpreter runner = new ScriptInterpreter(program, session, values, stopOnError, exec,
                new ScriptInterpreter.Host() {
                    @Override
                    public DatabaseSession connect(String name) {
                        CompletableFuture<DatabaseSession> opened = new CompletableFuture<>();
                        Fx.later(() -> app.sessions().connect(targets.get(name)).whenComplete((s, e) -> {
                            if (e == null) {
                                opened.complete(s);
                            } else {
                                opened.completeExceptionally(e);
                            }
                        }));
                        return opened.join();
                    }

                    @Override
                    public void step(ScriptRunner.Step step) {
                        Fx.later(() -> bar.setProgress((double) step.index() / Math.max(1, step.total())));
                        line.accept(line(step));
                    }

                    @Override
                    public void message(String text) {
                        line.accept(text);
                    }

                    @Override
                    public void message(Explanation reason) {
                        Fx.later(() -> log.getItems().add(ExplanationTexts.text(reason)));
                    }
                });
        run.setDisable(true);
        cancel.setDisable(false);
        cancel.setOnAction(x -> runner.cancel());
        bar.setProgress(0);
        CompletableFuture<ScriptInterpreter.Outcome> result = new CompletableFuture<>();
        Thread.ofVirtual().name("script").start(() -> {
            try {
                result.complete(runner.run());
            } catch (Exception e) {
                result.completeExceptionally(e);
            }
        });
        Fx.on(result, outcome -> {
            run.setDisable(false);
            cancel.setDisable(true);
            status.setText(outcome.cancelled()
                    ? I18n.t("tools.script.cancelled", outcome.executed(), outcome.failed(), outcome.total())
                    : I18n.t("tools.script.done", outcome.executed(), outcome.failed(), outcome.total()));
        }, err -> {
            run.setDisable(false);
            cancel.setDisable(true);
            Fx.error(title, err);
        });
    }

    /** Una riga del registro: numero, esito, tempo e inizio dell'istruzione. */
    static String line(ScriptRunner.Step step) {
        String head = step.index() + "/" + step.total() + "  ";
        String sql = deer.client.app.ui.OneLine.of(step.sql(), 121);
        if (sql.length() > 120) {
            sql = sql.substring(0, 117) + "...";
        }
        if (step.ok()) {
            return head + "OK " + (step.count() >= 0 ? "(" + step.count() + ") " : "") + step.elapsed().toMillis()
                    + " ms  " + sql;
        }
        return head + I18n.t("tools.script.error",
                step.reason() == null ? step.error() : ExplanationTexts.text(step.reason())) + "  " + sql;
    }
}
