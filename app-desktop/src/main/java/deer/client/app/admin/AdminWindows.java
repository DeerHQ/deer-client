package deer.client.app.admin;

import deer.client.app.Fx;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

/** Le finestre dell'amministrazione: non modali, con lo stile della finestra principale. */
public final class AdminWindows {
    private AdminWindows() {}

    public static Stage open(String title, Parent content, double width, double height) {
        Stage stage = new Stage();
        content.getStyleClass().add("tool-window");
        Scene scene = new Scene(content, width, height);
        if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
        }
        stage.setScene(scene);
        stage.setTitle(title);
        if (Fx.mainWindow() != null) {
            stage.initOwner(Fx.mainWindow());
        }
        stage.show();
        return stage;
    }
}
