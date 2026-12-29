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
import deer.client.core.ExplainedArgumentException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import java.io.File;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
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
        return FileTurns.submitAfterSaves(writes, java.util.Map.of(), file, () -> ScriptFiles.read(file));
    }

    /** Apre la finestra; il file si sceglie dentro. */
    public static void show(AppContext app, ConnectionProfile profile) {
        String title = I18n.t("tools.script.title", profile.name());
        Fx.on(app.sessions().connect(profile), s -> open(app, s, title), e -> Fx.error(title, e));
    }

    private static void open(AppContext app, DatabaseSession session, String title) {
        if (OpenWindows.front(ScriptRunDialog.class, session)) {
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
                new HBox(6, new Label(I18n.t("tools.script.file")), file, browse), stop, bar, log,
                new HBox(8, run, cancel), status);
        VBox.setVgrow(log, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(title, root, 720, 520);
        OpenWindows.opened(stage, ScriptRunDialog.class, session);
        // Il file si legge fuori dal thread JavaFX. Il future non tiene la finestra: ciò che fa
        // con il testo sta tra le sue proprietà.
        Consumer<String> ready = text -> {
            List<String> statements;
            try {
                statements = ScriptRunner.statements(text, session.plugin().flavor());
            } catch (ExplainedArgumentException ex) {
                Fx.error(title, ex);
                return;
            } catch (RuntimeException ex) {
                Fx.error(title, I18n.t("tools.err.file", Fx.message(ex)));
                return;
            }
            if (statements.isEmpty()) {
                Fx.error(title, I18n.t("tools.script.empty"));
                return;
            }
            if (statements.stream().anyMatch(deer.client.sql.SqlWrites::writes)
                    && deer.client.app.readonly.ReadOnlyNotice.blocked("script")) {
                return;
            }
            // Lo script si conferma una volta sola, prima di partire: dentro può cancellare o modificare dati.
            if (!Fx.confirm(title, I18n.t("tools.script.confirm", statements.size(), session.profile().name()))) {
                return;
            }
            start(app, session, statements, stop.isSelected(), run, cancel, bar, log, status, title);
        };
        stage.getProperties().put(READY, ready);
        Runnable idle = () -> {
            run.setDisable(false);
            cancel.setDisable(true);
        };
        stage.getProperties().put(IDLE, idle);
        run.setOnAction(e -> {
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

    private static void start(AppContext app, DatabaseSession session, List<String> statements, boolean stopOnError,
            Button run, Button cancel, ProgressBar bar, ListView<String> log, Label status, String title) {
        ScriptRunner runner = new ScriptRunner(session);
        run.setDisable(true);
        cancel.setDisable(false);
        cancel.setOnAction(x -> runner.cancel());
        log.getItems().clear();
        bar.setProgress(0);
        ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), true);
        Fx.on(runner.run(statements, stopOnError, exec, step -> Fx.later(() -> {
            bar.setProgress((double) step.index() / step.total());
            log.getItems().add(line(step));
            log.scrollTo(log.getItems().size() - 1);
        })), outcome -> {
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
