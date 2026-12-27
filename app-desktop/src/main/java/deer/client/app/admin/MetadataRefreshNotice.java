package deer.client.app.admin;

import deer.client.app.Fx;
import deer.client.app.I18n;
import javafx.animation.PauseTransition;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Popup;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * «Aggiorna i metadati»: dopo un'istruzione DDL eseguita nell'editor, un
 * avviso non modale in basso a destra propone di rileggere il ramo del
 * navigator che è cambiato. Non ruba il fuoco e sparisce da solo dopo
 * qualche secondo; un avviso nuovo prende il posto del precedente.
 */
public final class MetadataRefreshNotice {
    private static Popup showing;
    private static Runnable pending;
    private static int offered;

    private MetadataRefreshNotice() {}

    /** Quanti avvisi si sono proposti, per le prove. */
    public static int offeredCount() {
        return offered;
    }

    /** Esegue l'aggiornamento proposto dall'ultimo avviso, come il suo pulsante; per le prove. */
    public static boolean acceptPending() {
        Runnable r = pending;
        hide();
        if (r != null) {
            r.run();
            return true;
        }
        return false;
    }

    /**
     * Propone l'aggiornamento.
     *
     * @param what che cosa è cambiato, per il testo: la connessione e lo schema
     * @param refresh rilegge il ramo, sul thread JavaFX
     */
    public static void offer(String what, Runnable refresh) {
        offered++;
        pending = refresh;
        Window owner = Fx.mainWindow();
        if (owner == null || !owner.isShowing()) {
            return;
        }
        if (showing != null) {
            showing.hide();
        }
        Label head = new Label(I18n.t("admin.notice.title"));
        head.getStyleClass().add("exec-toast-title");
        Label body = new Label(I18n.t("admin.notice.text", what));
        body.setWrapText(true);
        body.setMaxWidth(360);
        Button apply = new Button(I18n.t("admin.notice.refresh"));
        apply.setFocusTraversable(false);
        apply.setOnAction(e -> acceptPending());
        Button close = new Button(I18n.t("admin.run.close"));
        close.setFocusTraversable(false);
        close.setOnAction(e -> hide());
        HBox buttons = new HBox(8, apply, close);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        VBox box = new VBox(6, head, body, buttons);
        box.getStyleClass().add("exec-toast");
        if (owner.getScene() != null) {
            box.getStylesheets().addAll(owner.getScene().getStylesheets());
        }
        box.setAccessibleText(I18n.t("admin.notice.title") + ". " + body.getText());
        Popup popup = new Popup();
        popup.getContent().add(box);
        popup.setAutoHide(false);
        popup.show(owner);
        popup.setX(owner.getX() + owner.getWidth() - popup.getWidth() - 24);
        popup.setY(owner.getY() + owner.getHeight() - popup.getHeight() - 48);
        showing = popup;
        PauseTransition life = new PauseTransition(Duration.seconds(12));
        life.setOnFinished(e -> {
            if (showing == popup) {
                hide();
            }
        });
        life.play();
    }

    private static void hide() {
        if (showing != null) {
            showing.hide();
            showing = null;
        }
        pending = null;
    }
}
