package deer.client.app;

import deer.client.core.ConnectionProfile;
import java.util.List;
import java.util.stream.Collectors;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;

/**
 * Nella barra di stato, mentre una connessione si apre: il nome del profilo e
 * un pulsante «Annulla» (anche con Esc quando ha il fuoco), che chiude ciò che
 * si era aperto a metà e lascia il profilo pronto per riprovare.
 */
final class ConnectingIndicator extends HBox {
    private final AppContext app;
    private final Label label = new Label();
    private final Button cancel = new Button(I18n.t("connect.cancel"));
    private final java.util.function.Consumer<String> listener = id -> update();

    ConnectingIndicator(AppContext app) {
        super(6);
        this.app = app;
        getStyleClass().add("connecting-indicator");
        setAlignment(Pos.CENTER_LEFT);
        ProgressIndicator spinner = new ProgressIndicator();
        spinner.setPrefSize(14, 14);
        spinner.setMaxSize(14, 14);
        cancel.getStyleClass().add("small-button");
        cancel.setOnAction(e -> app.sessions().cancelAllConnects());
        cancel.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                app.sessions().cancelAllConnects();
                e.consume();
            }
        });
        getChildren().addAll(spinner, label, cancel);
        app.sessions().addListener(listener);
        update();
    }

    /** La finestra si chiude: l'indicatore smette di ascoltare le sessioni. */
    void dispose() {
        app.sessions().removeListener(listener);
    }

    /** Il testo mostrato, per le prove. */
    String text() {
        return isVisible() ? label.getText() : "";
    }

    /** Annulla come il pulsante, per le prove. */
    void fire() {
        cancel.fire();
    }

    private void update() {
        List<ConnectionProfile> busy = app.sessions().connecting();
        boolean on = !busy.isEmpty();
        setVisible(on);
        setManaged(on);
        String names = busy.stream().map(ConnectionProfile::name).collect(Collectors.joining(", "));
        label.setText(on ? I18n.t("connect.inProgress", names) : "");
        cancel.setTooltip(on ? new Tooltip(I18n.t("connect.cancelHint", names)) : null);
    }
}
