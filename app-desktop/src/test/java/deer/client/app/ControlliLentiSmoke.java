package deer.client.app;

import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;

import deer.client.ai.AiConfig;
import deer.client.ai.ProviderPreset;
import deer.client.app.ai.AiPreferencesPage;
import deer.client.app.ai.AiSettings;
import deer.client.app.automation.Automation;
import deer.client.app.tools.DriverManagerDialog;
import deer.client.app.tools.ImportFromToolDialog;
import deer.client.platform.common.DirectoryResolver;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.stage.Stage;

/**
 * Il modo «controlli-lenti»: quanto si ferma il thread JavaFX quando
 * controllare se un file c'è è lento. La lentezza la mette
 * {@code scripts/slow-open.c} in {@code LD_PRELOAD} con {@code DEER_SLOW_STAT};
 * senza, il modo dà i tempi di confronto. Passa solo da ciò che c'era anche
 * prima, così misura allo stesso modo il codice di prima.
 */
final class ControlliLentiSmoke {
    private final AppContext app;
    private final Stage stage;
    private final ProvaFile prova = new ProvaFile("controlli-lenti");

    ControlliLentiSmoke(AppContext app, Stage stage) {
        this.app = app;
        this.stage = stage;
    }

    /** I file, prima che l'applicazione parta. */
    static void prepare() throws IOException {
        Path config = DirectoryResolver.resolve().config();
        Files.createDirectories(config);
        Files.writeString(config.resolve("jdbc-trace.json"), "{\"format\":1,\"enabled\":[],\"toFile\":false}");
    }

    void run(Consumer<Boolean> done) {
        prova.run(this::steps, done);
    }

    private void steps() throws Exception {
        prova.slowdown(app.platform().directories().config().resolve("prova-jdbc-trace.json"));
        prova.measure("avvio: pianificatore e traccia JDBC", () -> Automation.start(app));

        MenuItem about = item(I18n.t("menu.about"));
        prova.measure("«Informazioni»", about::fire);
        Stage info = awaitWindow(I18n.t("menu.about"));
        fx(() -> {
            ((javafx.scene.control.Button) ((DialogPane) info.getScene().getRoot()).lookupButton(ButtonType.OK)).fire();
            return null;
        });

        prova.measure("gestione dei driver: apertura", () -> DriverManagerDialog.show(app));
        close(I18n.t("tools.drivers.title"));
        prova.measure("importazione da un altro programma: apertura",
                () -> ImportFromToolDialog.open(app, () -> { }, "dbeaver", null));
        close(I18n.t("importTool.title"));

        fx(() -> {
            try {
                AiSettings.save(app, AiConfig.of(ProviderPreset.DEER_AI, "", ""));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return null;
        });
        prova.measure("modello sul computer: riquadro nelle preferenze AI", () -> {
            Stage prefs = new Stage();
            prefs.setTitle("preferenze AI");
            prefs.setScene(new Scene((Parent) new AiPreferencesPage(app).node(), 720, 520));
            prefs.show();
        });
        close("preferenze AI");
    }

    private static void close(String title) throws Exception {
        Stage window = awaitWindow(title);
        fx(() -> {
            window.close();
            return null;
        });
    }

    private MenuItem item(String text) throws Exception {
        return fx(() -> ((MenuBar) stage.getScene().getRoot().lookup(".menu-bar")).getMenus().stream()
                .flatMap(ControlliLentiSmoke::items).filter(i -> text.equals(i.getText())).findFirst().orElseThrow());
    }

    private static Stream<MenuItem> items(MenuItem item) {
        return item instanceof Menu menu ? List.copyOf(menu.getItems()).stream().flatMap(ControlliLentiSmoke::items)
                : Stream.of(item);
    }
}
