package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.VBox;

/**
 * La finestra di un errore inatteso: che cosa è successo, il dettaglio con
 * la pila e «Salva rapporto», che scrive il rapporto di diagnostica dove
 * sceglie l'utente. Nulla parte da solo verso la rete. Se arrivano altri
 * errori mentre la finestra è aperta, si aggiungono al dettaglio invece di
 * aprire una finestra per ognuno.
 */
public final class CrashDialog {
    private static TextArea openDetails;
    private static Dialog<ButtonType> open;

    private CrashDialog() {}

    /** Mostra l'errore; va chiamato sul thread dell'interfaccia. */
    public static void show(AppContext app, Throwable error) {
        String trace = Diagnostics.stackTrace(error);
        if (openDetails != null) {
            openDetails.appendText("\n\n" + trace);
            return;
        }
        Label text = new Label(I18n.t("crash.text", Fx.message(error)));
        text.setWrapText(true);
        text.setMaxWidth(620);
        TextArea details = new TextArea(trace);
        details.setEditable(false);
        details.setPrefRowCount(14);
        details.setPrefColumnCount(90);
        details.getStyleClass().add("output");
        Label privacy = new Label(I18n.t("crash.privacy"));
        privacy.setWrapText(true);
        privacy.setMaxWidth(620);
        privacy.getStyleClass().add("prefs-hint");
        ButtonType save = new ButtonType(I18n.t("crash.save"), ButtonBar.ButtonData.LEFT);
        ButtonType copy = new ButtonType(I18n.t("crash.copy"), ButtonBar.ButtonData.LEFT);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("app.unexpected"));
        dialog.setHeaderText(I18n.t("app.unexpected"));
        dialog.setGraphic(Icons.get(Icon.INFO, 24));
        dialog.setResizable(true);
        dialog.getDialogPane().setContent(new VBox(10, text, details, privacy));
        dialog.getDialogPane().getButtonTypes().addAll(save, copy, ButtonType.CLOSE);
        dialog.getDialogPane().getStyleClass().add("crash-dialog");
        // Salva e Copia non chiudono la finestra.
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            Diagnostics.save(app, error, dialog.getDialogPane().getScene().getWindow());
        });
        dialog.getDialogPane().lookupButton(copy).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            e.consume();
            ClipboardContent c = new ClipboardContent();
            c.putString(details.getText());
            Clipboard.getSystemClipboard().setContent(c);
        });
        openDetails = details;
        open = dialog;
        dialog.setOnHidden(e -> {
            openDetails = null;
            open = null;
        });
        // Non modale nel senso di showAndWait: l'errore può arrivare durante un'animazione o un layout.
        dialog.show();
    }

    /** Chiude la finestra se è aperta: per le prove. */
    public static void closeIfOpen() {
        if (open != null) {
            open.close();
        }
    }

    /** Vero se la finestra è aperta: per le prove. */
    public static boolean isOpen() {
        return openDetails != null;
    }
}
