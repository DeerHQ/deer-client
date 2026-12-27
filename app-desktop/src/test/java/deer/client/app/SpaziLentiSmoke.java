package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.privacy.Presentation;
import deer.client.app.readonly.ReadOnlySwitch;
import deer.client.app.shell.ShellSettings;
import deer.client.app.shell.Workspaces;
import deer.client.app.sync.ProfileCategory;
import deer.client.app.sync.ProfileDialog;
import deer.client.app.sync.ProfileReload;
import deer.client.platform.common.DirectoryResolver;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;

/**
 * Il modo «spazi-lenti»: quanto si ferma il thread JavaFX quando i file
 * di workspace, preferenze della finestra, sola lettura e profilo sono lenti.
 * La lentezza la mette {@code scripts/slow-open.c} in {@code LD_PRELOAD};
 * senza, il modo dà i tempi di confronto. Passa solo dai menu e dai comandi
 * delle finestre, così misura allo stesso modo il codice di prima.
 */
final class SpaziLentiSmoke {
    private final AppContext app;
    private final MainWindow window;
    private final ProvaFile prova = new ProvaFile("spazi-lenti");

    SpaziLentiSmoke(AppContext app, MainWindow window) {
        this.app = app;
        this.window = window;
    }

    /** I file, prima che l'applicazione parta: senza file non c'è niente da leggere. */
    static void prepare() throws IOException {
        Path config = Files.createDirectories(DirectoryResolver.resolve().config());
        Path data = Files.createDirectories(DirectoryResolver.resolve().data());
        new Workspaces(data).write("Lento A", state("lento-a", "SELECT 'a'"));
        Files.writeString(config.resolve("shell.json"), "{\"firstRunDone\":true}");
        Files.writeString(config.resolve("read-only.json"), "{\"on\":false,\"withPresentation\":true}");
        Files.writeString(config.resolve("sync.json"), "{\"folder\":\"\",\"machineName\":\"prova\"}");
        Files.writeString(data.resolve("sync-state.json"), "{\"format\":1,\"machine\":\"prova\"}");
        Files.writeString(data.resolve("virtual-keys.json"), "{\"connections\":{}}");
    }

    static WorkspaceState state(String title, String text) {
        return new WorkspaceState(List.of(new WorkspaceState.Editor(title, "", text, "")), 0);
    }

    void run(Consumer<Boolean> done) {
        prova.run(this::steps, done);
    }

    private void steps() throws Exception {
        prova.slowdown(app.platform().directories().config().resolve("prova-shell.json"));
        workspaces();
        preferences();
        profile();
    }

    private void workspaces() throws Exception {
        prova.check(await(() -> fx(() -> window.menus().stream().flatMap(SpaziLentiSmoke::items)
                .anyMatch(i -> "Lento A".equals(i.getText())))), "il menu non ha il workspace");
        String standard = I18n.t("workspace.default");
        prova.measure("workspace: passa a un altro", item("Lento A")::fire);
        current("Lento A");
        prova.measure("workspace: torna al predefinito", item(standard)::fire);
        current("");
        prova.measure("workspace: nuovo", () -> named(I18n.t("workspace.new"), "Lento B"));
        current("Lento B");
        prova.measure("workspace: rinomina", () -> named(I18n.t("workspace.rename"), "Lento C"));
        current("Lento C");
        prova.measure("workspace: elimina", () -> {
            String title = I18n.t("workspace.delete");
            Platform.runLater(() -> ok(title).fire());
            item(title).fire();
        });
        current("");
        Workspaces files = new Workspaces(app.platform().directories().data());
        prova.check(await(() -> files.names().equals(List.of("Lento A"))), "restano i workspace " + files.names());
    }

    private void preferences() throws Exception {
        prova.measure("shell.json: preferenza cambiata",
                () -> ShellSettings.current().update(p -> p.withShowHome(!p.showsHome())));
        prova.measure("sola lettura: accesa", () -> ReadOnlySwitch.set(true));
        prova.measure("sola lettura: spenta", () -> ReadOnlySwitch.set(false));
        prova.measure("presentazione: accesa", () -> Presentation.set(true));
        prova.measure("presentazione: spenta", () -> Presentation.set(false));
    }

    private void profile() throws Exception {
        prova.measure("profilo: apertura della finestra",
                () -> ProfileDialog.open(app, () -> { }, () -> window.switchWorkspace("")));
        awaitWindow(I18n.t("profile.title"));
        fx(() -> {
            ProvaFile.window(I18n.t("profile.title")).close();
            return null;
        });
        prova.measure("profilo: riletto dopo una sincronizzazione",
                () -> ProfileReload.after(app, EnumSet.allOf(ProfileCategory.class), () -> { }));
    }

    /** Aspetta che il workspace sia quello: con i file lenti ci mette più della misura. */
    private void current(String name) throws Exception {
        prova.check(await(() -> name.equals(ShellSettings.current().get().workspace())),
                "il workspace è «" + ShellSettings.current().get().workspace() + "», non «" + name + "»");
    }

    /** La voce del menu scrive il nome nella domanda che si apre e conferma. */
    private void named(String title, String name) {
        Platform.runLater(() -> {
            DialogPane pane = (DialogPane) ProvaFile.window(title).getScene().getRoot();
            ((TextField) pane.lookup(".text-field")).setText(name);
            ok(title).fire();
        });
        item(title).fire();
    }

    private static Button ok(String title) {
        return (Button) ((DialogPane) ProvaFile.window(title).getScene().getRoot()).lookupButton(ButtonType.OK);
    }

    /** La voce di menu con quel testo, cercata quando serve: il menu dei workspace si rifà. */
    private MenuItem item(String text) {
        return item(window, text);
    }

    static MenuItem item(MainWindow window, String text) {
        return window.menus().stream().flatMap(SpaziLentiSmoke::items).filter(i -> text.equals(i.getText()))
                .findFirst().orElseThrow(() -> new IllegalStateException("manca la voce di menu " + text));
    }

    private static java.util.stream.Stream<MenuItem> items(MenuItem item) {
        return item instanceof Menu menu ? List.copyOf(menu.getItems()).stream().flatMap(SpaziLentiSmoke::items)
                : java.util.stream.Stream.of(item);
    }
}
