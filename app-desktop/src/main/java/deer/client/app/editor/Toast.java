package deer.client.app.editor;

import deer.client.app.Fx;
import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.animation.SequentialTransition;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.stage.Popup;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Un avviso breve nell'angolo in basso a destra della finestra principale,
 * che sparisce da solo dopo qualche secondo. Non ruba il fuoco. Ogni avviso
 * resta anche nel centro notifiche della barra di stato.
 */
public final class Toast {
    private static Popup showing;
    private static int shown;

    private Toast() {}

    /** @return quanti avvisi si sono mostrati da quando l'applicazione è partita, per le prove */
    static int shownCount() {
        return shown;
    }

    /**
     * Mostra un avviso.
     *
     * @param title la prima riga, in grassetto
     * @param text il testo
     */
    public static void show(String title, String text) {
        deer.client.app.automation.Notifications.add(deer.client.app.automation.Notifications.Level.INFO, title,
                text);
        popup(title, text);
    }

    /**
     * Mostra l'avviso senza registrarlo nel centro notifiche, per chi lo ha
     * già registrato con il suo livello, o per un esito che si vede già dov'è
     * avvenuto.
     */
    public static void popup(String title, String text) {
        Window owner = Fx.mainWindow();
        shown++;
        if (owner == null || !owner.isShowing()) {
            return;
        }
        if (showing != null) {
            showing.hide();
        }
        Label head = new Label(title);
        head.getStyleClass().add("exec-toast-title");
        Label body = new Label(text);
        body.setWrapText(true);
        body.setMaxWidth(380);
        VBox box = new VBox(4, head, body);
        box.getStyleClass().add("exec-toast");
        if (owner.getScene() != null) {
            box.getStylesheets().addAll(owner.getScene().getStylesheets());
        }
        ExecutionStyles.apply(box);
        box.setAccessibleText(title + ". " + text);
        Popup popup = new Popup();
        popup.getContent().add(box);
        popup.setAutoHide(false);
        popup.show(owner);
        popup.setX(owner.getX() + owner.getWidth() - popup.getWidth() - 24);
        popup.setY(owner.getY() + owner.getHeight() - popup.getHeight() - 48);
        showing = popup;
        FadeTransition out = new FadeTransition(Duration.millis(400), box);
        out.setFromValue(1);
        out.setToValue(0);
        if (deer.client.app.ui.Theme.reducedMotion()) {
            out.setDuration(Duration.millis(1));
        }
        SequentialTransition life = new SequentialTransition(new PauseTransition(Duration.seconds(5)), out);
        life.setOnFinished(e -> {
            popup.hide();
            if (showing == popup) {
                showing = null;
            }
        });
        box.setOnMouseClicked(e -> {
            life.stop();
            popup.hide();
        });
        life.play();
    }
}
