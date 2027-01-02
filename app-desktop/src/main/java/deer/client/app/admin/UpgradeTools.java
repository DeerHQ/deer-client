package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.engine.TextRows;
import deer.client.db.admin.UpgradeCheck;
import deer.client.engine.UpgradeReport;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/** Il rapporto di aggiornamento: lettura, salvataggio, confronto e apertura del codice alla riga. */
final class UpgradeTools {
    private UpgradeTools() {}

    static CompletableFuture<TextRows> read(AppContext app, ConnectionProfile profile, List<UpgradeCheck> checks) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(c -> UpgradeReport.run(c, checks));
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }).thenApply(rows -> new TextRows(UpgradeReport.COLUMNS, rows,
                java.util.Collections.nCopies(UpgradeReport.COLUMNS.size(), java.sql.Types.VARCHAR)));
    }

    static List<Button> buttons(AppContext app, ConnectionProfile profile, Window owner,
            java.util.function.Supplier<List<List<String>>> rows) {
        Button save = new Button(I18n.t("upgrade.save"));
        save.setOnAction(e -> {
            File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser(), owner);
            if (file == null) {
                return;
            }
            String text = UpgradeReport.write(rows.get());
            Fx.on(app.inBackground(() -> {
                try {
                    return Files.writeString(file.toPath(), text);
                } catch (IOException x) {
                    throw new UncheckedIOException(x);
                }
            }), path -> { }, x -> show(owner, Fx.message(x)));
        });
        Button compare = new Button(I18n.t("upgrade.compare"));
        compare.setOnAction(e -> {
            File file = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser(), owner);
            if (file == null) {
                return;
            }
            List<List<String>> now = rows.get();
            Fx.on(app.inBackground(() -> {
                try {
                    return UpgradeReport.compare(UpgradeReport.read(Files.readString(file.toPath())), now);
                } catch (IOException x) {
                    throw new UncheckedIOException(x);
                }
            }), c -> show(owner, section("upgrade.resolved", c.resolved()) + section("upgrade.added", c.added())
                    + section("upgrade.remaining", c.remaining())), x -> show(owner, Fx.message(x)));
        });
        return List.of(save, compare);
    }

    /** Apre il codice intero dell'oggetto col cursore sulla riga segnalata. */
    static void source(AppContext app, ConnectionProfile profile, String sql, int line,
            java.util.function.Consumer<String> editor, Window owner) {
        var read = app.sessions().connect(profile).thenComposeAsync(s -> {
            try {
                return s.metadata().query(sql, 100_000);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }, app.background());
        Fx.on(read, rows -> {
            String text = String.join("", rows.rows().stream().map(r -> r.get(0)).toList());
            if (editor instanceof LineEditor at) {
                at.openAt(text, line);
            } else {
                editor.accept(text);
            }
        }, x -> show(owner, Fx.message(x)));
    }

    private static String section(String key, List<List<String>> rows) {
        StringBuilder out = new StringBuilder(I18n.t(key, rows.size())).append('\n');
        rows.forEach(r -> out.append("  ").append(String.join(" · ", r.subList(0, 6))).append('\n'));
        return out.append('\n').toString();
    }

    private static FileChooser chooser() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("TSV", "*.tsv"));
        return chooser;
    }

    private static void show(Window owner, String text) {
        TextArea area = new TextArea(text);
        area.setEditable(false);
        A11y.name(area, I18n.t("upgrade.compare"));
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.initOwner(owner);
        alert.setHeaderText(null);
        alert.setResizable(true);
        alert.getDialogPane().setContent(area);
        alert.show();
    }
}
