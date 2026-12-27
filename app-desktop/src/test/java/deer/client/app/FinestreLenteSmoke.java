package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitOk;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.button;
import static deer.client.app.ProvaFile.fx;

import deer.client.analysis.dashboard.Dashboard;
import deer.client.analysis.dashboard.DashboardStore;
import deer.client.app.insight.DashboardWindow;
import deer.client.app.simulation.SimulationDialog;
import deer.client.core.ConnectionProfile;
import deer.client.platform.common.DirectoryResolver;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.stage.Stage;

/**
 * Il modo «finestre-lente»: quanto si ferma il thread JavaFX quando
 * dashboard, preferenze e impostazioni della simulazione stanno su file lenti.
 * La lentezza la mette {@code scripts/slow-open.c} in {@code LD_PRELOAD};
 * senza, il modo dà i tempi di confronto. Passa solo dai comandi e dai
 * pulsanti delle finestre, così misura allo stesso modo il codice di prima.
 */
final class FinestreLenteSmoke {
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final ProvaFile prova = new ProvaFile("finestre-lente");

    FinestreLenteSmoke(AppContext app, MainWindow window, ConnectionProfile profile) {
        this.app = app;
        this.window = window;
        this.profile = profile;
    }

    /** I file, prima che l'applicazione parta: senza file non c'è niente da leggere. */
    static void prepare() throws IOException {
        Path config = DirectoryResolver.resolve().config();
        Files.createDirectories(config);
        Files.writeString(config.resolve("execution.json"), "{\"selectLimit\":500}");
        Files.writeString(config.resolve("scrittura.json"), "{\"acceptKeys\":\"tab\"}");
        Files.writeString(config.resolve("updates.json"), "{}");
        Files.writeString(config.resolve("simulation.json"), "{\"model\":\"prova\",\"rowsPerTable\":5}");
        DashboardStore store = new DashboardStore(config);
        store.save(Dashboard.of("Lenta A", 4, List.of()));
        store.save(Dashboard.of("Lenta B", 4, List.of()));
    }

    void run(Consumer<Boolean> done) {
        prova.run(this::steps, done);
    }

    private void steps() throws Exception {
        Path config = app.platform().directories().config();
        prova.slowdown(config.resolve("prova-simulation.json"));
        prova.measure("primo editor della sessione", () -> window.openEditor(profile, "SELECT 1", false));

        prova.measure("dashboard: apertura", () -> DashboardWindow.show(app, profile));
        Stage dashboards = awaitWindow(I18n.t("dash.title"));
        ComboBox<String> chooser = chooser(dashboards);
        prova.check(await(() -> fx(() -> "Lenta A".equals(chooser.getValue()))), "la dashboard non si apre");
        prova.measure("dashboard: scelta di un'altra", () -> chooser.setValue("Lenta B"));
        prova.measure("dashboard: salvataggio", button(dashboards, I18n.t("an.save"))::fire);
        prova.measure("dashboard: eliminazione", () -> {
            Platform.runLater(() -> ((Button) ((javafx.scene.control.DialogPane) ProvaFile.window(I18n.t("an.delete"))
                    .getScene().getRoot()).lookupButton(javafx.scene.control.ButtonType.OK)).fire());
            button(dashboards, I18n.t("an.delete")).fire();
        });
        prova.check(await(() -> fx(() -> List.of("Lenta A").equals(chooser.getItems()))),
                "la dashboard eliminata è ancora nell'elenco: " + fx(() -> List.copyOf(chooser.getItems())));
        fx(() -> {
            dashboards.close();
            return null;
        });

        prova.measure("preferenze: apertura", () -> PreferencesDialog.show(app));
        prova.measure("preferenze: «OK»", awaitOk(I18n.t("prefs.title"))::fire);
        prova.check(await(() -> Files.readString(config.resolve("execution.json")).contains("longQuerySeconds")
                && Files.readString(config.resolve("scrittura.json")).contains("tabLayout")),
                "le preferenze non sono nei file");

        prova.measure("simulazione: apertura", () -> SimulationDialog.show(app));
        prova.measure("simulazione: «OK»", awaitOk(I18n.t("simulation.settings.title"))::fire);
        prova.check(await(() -> Files.readString(config.resolve("simulation.json")).contains("baseUrl")),
                "le impostazioni della simulazione non sono nel file");
    }

    private static Button button(Stage window, String text) {
        return ProvaFile.button(window, Button.class, text);
    }

    @SuppressWarnings("unchecked")
    static ComboBox<String> chooser(Stage window) throws Exception {
        return fx(() -> (ComboBox<String>) ProvaFile.nodes(window.getScene().getRoot())
                .filter(n -> n instanceof ComboBox<?> && I18n.t("dash.choose").equals(n.getAccessibleText()))
                .findFirst().orElseThrow());
    }
}
