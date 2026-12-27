package deer.client.app;

import deer.client.app.shell.PreferencesSections;
import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitOk;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.pipe;

import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.analysis.dashboard.Dashboard;
import deer.client.analysis.dashboard.DashboardStore;
import deer.client.app.insight.DashboardWindow;
import deer.client.app.save.FileFermo;
import deer.client.app.save.FileTurns;
import deer.client.app.simulation.SimulationDialog;
import deer.client.app.simulation.SimulationPrefs;
import deer.client.app.sqleditor.ExecutionPreferences;
import deer.client.app.sqleditor.WritingPreferences;
import deer.client.app.tools.AutoUpdateChoice;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import deer.client.updater.PackageKind;
import deer.client.updater.UpdateConfig;
import deer.client.updater.UpdateService;
import deer.client.updater.Updater;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Labeled;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.stage.Stage;

/**
 * Il modo «finestre-ferme»: dashboard, preferenze e impostazioni della
 * simulazione con i loro file fermi finché il thread JavaFX non ha risposto:
 * una risposta superata non cambia la finestra, una finestra chiusa non resta
 * in memoria e le modifiche arrivano sul file. Poi le finestre che guardano se
 * un file c'è, con quel controllo fermo ({@link ControlliFermiSmoke}). Prima di
 * tutto, a freddo, l'altezza con cui si aprono le finestre di dialogo
 * ({@link AltezzaFinestreSmoke}).
 */
final class FinestreFermeSmoke {
    private static final ObjectMapper JSON = JsonFileStore.newMapper();

    private final AppContext app;
    private final ConnectionProfile profile;
    private final Path config;
    private final ProvaFile prova = new ProvaFile("finestre-ferme");

    FinestreFermeSmoke(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
        this.config = app.platform().directories().config();
    }

    void run(Consumer<Boolean> done) {
        prova.run(() -> {
            new AltezzaFinestreSmoke(app, profile, prova).steps();
            new ConnessioniFermeSmoke(app, prova).steps();
            new SbloccoPasswordSmoke(app, prova).steps();
            new PasswordFermeSmoke(app, prova).steps();
            dashboards();
            preferences();
            updates();
            simulation();
            new ControlliFermiSmoke(app, prova).steps();
            new FinestreStrumentiSmoke(app, profile, prova).steps();
        }, done);
    }

    // ------------------------------------------------------------------ dashboard

    private void dashboards() throws Exception {
        DashboardStore store = new DashboardStore(config);
        Path vendite = store.save(Dashboard.of("Vendite", 4, List.of()));
        // L'elenco legge tutti i file: basta uno fermo per fermarlo.
        Path ferma = store.folder().resolve("ferma.json");
        String text = JSON.writeValueAsString(Dashboard.of("Ferma", 3, List.of()));

        prova.stuck(pipe(ferma), text, "dashboard: apertura", () -> DashboardWindow.show(app, profile));
        Stage window = awaitWindow(I18n.t("dash.title"));
        ComboBox<String> chooser = FinestreLenteSmoke.chooser(window);
        shown(window, "Ferma", 0);
        prova.check(fx(() -> List.of("Ferma", "Vendite").equals(chooser.getItems())),
                "elenco: " + fx(() -> List.copyOf(chooser.getItems())));

        prova.stuck(pipe(ferma), text, "dashboard: scelta di un'altra", () -> chooser.setValue("Vendite"));
        shown(window, "Vendite", 0);

        Spinner<Integer> columns = columns(window);
        prova.stuck(pipe(ferma), text, "dashboard: scelta e poi modifica di quella mostrata", () -> {
            chooser.setValue("Ferma");
            Platform.runLater(() -> columns.getValueFactory().setValue(6));
        });
        settled();
        prova.check(fx(() -> "Vendite".equals(chooser.getValue()) && columns.getValue() == 6),
                "la dashboard scelta prima della modifica l'ha tolta dalla finestra: " + fx(chooser::getValue));

        prova.stuck(pipe(ferma), text, "dashboard: salvataggio", button(window, I18n.t("an.save"))::fire);
        prova.check(await(() -> fx(() -> labeled(window, I18n.t("dash.saved", "Vendite")))), "salvata non si legge");
        prova.check(DashboardStore.read(vendite).columns() == 6, "le colonne nuove non sono nel file");

        prova.stuck(pipe(ferma), text, "dashboard: chiusura mentre legge", () -> chooser.setValue("Ferma"), () -> {
            fx(() -> {
                window.fireEvent(new javafx.stage.WindowEvent(window, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST));
                return null;
            });
            prova.check(fx(() -> !window.isShowing()), "salvata, la finestra si chiude senza domande");
        });
        settled();

        savedAndClosed(pipe(ferma), text, vendite);
        deleted(store, pipe(ferma), text, vendite);
        released(pipe(ferma), text);
        ProvaFile.removePipe(ferma);
    }

    /** «Salva» e subito la chiusura: ciò che si sta scrivendo non è da perdere, quindi non si chiede. */
    private void savedAndClosed(Path ferma, String text, Path vendite) throws Exception {
        ProvaFile.removePipe(ferma);
        fx(() -> DashboardWindow.show(app, profile));
        Stage window = awaitWindow(I18n.t("dash.title"));
        shown(window, "Vendite", 0);
        Spinner<Integer> columns = columns(window);
        prova.stuck(pipe(ferma), text, "dashboard: salvataggio e chiusura", () -> {
            columns.getValueFactory().setValue(5);
            button(window, I18n.t("an.save")).fire();
            window.fireEvent(new javafx.stage.WindowEvent(window, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST));
        }, () -> prova.check(fx(() -> !window.isShowing()), "chiudendo mentre salva chiede se perdere le modifiche"));
        settled();
        prova.check(DashboardStore.read(vendite).columns() == 5, "chiusa mentre salvava, il file non ha la modifica");
    }

    private void deleted(DashboardStore store, Path ferma, String text, Path vendite) throws Exception {
        ProvaFile.removePipe(ferma);
        fx(() -> DashboardWindow.show(app, profile));
        Stage window = awaitWindow(I18n.t("dash.title"));
        shown(window, "Vendite", 0);
        prova.stuck(pipe(ferma), text, "dashboard: eliminazione", () -> {
            Platform.runLater(() -> ((Button) ((DialogPane) ProvaFile.window(I18n.t("an.delete")).getScene().getRoot())
                    .lookupButton(ButtonType.OK)).fire());
            button(window, I18n.t("an.delete")).fire();
        });
        shown(window, "Ferma", 0);
        ComboBox<String> chooser = FinestreLenteSmoke.chooser(window);
        prova.check(!Files.exists(vendite) && fx(() -> List.of("Ferma").equals(chooser.getItems())),
                "eliminata, ma nell'elenco c'è " + fx(() -> List.copyOf(chooser.getItems())));
        fx(() -> {
            window.close();
            return null;
        });
        settled();
    }

    /** Una finestra chiusa mentre il file è fermo non resta in memoria ad aspettarlo. */
    private void released(Path ferma, String text) throws Exception {
        WeakReference<DashboardWindow> closed = fx(() -> new WeakReference<>(DashboardWindow.show(app, null)));
        awaitWindow(I18n.t("dash.title"));
        // Senza una variabile: la finestra la terrebbe la prova.
        fx(() -> {
            ProvaFile.window(I18n.t("dash.title")).close();
            return null;
        });
        prova.check(await(() -> {
            System.gc();
            ProvaFile.sleep(0.2);
            return closed.get() == null;
        }), "una dashboard chiusa resta in memoria finché il file è fermo");
        prova.stuck(ferma, text, "dashboard: niente", () -> { });
        settled();
    }

    /** Aspetta che la finestra mostri la dashboard con quel nome. */
    private void shown(Stage window, String name, int tiles) throws Exception {
        String status = I18n.t("dash.loaded", name, tiles);
        prova.check(await(() -> fx(() -> labeled(window, status))), "la dashboard «" + name + "» non si mostra");
    }

    private static boolean labeled(Stage window, String text) {
        return ProvaFile.nodes(window.getScene().getRoot()).filter(Labeled.class::isInstance)
                .anyMatch(n -> text.equals(((Labeled) n).getText()));
    }

    /** Finite le letture e le scritture chieste, e le loro risposte sul thread JavaFX. */
    private void settled() throws Exception {
        prova.check(app.writes().drain(Duration.ofSeconds(30)), "le scritture non finiscono");
        fx(() -> null);
    }

    @SuppressWarnings("unchecked")
    private static Spinner<Integer> columns(Stage window) throws Exception {
        return fx(() -> (Spinner<Integer>) ProvaFile.nodes(window.getScene().getRoot())
                .filter(n -> n instanceof Spinner<?> && I18n.t("dash.columns").equals(n.getAccessibleText()))
                .findFirst().orElseThrow());
    }

    private static Button button(Stage window, String text) {
        return ProvaFile.button(window, Button.class, text);
    }

    // ------------------------------------------------------------------ preferenze

    private void preferences() throws Exception {
        Path execution = config.resolve("execution.json");
        Path writing = config.resolve("scrittura.json");
        prova.check(!Files.exists(execution) && !Files.exists(writing), "i file delle preferenze ci sono già");
        Platform.runLater(() -> PreferencesDialog.show(app));
        Button ok = awaitOk(I18n.t("prefs.title"));
        Stage window = awaitWindow(I18n.t("prefs.title"));
        fx(() -> {
            // Il contenuto di una pagina a scorrimento non aperta non è nella scena: si passa dalla sezione.
            Labeled vim = ProvaFile.nodes(window.getScene().getRoot())
                    .filter(PreferencesSections.class::isInstance)
                    .flatMap(p -> ((PreferencesSections) p).all().stream())
                    .filter(s -> I18n.t("writing.prefs.title").equals(s.title()))
                    .flatMap(s -> ProvaFile.nodes(((javafx.scene.control.ScrollPane) s.content()).getContent()))
                    .filter(CheckBox.class::isInstance).map(CheckBox.class::cast)
                    .filter(b -> I18n.t("writing.prefs.vim").equals(b.getText())).findFirst().orElseThrow();
            ((CheckBox) vim).setSelected(true);
            return null;
        });
        try (FileFermo first = new FileFermo(app.writes(), execution);
                FileFermo second = new FileFermo(app.writes(), writing)) {
            prova.responsive("preferenze: «OK»", ok::fire);
            prova.check(!Files.exists(execution) && !Files.exists(writing),
                    "le preferenze si scrivono senza aspettare il loro turno");
            prova.check(WritingPreferences.load(config).vim(), "le preferenze scelte non valgono subito");
            first.sblocca();
            second.sblocca();
            settled();
        }
        prova.check(new JsonFileStore<>(writing, WritingPreferences.class).read().orElseThrow().vim()
                && new JsonFileStore<>(execution, ExecutionPreferences.class).read().isPresent(),
                "le preferenze non sono nei file");
        WritingPreferences.save(app.writes(), config, WritingPreferences.defaults());
    }

    private void updates() throws Exception {
        String key = Base64.getEncoder().encodeToString(KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
                .getPublic().getEncoded());
        UpdateService service = new UpdateService(new Updater(UpdateConfig.of("https://esempio.invalid/feed.json", key,
                "0.1.0"), PackageKind.PORTABLE, config.resolve("scaricati")), config, Clock.systemUTC());
        prova.check(service.configured(), "la prova degli aggiornamenti non ha un feed");
        AutoUpdateChoice[] choice = new AutoUpdateChoice[1];
        String saved = "{\"autoCheck\":false}";
        prova.stuck(pipe(service.file()), saved, "aggiornamenti: lettura della scelta",
                () -> choice[0] = new AutoUpdateChoice(app.writes(), service));
        CheckBox box = choice[0].node();
        prova.check(await(() -> fx(() -> !box.isDisabled())) && !fx(box::isSelected), "la scelta salvata non arriva");
        ProvaFile.replacePipe(service.file(), saved);
        try (FileFermo fermo = new FileFermo(app.writes(), service.file())) {
            prova.responsive("aggiornamenti: scelta nuova", () -> {
                box.setSelected(true);
                choice[0].save();
            });
            fermo.sblocca();
            settled();
        }
        prova.check(service.autoCheckEnabled(), "la scelta nuova non è nel file");
        AutoUpdateChoice early = fx(() -> {
            AutoUpdateChoice c = new AutoUpdateChoice(app.writes(), service);
            c.save();
            return c;
        });
        settled();
        prova.check(service.autoCheckEnabled() && fx(() -> early.node().isSelected()),
                "«OK» prima della lettura ha cambiato la scelta");
    }

    // ------------------------------------------------------------------ simulazione

    private void simulation() throws Exception {
        Path file = config.resolve("simulation.json");
        String title = I18n.t("simulation.settings.title");
        String before = "{\"model\":\"prova\",\"rowsPerTable\":7,\"seed\":3}";
        prova.stuck(pipe(file), before, "simulazione: apertura",
                () -> SimulationDialog.show(app));
        Button ok = awaitOk(title);
        Stage window = awaitWindow(title);
        TextField model = fx(() -> (TextField) ProvaFile.nodes(window.getScene().getRoot())
                .filter(n -> n instanceof TextField && I18n.t("simulation.settings.model")
                        .equals(n.getAccessibleText())).findFirst().orElseThrow());
        prova.check("prova".equals(fx(model::getText)), "il modello salvato non arriva: " + fx(model::getText));
        ProvaFile.replacePipe(file, before);
        try (FileFermo fermo = new FileFermo(app.writes(), file)) {
            prova.responsive("simulazione: «OK»", () -> {
                model.setText("nuovo");
                ok.fire();
            });
            // Una simulazione chiesta adesso usa già il modello nuovo.
            prova.check("nuovo".equals(SimulationPrefs.load(app).model()), "le impostazioni nuove non valgono subito");
            fermo.sblocca();
            settled();
        }
        SimulationPrefs saved = new JsonFileStore<>(file, SimulationPrefs.class).read().orElseThrow();
        prova.check(saved.equals(new SimulationPrefs("", "nuovo", 7, 3,
                SimulationPrefs.Source.SERVICE)), "nel file c'è " + saved);
        FileTurns.submit(app.writes(), file, () -> Files.deleteIfExists(file)).get();
    }
}
