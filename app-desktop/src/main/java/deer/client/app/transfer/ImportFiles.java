package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.transfer.ImportComparison;
import deer.client.transfer.ImportSettings;
import deer.client.transfer.RejectedRows;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.stage.FileChooser;

/** I file che accompagnano un'importazione: le righe scartate e le impostazioni salvate. */
final class ImportFiles {

    private ImportFiles() {}

    /** L'esito di un'importazione con righe scartate, che si possono salvare. */
    static void offerRejected(AppContext app, String title, String message, List<String> header,
            List<ImportComparison.Rejected> rows) {
        Alert done = Fx.infoAlert(title, message);
        ButtonType save = new ButtonType(I18n.t("import.rejected.save"), ButtonBar.ButtonData.OTHER);
        done.getButtonTypes().setAll(save, ButtonType.CLOSE);
        done.showAndWait().filter(b -> b == save).ifPresent(b -> saveRejected(app, title, header, rows));
    }

    /** Chiede il file e vi scrive le righe scartate con il motivo. */
    static void saveRejected(AppContext app, String title, List<String> header,
            List<ImportComparison.Rejected> rows) {
        FileChooser chooser = chooser(title, "CSV", "csv");
        chooser.setInitialFileName("import-errors.csv");
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, Fx.owner());
        if (file == null) {
            return;
        }
        // I testi si compongono qui, nella lingua dell'interfaccia.
        var reasons = rows.stream().map(r -> ExplanationTexts.text(r.reason())).toList();
        var byRow = new java.util.IdentityHashMap<ImportComparison.Rejected, String>();
        for (int i = 0; i < rows.size(); i++) {
            byRow.put(rows.get(i), reasons.get(i));
        }
        List<ImportComparison.Rejected> copy = List.copyOf(rows);
        background(app, title, () -> RejectedRows.write(file.toPath(), header, "import_error", copy, byRow::get));
    }

    static void saveSettings(AppContext app, String title, ImportSettings settings) {
        File file = FileDialogs.save(FileDialogs.Kind.OTHER, chooser(title, "Import", "properties"), Fx.owner());
        if (file == null) {
            return;
        }
        Properties p = settings.toProperties();
        background(app, title, () -> {
            try (OutputStream out = Files.newOutputStream(file.toPath())) {
                p.store(out, null);
            }
        });
    }

    static void loadSettings(AppContext app, String title, Consumer<ImportSettings> loaded) {
        File file = FileDialogs.open(FileDialogs.Kind.OTHER, chooser(title, "Import", "properties"), Fx.owner());
        if (file == null) {
            return;
        }
        Path path = file.toPath();
        Fx.on(CompletableFuture.supplyAsync(() -> {
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(path)) {
                p.load(in);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return ImportSettings.of(p);
        }, app.background()), loaded, e -> Fx.error(title, I18n.t("import.settings.invalid")));
    }

    private static FileChooser chooser(String title, String name, String extension) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(name, "*." + extension));
        return chooser;
    }

    private interface Write {
        void run() throws IOException;
    }

    private static void background(AppContext app, String title, Write write) {
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                write.run();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), ignored -> { }, e -> Fx.error(title, e));
    }
}
