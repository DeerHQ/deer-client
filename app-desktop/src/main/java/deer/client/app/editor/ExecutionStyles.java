package deer.client.app.editor;

import deer.client.app.Fx;
import java.net.URL;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Dialog;

/** Il foglio di stile dell'esecuzione, per i pannelli e le finestre di questo blocco. */
final class ExecutionStyles {
    private ExecutionStyles() {}

    /** @return l'indirizzo di {@code execution.css}, o {@code null} se manca */
    static String url() {
        URL url = ExecutionStyles.class.getResource("/deer/client/app/execution.css");
        return url == null ? null : url.toExternalForm();
    }

    /** Aggiunge il foglio di stile a un nodo. */
    static <T extends Parent> T apply(T node) {
        String url = url();
        if (url != null && !node.getStylesheets().contains(url)) {
            node.getStylesheets().add(url);
        }
        return node;
    }

    /** Dà a una finestra nuova i fogli di stile della finestra principale (il tema) e il nostro. */
    static void style(Scene scene) {
        if (Fx.owner() != null && Fx.owner().getScene() != null) {
            scene.getStylesheets().addAll(Fx.owner().getScene().getStylesheets());
        }
        String url = url();
        if (url != null && !scene.getStylesheets().contains(url)) {
            scene.getStylesheets().add(url);
        }
    }

    /** Dà al dialogo il proprietario, il tema della finestra principale e il nostro foglio. */
    static void style(Dialog<?> dialog) {
        if (Fx.owner() != null) {
            dialog.initOwner(Fx.owner());
            if (Fx.owner().getScene() != null) {
                dialog.getDialogPane().getStylesheets().addAll(Fx.owner().getScene().getStylesheets());
            }
        }
        apply(dialog.getDialogPane());
    }
}
