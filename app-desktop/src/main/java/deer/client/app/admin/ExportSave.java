package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javafx.scene.control.Alert;
import javafx.stage.DirectoryChooser;
import javafx.stage.Window;

/** Scrive su file il risultato di un'esportazione: una riga (nome, contenuto) per file. */
final class ExportSave {
    private ExportSave() {}

    static void choose(AppContext app, ConnectionProfile profile, Window owner, String sql) {
        File folder = FileDialogs.directory(FileDialogs.Kind.EXPORT, new DirectoryChooser(), owner);
        if (folder == null) {
            return;
        }
        var saved = app.sessions().connect(profile).thenComposeAsync(s -> {
            try {
                return s.metadata().query(sql, 10_000);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }, app.background()).thenApplyAsync(rows -> write(folder.toPath(), rows.rows()), app.background());
        Fx.on(saved, count -> alert(owner, Alert.AlertType.INFORMATION, I18n.t("apex.saved", count, folder)),
                e -> alert(owner, Alert.AlertType.ERROR, Fx.message(e)));
    }

    private static void alert(Window owner, Alert.AlertType type, String text) {
        Alert alert = new Alert(type, text);
        alert.initOwner(owner);
        alert.show();
    }

    private static int write(Path folder, List<? extends List<String>> rows) {
        try {
            for (List<String> row : rows) {
                Path file = inside(folder, row.get(0));
                Files.createDirectories(file.getParent());
                Files.writeString(file, row.get(1) == null ? "" : row.get(1));
            }
            return rows.size();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Il nome arriva dal server: non deve poter uscire dalla cartella scelta. */
    static Path inside(Path folder, String name) {
        Path base = folder.toAbsolutePath().normalize();
        Path file = base.resolve(name).normalize();
        if (!file.startsWith(base) || file.equals(base)) {
            throw new IllegalArgumentException(name);
        }
        return file;
    }
}
