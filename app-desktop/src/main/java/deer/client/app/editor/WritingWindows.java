package deer.client.app.editor;

import deer.client.app.Fx;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

/** Le finestre della scrittura (confronto, ricerca negli script, preferite): non modali, con lo stile dell'app. */
final class WritingWindows {
    private WritingWindows() {}

    /**
     * Apre una finestra figlia di quella principale.
     *
     * @param title il titolo
     * @param content il contenuto
     * @param width la larghezza
     * @param height l'altezza
     * @return la finestra, già mostrata
     */
    static Stage open(String title, Parent content, double width, double height) {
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
