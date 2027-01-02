package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.AssemblyStore;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javafx.scene.control.TextInputDialog;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/** I pulsanti «da file» degli assembly: registra, aggiorna, esporta. */
final class AssemblyActions {
    private AssemblyActions() {}

    /** Registra ({@code name} nullo) o aggiorna, mostrando prima note e istruzione. */
    static void register(AppContext app, ConnectionProfile profile, AssemblyStore store, String name, Window owner,
            Consumer<String> openInEditor, Runnable reload) {
        File file = FileDialogs.open(FileDialogs.Kind.IMPORT, new FileChooser(), owner);
        if (file == null) {
            return;
        }
        String title = I18n.t(name == null ? "assembly.register" : "assembly.update");
        String target = name;
        if (target == null) {
            TextInputDialog ask = new TextInputDialog(file.getName().replaceFirst("\\.[^.]*$", ""));
            ask.initOwner(owner);
            ask.setTitle(title);
            ask.setHeaderText(I18n.t("assembly.name"));
            target = ask.showAndWait().map(String::strip).orElse("");
        }
        if (target.isEmpty()) {
            return;
        }
        String assembly = target;
        CompletableFuture<byte[]> bytes = CompletableFuture.supplyAsync(() -> {
            try {
                return Files.readAllBytes(file.toPath());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        Fx.on(bytes.thenCompose(content -> app.sessions().connect(profile)
                .thenCompose(s -> s.readAside(c -> store.check(c, assembly, content, name != null)))), check -> {
            String notes = check.notes().stream().map(ExplanationTexts::text).collect(Collectors.joining("\n"));
            String sql = check.statement();
            String shown = sql.length() > 400 ? sql.substring(0, 200) + "…" + sql.substring(sql.length() - 60) : sql;
            if (!check.trustScript().isEmpty() && openInEditor != null) {
                // Il server lo rifiuterebbe: si offre lo script, non si esegue niente.
                if (Fx.confirm(title, notes + "\n\n" + I18n.t("assembly.openTrust"))) {
                    openInEditor.accept(check.trustScript());
                }
                return;
            }
            if (!Fx.confirm(title, notes + "\n\n" + shown)) {
                return;
            }
            Fx.on(app.sessions().connect(profile).thenCompose(s -> s.admin()
                    .run(List.of(AdminStatement.of(sql)), true, x -> { })), done -> reload.run(),
                    e -> Fx.error(title, e));
        }, e -> Fx.error(title, e));
    }

    static void export(AppContext app, ConnectionProfile profile, AssemblyStore store, String name, Window owner) {
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName(name.replaceAll("[\\\\/:]", "_") + ".dll");
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, owner);
        if (file == null) {
            return;
        }
        String title = I18n.t("assembly.export");
        Fx.on(app.sessions().connect(profile).thenCompose(s -> s.readAside(c -> store.content(c, name)))
                .thenApplyAsync(content -> {
                    try {
                        return Files.write(file.toPath(), content);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }), path -> Fx.info(title, I18n.t("plan.saved", file.getName())), e -> Fx.error(title, e));
    }
}
