package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ProgramUpload;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javafx.scene.control.Button;
import javafx.stage.FileChooser;

/** «Carica…»: dice che cosa sarà creato e che cosa sostituito, poi apre l'esecuzione da confermare. */
final class ProgramUploadAction {
    private ProgramUploadAction() {}

    static Button button(AppContext app, ConnectionProfile profile, ProgramUpload upload, Runnable done) {
        Button button = new Button(I18n.t("admin.upload"));
        button.setDisable(InstanceWindow.offReason(profile) != null);
        button.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Java", upload.extensions()));
            List<File> files = FileDialogs.openMany(FileDialogs.Kind.IMPORT, chooser, button.getScene().getWindow());
            if (files != null && !files.isEmpty()) {
                load(app, profile, upload, files, done);
            }
        });
        return button;
    }

    private record Plan(List<ProgramUpload.Unit> units, List<String> existing) {}

    private static void load(AppContext app, ConnectionProfile profile, ProgramUpload upload, List<File> files,
            Runnable done) {
        var units = app.inBackground(() -> {
            List<ProgramUpload.Unit> out = new ArrayList<>();
            for (File file : files) {
                try {
                    out.addAll(upload.units(file.getName(), Files.readAllBytes(file.toPath())));
                } catch (IOException x) {
                    throw new UncheckedIOException(x);
                }
            }
            return out;
        });
        var plan = units.thenCompose(list -> list.isEmpty()
                ? CompletableFuture.completedFuture(new Plan(list, List.of()))
                : app.sessions().connect(profile).thenComposeAsync(session -> {
                    try {
                        return session.metadata().query(upload.existingQuery(list), 5000);
                    } catch (DatabaseException x) {
                        return CompletableFuture.failedFuture(x);
                    }
                }).thenApply(rows -> new Plan(list, rows.rows().stream()
                        .map(r -> r.get(1) + " " + r.get(0)).toList())));
        String title = I18n.t("admin.upload");
        Fx.on(plan, p -> {
            if (p.units().isEmpty()) {
                return;
            }
            List<AdminStatement> statements = p.units().stream().flatMap(u -> u.statements().stream()).toList();
            String created = String.join(", ", p.units().stream().limit(40)
                    .map(u -> u.type() + " " + u.name()).toList());
            String header = I18n.t("admin.upload.created", p.units().size(), created) + "\n"
                    + (p.existing().isEmpty() ? I18n.t("admin.upload.none") : I18n.t("admin.upload.replaced",
                            String.join(", ", p.existing().stream().limit(40).toList())));
            AdminRunDialog.show(app, profile, new AdminRunDialog.Request(title, header, null, () -> statements,
                    List.of()), null, done);
        }, x -> Fx.error(title, x));
    }
}
