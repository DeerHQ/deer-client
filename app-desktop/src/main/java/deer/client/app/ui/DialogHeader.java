package deer.client.app.ui;

import javafx.geometry.Pos;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * L'intestazione di un dialogo: a sinistra l'icona in un riquadro tinto
 * d'accento, accanto il titolo e una riga che spiega che cosa si fa. Il
 * testo dell'intestazione resta anche in {@link Dialog#setHeaderText}, per
 * chi legge il dialogo con un lettore di schermo.
 */
public final class DialogHeader {
    private DialogHeader() {}

    /**
     * Mette l'intestazione nel dialogo.
     *
     * @param dialog il dialogo
     * @param icon l'icona
     * @param title il titolo
     * @param subtitle la riga sotto il titolo, o {@code null}
     */
    public static void install(Dialog<?> dialog, Icon icon, String title, String subtitle) {
        dialog.setHeaderText(title);
        dialog.setGraphic(null);
        StackPane badge = new StackPane(Icons.get(icon, 20));
        badge.getStyleClass().add("dialog-header-icon");
        Label heading = new Label(title);
        heading.getStyleClass().add("dialog-title");
        VBox texts = new VBox(2, heading);
        texts.setAlignment(Pos.CENTER_LEFT);
        if (subtitle != null && !subtitle.isBlank()) {
            Label sub = new Label(subtitle);
            sub.getStyleClass().add("dialog-subtitle");
            sub.setWrapText(true);
            texts.getChildren().add(sub);
        }
        HBox header = new HBox(12, badge, texts);
        header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("dialog-header");
        dialog.getDialogPane().setHeader(header);
    }
}
