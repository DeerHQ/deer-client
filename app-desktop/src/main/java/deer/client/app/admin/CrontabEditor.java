package deer.client.app.admin;

import deer.client.analysis.schedule.CronExpression;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.PrivateFiles;
import deer.client.engine.NetworkRoute;
import deer.client.engine.SystemProbe;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** Il crontab dell'utente collegato: differenze e conferma prima di salvare, copia di quello di prima. */
final class CrontabEditor {
    private CrontabEditor() {}

    static void show(AppContext app, ConnectionProfile profile, Supplier<CompletableFuture<NetworkRoute>> route) {
        TextArea text = new TextArea();
        text.setStyle("-fx-font-family: monospace;");
        A11y.name(text, I18n.t("system.crontab"));
        TextArea next = new TextArea();
        next.setEditable(false);
        next.setPrefRowCount(6);
        A11y.name(next, I18n.t("system.crontab.next"));
        Label status = new Label();
        status.setWrapText(true);
        Button save = new Button(I18n.t("system.crontab.save"));
        save.setDisable(true);
        VBox root = new VBox(8, new Label(I18n.t("system.command", SystemProbe.WRITE_CRONTAB)), text,
                new Label(I18n.t("system.crontab.next")), next, save, status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(text, Priority.ALWAYS);
        Stage stage = AdminWindows.open(I18n.t("system.crontab") + " — " + profile.name(), root, 800, 600);
        String[] original = {null};
        // Sola lettura e policy valgono anche qui: il crontab si guarda ma non si scrive.
        boolean locked = profile.readOnly() || deer.client.app.tools.AdminGuard.policy().forbidAdminActions();
        text.setEditable(!locked);
        text.textProperty().addListener((o, a, b) -> {
            next.setText(nextRuns(b, ZonedDateTime.now()));
            save.setDisable(locked || original[0] == null || normalize(b).equals(original[0]));
        });
        Fx.on(read(app, route), content -> {
            original[0] = content;
            text.setText(content);
        }, e -> status.setText(Fx.message(e)));
        save.setOnAction(e -> {
            String wanted = normalize(text.getText());
            TextArea diff = new TextArea(LineDiff.of(original[0], wanted));
            diff.setEditable(false);
            A11y.name(diff, I18n.t("system.crontab.confirm"));
            Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
            alert.initOwner(stage);
            alert.setHeaderText(I18n.t("system.crontab.confirm"));
            alert.getDialogPane().setContent(diff);
            if (alert.showAndWait().filter(ButtonType.OK::equals).isEmpty()) {
                return;
            }
            save.setDisable(true);
            String expected = original[0];
            Fx.on(write(app, profile, route, expected, wanted), backup -> {
                original[0] = wanted;
                status.setText(I18n.t("system.crontab.saved", backup));
            }, x -> {
                save.setDisable(false);
                status.setText(Fx.message(x));
            });
        });
    }

    private static CompletableFuture<String> read(AppContext app, Supplier<CompletableFuture<NetworkRoute>> route) {
        return route.get().thenComposeAsync(r -> app.inBackground(() -> current(r)), app.background());
    }

    /** Un utente senza crontab risponde con un errore che non è un guasto. */
    private static String current(NetworkRoute route) throws deer.client.db.DatabaseException {
        SystemProbe.Reading reading = route.run(SystemProbe.CRONTAB);
        if (reading.exit() == 0) {
            return normalize(reading.output());
        }
        if (reading.error().contains("no crontab for")) {
            return "";
        }
        throw new IllegalStateException(I18n.t("system.failed", reading.exit(), reading.error()));
    }

    private static CompletableFuture<Path> write(AppContext app, ConnectionProfile profile,
            Supplier<CompletableFuture<NetworkRoute>> route, String expected, String wanted) {
        return route.get().thenComposeAsync(r -> app.inBackground(() -> {
            if (!current(r).equals(expected)) {
                throw new IllegalStateException(I18n.t("system.crontab.changed"));
            }
            Path backup;
            try {
                Path dir = app.platform().directories().data().resolve("crontab-backups");
                PrivateFiles.ensureDirectory(dir);
                backup = dir.resolve(profile.id().replaceAll("[^A-Za-z0-9-]", "_") + "-"
                        + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").format(ZonedDateTime.now()) + ".txt");
                PrivateFiles.ensureFile(backup);
                Files.writeString(backup, expected);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            SystemProbe.Reading done = r.writeCrontab(wanted);
            if (done.exit() != 0) {
                throw new IllegalStateException(I18n.t("system.failed", done.exit(), done.error()));
            }
            return backup;
        }), app.background());
    }

    /** Righe con solo LF e l'ultima chiusa: crontab scarta una riga senza a capo. */
    static String normalize(String content) {
        String text = content.replace("\r\n", "\n");
        return text.isEmpty() || text.endsWith("\n") ? text : text + "\n";
    }

    /** La prossima partenza di ogni riga pianificata, nell'ora di questo computer. */
    static String nextRuns(String content, ZonedDateTime now) {
        StringBuilder out = new StringBuilder();
        for (String line : content.split("\n")) {
            String[] f = line.strip().split("\\s+", 6);
            if (f.length < 6 || line.strip().startsWith("#")) {
                continue;
            }
            String expression = String.join(" ", f[0], f[1], f[2], f[3], f[4]);
            ZonedDateTime at = CronExpression.isValid(expression) ? CronExpression.parse(expression).next(now) : null;
            if (at != null) {
                out.append(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(at)).append("  ").append(f[5])
                        .append('\n');
            }
        }
        return out.toString();
    }
}
