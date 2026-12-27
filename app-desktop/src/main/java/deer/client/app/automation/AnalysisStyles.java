package deer.client.app.automation;

import deer.client.app.Fx;
import java.net.URL;
import javafx.scene.Parent;
import javafx.scene.Scene;

/** Il foglio di stile di analisi e automazione, {@code analysis.css}. */
public final class AnalysisStyles {
    private AnalysisStyles() {}

    /** L'indirizzo del foglio, o {@code null} se manca. */
    public static String url() {
        URL url = AnalysisStyles.class.getResource("/deer/client/app/analysis.css");
        return url == null ? null : url.toExternalForm();
    }

    /** Aggiunge il foglio a un nodo. */
    public static <T extends Parent> T apply(T node) {
        String url = url();
        if (url != null && !node.getStylesheets().contains(url)) {
            node.getStylesheets().add(url);
        }
        return node;
    }

    /** Il tema della finestra principale e il nostro foglio, per una finestra nuova. */
    public static void style(Scene scene) {
        javafx.stage.Window owner = Fx.mainWindow() != null ? Fx.mainWindow() : javafx.stage.Window.getWindows().stream()
                .filter(w -> w.getScene() != null && !w.getScene().getStylesheets().isEmpty()).findFirst()
                .orElse(null);
        if (owner != null && owner.getScene() != null) {
            scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        }
        String url = url();
        if (url != null && !scene.getStylesheets().contains(url)) {
            scene.getStylesheets().add(url);
        }
    }

    /** Un'etichetta che dà il nome al campo, per le tecnologie assistive. */
    public static javafx.scene.control.Label label(String text, javafx.scene.Node field) {
        javafx.scene.control.Label l = new javafx.scene.control.Label(text);
        deer.client.app.ui.A11y.labelled(l, field);
        return l;
    }

    /** Una finestra non modale con il contenuto dato, figlia della finestra principale. */
    public static javafx.stage.Stage window(String title, Parent content, double width, double height) {
        javafx.stage.Stage stage = new javafx.stage.Stage();
        content.getStyleClass().add("tool-window");
        Scene scene = new Scene(content, width, height);
        style(scene);
        stage.setScene(scene);
        stage.setTitle(title);
        if (Fx.mainWindow() != null) {
            stage.initOwner(Fx.mainWindow());
        }
        stage.show();
        return stage;
    }
}
