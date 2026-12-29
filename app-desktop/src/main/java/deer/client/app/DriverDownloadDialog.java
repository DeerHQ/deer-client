package deer.client.app;

import deer.client.app.ui.ActiveWindow;
import deer.client.db.DatabasePlugin;
import deer.client.db.MavenArtifact;
import java.text.NumberFormat;
import java.util.concurrent.atomic.AtomicReference;
import javafx.concurrent.Task;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;

/**
 * Il driver di un database non viene distribuito: lo si scarica solo dopo
 * che l'utente ha visto da dove arriva e con quale licenza.
 */
public final class DriverDownloadDialog {
    private DriverDownloadDialog() {}

    /** Il testo del consenso, usato anche per scaricare di nuovo dalla gestione driver. */
    public static String consentText(DatabasePlugin plugin, MavenArtifact artifact) {
        NumberFormat sizeFormat = NumberFormat.getNumberInstance(I18n.locale());
        sizeFormat.setMaximumFractionDigits(1);
        return I18n.t("driver.consent", PluginNames.of(plugin), artifact.coordinates(), artifact.license(),
                artifact.licenseUrl(), sizeFormat.format(artifact.size() / (1024.0 * 1024)));
    }

    public static boolean run(AppContext app, DatabasePlugin plugin, MavenArtifact artifact) {
        if (!Fx.confirm(I18n.t("driver.title", PluginNames.of(plugin)), consentText(plugin, artifact))) {
            return false;
        }
        ProgressBar bar = new ProgressBar(0);
        bar.setPrefWidth(360);
        Label label = new Label(artifact.fileName());
        Stage stage = new Stage();
        stage.initOwner(Fx.owner());
        stage.initModality(Modality.APPLICATION_MODAL);
        stage.setTitle(I18n.t("driver.downloading"));
        ActiveWindow.closesItself(stage);
        stage.setScene(new javafx.scene.Scene(new VBox(10, label, bar), 400, 90));
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws Exception {
                app.drivers().download(artifact, n -> updateProgress(n, Math.max(1, artifact.size())));
                return null;
            }
        };
        bar.progressProperty().bind(task.progressProperty());
        task.setOnSucceeded(e -> stage.close());
        task.setOnFailed(e -> {
            failure.set(task.getException());
            stage.close();
        });
        app.background().execute(task);
        stage.showAndWait();
        if (failure.get() != null) {
            Fx.error(I18n.t("driver.failed"), failure.get());
            return false;
        }
        if (!task.isDone()) {
            task.cancel();
            return false;
        }
        done(PluginNames.of(plugin), artifact.fileName()).show();
        return true;
    }

    /** L'avviso a fine scarico, con titolo e intestazione dell'app: senza, JavaFX mette i suoi. */
    static Alert done(String pluginName, String fileName) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION, I18n.t("driver.done", fileName), ButtonType.OK);
        alert.setTitle(I18n.t("driver.title", pluginName));
        alert.setHeaderText(alert.getTitle());
        return alert;
    }
}
