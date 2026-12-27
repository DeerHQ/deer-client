package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.pipe;

import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.features.SqlTemplate;
import deer.client.app.privacy.Presentation;
import deer.client.app.readonly.ReadOnlySwitch;
import deer.client.app.save.FileFermo;
import deer.client.app.shell.ShellPrefs;
import deer.client.app.shell.ShellSettings;
import deer.client.app.shell.Workspaces;
import deer.client.app.sync.ProfileCategory;
import deer.client.app.sync.ProfileDialog;
import deer.client.app.sync.ProfileReload;
import deer.client.app.sync.SyncSettings;
import deer.client.app.sync.SyncState;
import deer.client.connections.ConnectionStore;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import deer.client.core.ReadOnlyMode;
import java.lang.ref.WeakReference;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;

/**
 * Il modo «spazi-fermi»: workspace, preferenze della finestra, sola
 * lettura e profilo con i loro file fermi finché il thread JavaFX non ha
 * risposto. Ciò che si sceglie vale subito, un cambio di workspace si può
 * annullare senza perdere le schede, e ciò che l'utente cambia durante una
 * lettura non si perde.
 */
final class SpaziFermiSmoke {
    private static final ObjectMapper JSON = JsonFileStore.newMapper();

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final Path config;
    private final Path data;
    private final Workspaces workspaces;
    private final ProvaFile prova = new ProvaFile("spazi-fermi");

    SpaziFermiSmoke(Stage stage, AppContext app, MainWindow window) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.config = app.platform().directories().config();
        this.data = app.platform().directories().data();
        this.workspaces = new Workspaces(data);
    }

    void run(Consumer<Boolean> done) {
        prova.run(() -> {
            prova.realWaitIsFound();
            fx(() -> {
                window.openEditor(null, "SELECT 'di qui'", false);
                return null;
            });
            switching();
            cancelled();
            unsaved();
            creation();
            renaming();
            deletion();
            preferences();
            reloads();
            profileWindow();
        }, done);
    }

    // ------------------------------------------------------------------ workspace

    /** L'altro workspace si legge piano: le schede restano, i tasti si fermano, poi si cambia tutto insieme. */
    private void switching() throws Exception {
        workspaces.write("Altro", SpaziLentiSmoke.state("di là", "SELECT 'di là'"));
        Path file = workspaces.path("Altro");
        String text = Files.readString(file);
        CompletableFuture<Boolean> switched = new CompletableFuture<>();
        prova.stuck(pipe(file), text, "workspace: cambio", () -> {
            Platform.runLater(() -> {
                prova.check(texts().contains("SELECT 'di qui'"), "le schede si chiudono prima di avere le altre");
                KeyEvent typed = new KeyEvent(KeyEvent.KEY_TYPED, "x", "x", KeyCode.UNDEFINED, false, false, false,
                        false);
                window.currentEditor().orElseThrow().code().fireEvent(typed);
                prova.check(texts().contains("SELECT 'di qui'"), "durante l'attesa si può ancora scrivere");
                prova.check(!window.close(), "la finestra si chiude a metà del cambio");
                prova.check(!window.switchWorkspace(""), "comincia un secondo cambio durante il primo");
            });
            switched.complete(window.switchWorkspace("Altro"));
        });
        prova.check(await(switched::isDone) && switched.join(), "il cambio non riesce");
        prova.check(fx(this::texts).equals(List.of("SELECT 'di là'")), "nell'altro workspace: " + fx(this::texts));
        fx(() -> null);
        prova.check(fx(() -> ProvaFile.window(I18n.t("menu.workspaces")) == null), "l'attesa resta aperta");
        ProvaFile.removePipe(file);
        workspaces.write("Altro", SpaziLentiSmoke.state("di là", "SELECT 'di là'"));
        prova.check(fx(() -> window.switchWorkspace("")), "non si torna al predefinito");
        prova.check(fx(this::texts).contains("SELECT 'di qui'"), "al ritorno: " + fx(this::texts));
    }

    /** «Annulla» lascia tutto com'era, e la lettura che arriva dopo non cambia niente. */
    private void cancelled() throws Exception {
        Path file = workspaces.path("Altro");
        String text = Files.readString(file);
        List<String> before = fx(this::texts);
        CompletableFuture<Boolean> switched = new CompletableFuture<>();
        prova.stuck(pipe(file), text, "workspace: cambio annullato", () -> {
            cancelWait(I18n.t("menu.workspaces"));
            switched.complete(window.switchWorkspace("Altro"));
        }, () -> prova.check(await(switched::isDone) && !switched.join(), "un cambio annullato riesce"));
        settled();
        prova.check(current().isEmpty() && fx(this::texts).equals(before), "dopo «Annulla»: " + fx(this::texts));
        fx(() -> {
            window.currentEditor().orElseThrow().code().fireEvent(new KeyEvent(KeyEvent.KEY_TYPED, "x", "x",
                    KeyCode.UNDEFINED, false, false, false, false));
            return null;
        });
        prova.check(!fx(this::texts).equals(before), "dopo «Annulla» i tasti restano fermi");
        ProvaFile.sleep(1);
        ProvaFile.removePipe(file);
        workspaces.write("Altro", SpaziLentiSmoke.state("di là", "SELECT 'di là'"));
    }

    /** Il workspace di adesso non si riesce a salvare: si aspetta, e annullando la sessione si scrive lo stesso. */
    private void unsaved() throws Exception {
        Path session = data.resolve("session.json");
        CompletableFuture<Boolean> switched = new CompletableFuture<>();
        try (FileFermo fermo = new FileFermo(app.writes(), session)) {
            prova.responsive("workspace: salvataggio di quello che si lascia", () -> {
                cancelWait(I18n.t("menu.workspaces"));
                switched.complete(window.switchWorkspace("Altro"));
            });
            prova.check(await(switched::isDone) && !switched.join() && current().isEmpty(),
                    "si cambia senza aver salvato");
            fermo.sblocca();
            settled();
        }
        prova.check(Files.readString(session).contains("di qui"), "la sessione non è sul file");
    }

    private void creation() throws Exception {
        Path file = workspaces.path("Nuovo");
        try (FileFermo fermo = new FileFermo(app.writes(), file)) {
            CompletableFuture<Void> cancelled = cancelWait(I18n.t("workspace.new"));
            prova.responsive("workspace: nuovo, annullato", () -> named(I18n.t("workspace.new"), "Nuovo"),
                    fermo::sblocca, () -> prova.check(await(cancelled::isDone), "la creazione non si annulla"));
            fermo.sblocca();
            settled();
        }
        prova.check(current().isEmpty() && !Files.exists(file) && !menuHas("Nuovo"),
                "il workspace annullato c'è lo stesso");
        try (FileFermo fermo = new FileFermo(app.writes(), file)) {
            prova.responsive("workspace: nuovo", () -> named(I18n.t("workspace.new"), "Nuovo"));
            prova.check(current().isEmpty(), "si passa a un workspace non ancora creato");
            fermo.sblocca();
            prova.check(await(() -> current().equals("Nuovo")), "il workspace nuovo non si apre");
        }
        prova.check(menuHas("Nuovo") && Files.exists(file), "il workspace nuovo non è nel menu o sul disco");
        // Un file arrivato da fuori, che il menu non conosce ancora.
        workspaces.write("Da fuori", SpaziLentiSmoke.state("da fuori", "SELECT 'da fuori'"));
        Platform.runLater(() -> named(I18n.t("workspace.new"), "Da Fuori"));
        prova.check(await(() -> fx(() -> errorShown(I18n.t("workspace.exists", "Da Fuori")))),
                "un nome preso sul disco non si rifiuta");
        fx(() -> {
            ok(I18n.t("workspace.new")).fire();
            return null;
        });
        prova.check(current().equals("Nuovo") && workspaces.read("Da fuori").editors().size() == 1,
                "il workspace arrivato da fuori è stato toccato");
    }

    private void renaming() throws Exception {
        fx(() -> {
            window.currentEditor().orElseThrow().code().replaceText("SELECT 'rinominato'");
            return null;
        });
        Path old = workspaces.path("Nuovo");
        Path file = workspaces.path("Rinominato");
        try (FileFermo fermo = new FileFermo(app.writes(), file)) {
            prova.responsive("workspace: rinomina", () -> named(I18n.t("workspace.rename"), "Rinominato"));
            prova.check(current().equals("Nuovo") && Files.exists(old), "il nome di prima sparisce prima del nuovo");
            fermo.sblocca();
            prova.check(await(() -> current().equals("Rinominato")), "il workspace non cambia nome");
        }
        settled();
        prova.check(!Files.exists(old) && workspaces.read("Rinominato").editors().stream()
                .anyMatch(e -> e.text().equals("SELECT 'rinominato'")), "rinominando, l'editor non è nel file nuovo");
        prova.check(menuHas("Rinominato") && !menuHas("Nuovo"), "il menu ha ancora il nome di prima");
    }

    private void deletion() throws Exception {
        Path file = workspaces.path("Rinominato");
        try (FileFermo fermo = new FileFermo(app.writes(), file)) {
            prova.responsive("workspace: elimina", () -> {
                Platform.runLater(() -> ok(I18n.t("workspace.delete")).fire());
                SpaziLentiSmoke.item(window, I18n.t("workspace.delete")).fire();
            });
            prova.check(current().isEmpty() && !menuHas("Rinominato"), "eliminato, ma si vede ancora");
            fermo.sblocca();
            settled();
        }
        prova.check(!Files.exists(file), "una scrittura in coda ha ricreato il workspace eliminato");
    }

    // ------------------------------------------------------------------ preferenze e sola lettura

    private void preferences() throws Exception {
        Path shell = config.resolve(ShellSettings.FILE_NAME);
        try (FileFermo fermo = new FileFermo(app.writes(), shell)) {
            prova.responsive("shell.json: preferenza cambiata", () -> {
                ShellSettings.current().update(p -> p.withShowHome(false));
                Consumer<ShellPrefs> listener = p -> { };
                ShellSettings.current().addListener(listener);
                ShellSettings.current().removeListener(listener);
            });
            prova.check(!ShellSettings.current().get().showsHome(), "la preferenza non vale subito");
            fermo.sblocca();
            settled();
        }
        prova.check(!new JsonFileStore<>(shell, ShellPrefs.class).read().orElseThrow().showsHome(),
                "la preferenza non è sul file");
        fx(() -> {
            ShellSettings.current().update(p -> p.withShowHome(true));
            return null;
        });

        Path readOnly = config.resolve(ReadOnlyMode.FILE);
        try (FileFermo fermo = new FileFermo(app.writes(), readOnly)) {
            prova.responsive("sola lettura e presentazione", () -> {
                ReadOnlySwitch.set(true);
                ReadOnlySwitch.set(false);
                Presentation.set(true);
            });
            prova.check(ReadOnlyMode.isOn(), "la sola lettura non vale subito");
            fermo.sblocca();
            settled();
        }
        prova.check(new JsonFileStore<>(readOnly, ReadOnlyMode.State.class).read().orElseThrow().on(),
                "la sola lettura non è sul file");
        fx(() -> {
            Presentation.set(false);
            return null;
        });
        settled();
        prova.check(!new JsonFileStore<>(readOnly, ReadOnlyMode.State.class).read().orElseThrow().on(),
                "sul file non c'è l'ultimo stato della sola lettura");
    }

    // ------------------------------------------------------------------ profilo

    /** Ogni file del profilo fermo durante una rilettura, e una modifica dell'utente nel frattempo. */
    private void reloads() throws Exception {
        ConnectionStore store = app.connections();
        ConnectionProfile here = store.all().getFirst();
        ConnectionProfile arrived = ConnectionProfile.create("Arrivata", "sqlite");
        ConnectionProfile mine = ConnectionProfile.create("Salvata intanto", "sqlite");
        CompletableFuture<List<String>> redrawn = new CompletableFuture<>();
        reload("connessioni", store.file(), ProfileCategory.CONNECTIONS,
                JSON.writeValueAsString(new ConnectionStore.Document(ConnectionStore.FORMAT, List.of(here, arrived))),
                () -> {
                    try {
                        store.save(mine);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                },
                () -> redrawn.complete(store.all().stream().map(ConnectionProfile::name).toList()));
        prova.check(redrawn.isDone() && redrawn.join().equals(List.of(here.name(), "Arrivata", "Salvata intanto")),
                "connessioni ridisegnate con " + redrawn.getNow(null));
        prova.check(store.read().equals(store.all()), "le connessioni unite non sono sul file");

        Settings before = app.settings();
        reload("preferenze", config.resolve("settings.json"), ProfileCategory.PREFERENCES,
                "{\"theme\":\"dark\",\"pageSize\":777,\"width\":5}", () -> app.updateSettings(withFetch(before, 123)),
                () -> { });
        Settings now = app.settings();
        prova.check(now.pageSize() == 777 && now.fetchSize() == 123 && now.width() == before.width(),
                "preferenze unite: " + now);
        fx(() -> {
            app.updateSettings(before);
            return null;
        });

        reload("scorciatoie", config.resolve(ShellSettings.FILE_NAME), ProfileCategory.KEYMAP,
                "{\"shortcuts\":{\"menu.newScript\":\"Shortcut+Alt+N\"}}", () -> ShellSettings.current().update(
                        p -> p.withShortcuts(Map.of("menu.open", "Shortcut+Alt+O"))), () -> { });
        prova.check(ShellSettings.current().get().shortcuts().equals(Map.of("menu.newScript", "Shortcut+Alt+N",
                "menu.open", "Shortcut+Alt+O")), "scorciatoie: " + ShellSettings.current().get().shortcuts());

        List<SqlTemplate> defaults = app.templates().all();
        SqlTemplate own = new SqlTemplate("mio", "", "SELECT 1");
        reload("snippet", app.templates().file(), ProfileCategory.SNIPPETS,
                "{\"version\":1,\"templates\":[{\"name\":\"letto\",\"description\":\"\",\"text\":\"SELECT 2\"}]}",
                () -> app.templates().setAll(java.util.stream.Stream.concat(defaults.stream(),
                        java.util.stream.Stream.of(own)).toList()), () -> { });
        prova.check(app.templates().all().stream().map(SqlTemplate::name).toList().equals(List.of("letto", "mio")),
                "snippet: " + app.templates().all());

        VirtualKeyStore keys = VirtualKeyStore.open(data);
        String key = VirtualKeyStore.dictionaryKey("", "ordini", List.of("cliente_id"));
        reload("chiavi virtuali", keys.file(), ProfileCategory.VIRTUAL_KEYS,
                "{\"connections\":{\"altra\":{\"keys\":[],\"dictionaries\":{}}}}", () -> keys.setDictionaryInMemory(
                        "qui", key, new VirtualKeyStore.Dictionary(true, "nome", false)), () -> { });
        prova.check(keys.entries().keySet().equals(java.util.Set.of("altra", "qui")) && keys.read().equals(
                keys.entries()), "chiavi virtuali: " + keys.entries());
    }

    /**
     * Rilegge una categoria con il file fermo. Intanto l'utente cambia la
     * memoria: alla fine ci sono la sua modifica e ciò che c'era nel file.
     */
    private void reload(String what, Path file, ProfileCategory category, String text, Runnable user,
            Runnable redraw) throws Exception {
        settled();
        CompletableFuture<?>[] done = new CompletableFuture<?>[1];
        try (FileFermo fermo = new FileFermo(app.writes(), file)) {
            prova.responsive("profilo: " + what, () -> {
                done[0] = ProfileReload.after(app, EnumSet.of(category), redraw);
                Platform.runLater(user);
            });
            prova.check(!done[0].isDone(), what + ": la lettura non aspetta il file");
            Files.writeString(file, text);
            fermo.sblocca();
            prova.check(await(done[0]::isDone), what + ": la rilettura non finisce");
        }
        settled();
    }

    private static Settings withFetch(Settings s, int rows) {
        return new Settings(s.theme(), s.language(), rows, s.pageSize(),
                s.showSystemObjects(), s.width(), s.height(), s.maximized(), s.navigatorDivider(), s.recentFiles(),
                s.scriptsFolder(), s.editor(), s.format(), s.results(), s.layout(), s.connections());
    }

    private void profileWindow() throws Exception {
        Path sync = config.resolve(SyncSettings.FILE_NAME);
        Path state = data.resolve(SyncState.FILE_NAME);
        String text = "{\"folder\":\"/una/cartella\",\"machineName\":\"Portatile\",\"encrypted\":true,\"auto\":false}";
        // In un altro metodo: una variabile locale terrebbe la finestra.
        opened(sync, state, text);
        ProvaFile.sleep(1);
        ProvaFile.removePipe(sync);
        ProvaFile.removePipe(state);
        released(pipe(sync), text);
    }

    private void opened(Path sync, Path state, String text) throws Exception {
        String title = I18n.t("profile.title");
        pipe(state);
        ProfileDialog[] shown = new ProfileDialog[1];
        prova.stuck(pipe(sync), text, "profilo: apertura della finestra", () -> {
            shown[0] = ProfileDialog.create(app, () -> { }, () -> window.switchWorkspace(""));
            shown[0].tabs().getSelectionModel().select(2);
            shown[0].dialog().show();
        });
        awaitWindow(title);
        TextField folder = fx(() -> (TextField) shown[0].dialog().getDialogPane().lookup("#profile-sync-folder"));
        prova.check(await(() -> fx(() -> folder.getText().equals("/una/cartella") && !folder.isDisabled())),
                "le scelte della cartella non arrivano");
        Label status = fx(() -> (Label) shown[0].dialog().getDialogPane().lookup("#profile-sync-status"));
        prova.check(fx(status::getText).equals(I18n.t("profile.working")), "lo stato fermo non si dice");
        prova.stuck(state, "{\"format\":1,\"machine\":\"qui\",\"lastSync\":\"2026-12-01T10:00:00Z\"}",
                "profilo: stato della cartella", () -> { });
        prova.check(await(() -> fx(() -> status.getText().contains("2026") || status.getText().contains("26"))),
                "l'ultima sincronizzazione non si vede: " + fx(status::getText));
        fx(() -> {
            ProvaFile.window(title).close();
            return null;
        });
    }

    /** Una finestra chiusa mentre il suo file è fermo non resta in memoria ad aspettarlo. */
    private void released(Path sync, String text) throws Exception {
        WeakReference<ProfileDialog> closed = fx(() -> {
            ProfileDialog dialog = ProfileDialog.create(app, () -> { }, () -> window.switchWorkspace(""));
            dialog.dialog().show();
            return new WeakReference<>(dialog);
        });
        awaitWindow(I18n.t("profile.title"));
        fx(() -> {
            ProvaFile.window(I18n.t("profile.title")).close();
            return null;
        });
        prova.check(await(() -> {
            System.gc();
            ProvaFile.sleep(0.2);
            return closed.get() == null;
        }), "la finestra del profilo chiusa resta in memoria finché il file è fermo");
        prova.stuck(sync, text, "profilo: niente", () -> { });
        settled();
        ProvaFile.removePipe(sync);
    }

    // ------------------------------------------------------------------ attrezzi

    private String current() {
        return ShellSettings.current().get().workspace();
    }

    /** I testi degli editor, anche di quelli che la finestra sta ancora costruendo. */
    private List<String> texts() {
        return window.editorTabs().getTabs().stream().filter(SqlEditorTab.class::isInstance)
                .map(t -> ((SqlEditorTab) t).code().getText()).toList();
    }

    private boolean menuHas(String name) throws Exception {
        return fx(() -> {
            try {
                return SpaziLentiSmoke.item(window, name) != null;
            } catch (IllegalStateException e) {
                return false;
            }
        });
    }

    /** Finite le letture e le scritture chieste, e le loro risposte sul thread JavaFX. */
    private void settled() throws Exception {
        prova.check(app.writes().drain(Duration.ofSeconds(30)), "le scritture non finiscono");
        fx(() -> null);
    }

    /** Preme «Annulla» appena compare la finestra dell'attesa; finisce quando l'ha premuto, o non è comparsa. */
    private CompletableFuture<Void> cancelWait(String title) {
        CompletableFuture<Void> pressed = new CompletableFuture<>();
        Thread.ofPlatform().daemon().start(() -> {
            try {
                boolean seen = await(() -> fx(() -> {
                    Stage wait = ProvaFile.window(title);
                    if (wait == null || wait.getScene().getRoot().lookup(".progress-indicator") == null) {
                        return false;
                    }
                    ((Button) ((DialogPane) wait.getScene().getRoot()).lookupButton(ButtonType.CANCEL)).fire();
                    return true;
                }));
                prova.check(seen, "la finestra dell'attesa «" + title + "» non compare");
            } catch (Exception e) {
                prova.check(false, "attesa «" + title + "»: " + e);
            } finally {
                pressed.complete(null);
            }
        });
        return pressed;
    }

    /** La voce del menu, con il nome scritto nella domanda che apre. */
    private void named(String title, String name) {
        Platform.runLater(() -> {
            DialogPane pane = (DialogPane) ProvaFile.window(title).getScene().getRoot();
            ((TextField) pane.lookup(".text-field")).setText(name);
            ok(title).fire();
        });
        SpaziLentiSmoke.item(window, title).fire();
    }

    private static Button ok(String title) {
        return (Button) ((DialogPane) ProvaFile.window(title).getScene().getRoot()).lookupButton(ButtonType.OK);
    }

    /** Una finestra d'errore ({@link Fx#error}) con quel testo. */
    private static boolean errorShown(String text) {
        return javafx.stage.Window.getWindows().stream().filter(w -> w.getScene() != null
                && w.getScene().getRoot() instanceof DialogPane)
                .anyMatch(w -> ((DialogPane) w.getScene().getRoot()).getContent() instanceof TextArea area
                        && text.equals(area.getText()));
    }
}
