package deer.client.app.automation;

import deer.client.analysis.osjob.OsJobs;
import deer.client.analysis.schedule.ScheduledJob;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.cli.CliArgs;
import deer.client.app.ui.A11y;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;

/**
 * Registra un'attività pianificata come job del sistema operativo, così
 * gira anche ad applicazione chiusa: launchd su macOS, Utilità di
 * pianificazione su Windows, un timer systemd dell'utente (o una riga di
 * crontab) su Linux. Mostra i file e i comandi esatti; scrive i file solo
 * dopo la conferma e, solo con una seconda conferma, esegue il comando che
 * registra il job.
 */
public final class OsJobDialog {
    private OsJobDialog() {}

    /** Apre il dialogo per un job pianificato. */
    public static Stage show(AppContext app, ScheduledJob job) {
        ComboBox<OsJobs.Os> os = A11y.name(new ComboBox<>(), I18n.t("osjob.system"));
        os.getItems().setAll(OsJobs.Os.values());
        os.setValue(OsJobs.Os.current());
        TextArea preview = A11y.name(new TextArea(), I18n.t("osjob.preview"));
        preview.setEditable(false);
        preview.getStyleClass().add("code-area");
        Label note = new Label(I18n.t("osjob.note"));
        note.setWrapText(true);
        Button write = new Button(I18n.t("osjob.write"));
        Button register = new Button(I18n.t("osjob.register"));
        Button close = new Button(I18n.t("an.close"));
        close.setCancelButton(true);
        Label status = new Label();
        status.setWrapText(true);
        status.getStyleClass().addAll("tool-status", "status-message");
        OsJobs.OsJob[] current = new OsJobs.OsJob[1];
        FileQueue files = Automation.of(app).files();
        View view = new View(current, status::setText, register);
        Runnable refresh = () -> {
            try {
                current[0] = generate(app, job, os.getValue());
                preview.setText(describe(current[0]));
                write.setDisable(false);
                register.setDisable(os.getValue() != OsJobs.Os.current() || current[0].install().isEmpty());
                status.setText("");
            } catch (IllegalArgumentException e) {
                current[0] = null;
                preview.setText(I18n.t("osjob.cannot", Fx.message(e)));
                write.setDisable(true);
                register.setDisable(true);
            }
        };
        os.valueProperty().addListener((o, a, b) -> refresh.run());
        refresh.run();
        write.setOnAction(e -> {
            OsJobs.OsJob j = current[0];
            if (j == null || !Fx.confirm(I18n.t("osjob.write"), I18n.t("osjob.writeConfirm", j.files().stream()
                    .map(f -> f.path().toString()).collect(Collectors.joining("\n"))))) {
                return;
            }
            CompletableFuture<Integer> done = write(files, j);
            // L'errore si mostra anche a dialogo chiuso.
            Fx.on(done, n -> { }, ex -> Fx.error(I18n.t("osjob.write"), ex));
            showWritten(Fx::later, done, view, j);
        });
        register.setOnAction(e -> {
            OsJobs.OsJob j = view.current[0];
            if (j == null) {
                return;
            }
            register.setDisable(true);
            // In coda dopo la scrittura: vede i file appena chiesti.
            Fx.onWhileAlive(written(files, j), view, (v, all) -> {
                // Superata se intanto è cambiato il sistema, o il dialogo si è chiuso.
                if (v.current[0] != j || v.register.getScene() == null
                        || !v.register.getScene().getWindow().isShowing()) {
                    return;
                }
                v.register.setDisable(false);
                if (!all) {
                    v.status.accept(I18n.t("osjob.writeFirst"));
                    return;
                }
                String commands = j.install().stream().map(OsJobDialog::line).collect(Collectors.joining("\n"));
                if (!Fx.confirm(I18n.t("osjob.register"), I18n.t("osjob.registerConfirm", commands))) {
                    return;
                }
                Fx.on(CompletableFuture.supplyAsync(() -> runAll(j.install()), app.background()),
                        out -> v.status.accept(out), ex -> v.status.accept(Fx.message(ex)));
            }, (v, ex) -> {
                v.register.setDisable(false);
                v.status.accept(Fx.message(ex));
            });
        });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox top = new HBox(8, deer.client.app.automation.AnalysisStyles.label(I18n.t("osjob.system"), os), os);
        HBox buttons = new HBox(8, spacer, write, register, close);
        VBox center = new VBox(8, top, note, preview, status);
        VBox.setVgrow(preview, Priority.ALWAYS);
        BorderPane root = new BorderPane(center, null, null, buttons, null);
        BorderPane.setMargin(buttons, new Insets(8, 0, 0, 0));
        root.setPadding(new Insets(12));
        Stage stage = new Stage();
        stage.initModality(Modality.WINDOW_MODAL);
        if (Fx.owner() != null) {
            stage.initOwner(Fx.owner());
        }
        Scene scene = new Scene(root, 860, 620);
        AnalysisStyles.style(scene);
        stage.setScene(scene);
        stage.setTitle(I18n.t("osjob.title", job.targetName()));
        close.setOnAction(e -> stage.close());
        stage.show();
        return stage;
    }

    /** Quello che le risposte dalla coda toccano; lo tengono i pulsanti del dialogo. */
    record View(OsJobs.OsJob[] current, Consumer<String> status, Button register) {}

    /**
     * Scrive quanti file sono stati scritti, se il dialogo mostra ancora il
     * job {@code asked}: scelto intanto un altro sistema, la risposta è
     * superata e il testo non cambia.
     */
    static void showWritten(Executor ui, CompletableFuture<Integer> done, View view, OsJobs.OsJob asked) {
        Fx.onWhileAlive(ui, done, view, (v, n) -> {
            if (v.current[0] == asked) {
                v.status.accept(I18n.t("osjob.written", n));
            }
        }, (v, ex) -> { });
    }

    /** Scrive i file del job nella coda, fuori dal thread JavaFX; il risultato è quanti. */
    static CompletableFuture<Integer> write(FileQueue files, OsJobs.OsJob j) {
        return files.submit(() -> {
            for (OsJobs.GeneratedFile f : j.files()) {
                Files.createDirectories(f.path().getParent());
                Files.writeString(f.path(), f.content(), f.charset());
            }
            return j.files().size();
        });
    }

    /**
     * Vero se i file del job sono sul disco come li mostra l'anteprima, dopo le
     * scritture già in coda: cambiata l'ora, quelli di prima hanno lo stesso
     * nome e registrerebbero l'orario vecchio.
     */
    static CompletableFuture<Boolean> written(FileQueue files, OsJobs.OsJob j) {
        return files.submit(() -> {
            for (OsJobs.GeneratedFile f : j.files()) {
                if (!Files.exists(f.path())
                        || !Arrays.equals(Files.readAllBytes(f.path()), f.content().getBytes(f.charset()))) {
                    return false;
                }
            }
            return true;
        });
    }

    /** Il job per il sistema dato. */
    public static OsJobs.OsJob generate(AppContext app, ScheduledJob job, OsJobs.Os os) {
        var dirs = app.platform().directories();
        String id = job.id().replaceAll("[^A-Za-z0-9-]", "-");
        if (id.length() > 64) {
            id = id.substring(0, 64);
        }
        OsJobs.JobSpec spec = new OsJobs.JobSpec(id, job.targetName(),
                job.target() == ScheduledJob.Target.HEALTH ? CliCommand.runHealth(job.targetName())
                        : job.target() == ScheduledJob.Target.QUALITY ? CliCommand.runQuality(job.targetName())
                        : CliCommand.runTask(job.target() == ScheduledJob.Target.COMPOSITE
                                ? CliArgs.TaskType.COMPOSITE : CliArgs.TaskType.SAVED, job.targetName(),
                                job.allowProtectedWrites()), job.schedule(),
                dirs.logs().resolve("job-" + id + ".log"));
        return OsJobs.generate(os, spec, Path.of(System.getProperty("user.home")), dirs.config());
    }

    /** Il testo mostrato: file, contenuti e comandi. */
    public static String describe(OsJobs.OsJob j) {
        StringBuilder sb = new StringBuilder();
        for (OsJobs.GeneratedFile f : j.files()) {
            sb.append("# ").append(I18n.t("osjob.file")).append(": ").append(f.path()).append("\n")
                    .append(f.content().strip()).append("\n\n");
        }
        if (!j.install().isEmpty()) {
            sb.append("# ").append(I18n.t("osjob.install")).append("\n");
            j.install().forEach(c -> sb.append(line(c)).append('\n'));
            sb.append('\n');
        }
        if (!j.uninstall().isEmpty()) {
            sb.append("# ").append(I18n.t("osjob.uninstall")).append("\n");
            j.uninstall().forEach(c -> sb.append(line(c)).append('\n'));
            sb.append('\n');
        }
        if (!j.crontabLine().isEmpty()) {
            sb.append("# ").append(I18n.t("osjob.crontab")).append("\n").append(j.crontabLine()).append('\n');
        }
        return sb.toString();
    }

    private static String line(List<String> command) {
        return command.stream().map(a -> a.isEmpty() || a.matches(".*[\\s\"'].*") ? "\"" + a.replace("\"", "\\\"")
                + "\"" : a).collect(Collectors.joining(" "));
    }

    private static String runAll(List<List<String>> commands) {
        StringBuilder out = new StringBuilder();
        for (List<String> c : commands) {
            try {
                Process p = new ProcessBuilder(c).redirectErrorStream(true).start();
                String text = new String(p.getInputStream().readAllBytes(), java.nio.charset.Charset.defaultCharset())
                        .strip();
                int code = p.waitFor();
                out.append(line(c)).append(" → ").append(code).append(text.isEmpty() ? "" : "\n" + text).append('\n');
                if (code != 0) {
                    break;
                }
            } catch (IOException e) {
                out.append(line(c)).append(" → ").append(e.getMessage()).append('\n');
                break;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return out.toString().strip();
    }
}
