package deer.client.app.nosql;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.readonly.ReadOnlyNotice;
import deer.client.app.ui.A11y;
import deer.client.db.nosql.WriteGate;
import java.util.Optional;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;

/**
 * Le conferme prima di scrivere: il comando si mostra sempre com'è, e il
 * pulsante predefinito è «Annulla». Un comando pericoloso chiede due
 * conferme, la seconda riscrivendone il nome. Le prove dell'interfaccia ne
 * usano una finta che registra le domande.
 */
public interface NoSqlConfirm {

    /** Una scrittura: vero se l'utente conferma. */
    boolean write(String title, String command);

    /** Un comando pericoloso: vero solo dopo la seconda conferma. */
    boolean dangerous(String commandName, String command);

    /** Una scrittura rifiutata perché la connessione è in sola lettura: lo si dice e basta. */
    void refused(String command);

    /**
     * L'export di una ricerca che si è fermata al limite del modulo: vero per tutti i documenti del filtro, falso
     * per i soli primi {@code limit}, vuoto se l'utente annulla.
     */
    Optional<Boolean> exportAll(int limit);

    /** Le finestre di dialogo vere. */
    static NoSqlConfirm dialogs() {
        return new NoSqlConfirm() {
            @Override
            public boolean write(String title, String command) {
                return ask(Alert.AlertType.CONFIRMATION, title, I18n.t("nosql.confirm.write"), command);
            }

            @Override
            public void refused(String command) {
                // Con l'interruttore globale l'avviso è quello di tutte le altre azioni fermate.
                if (ReadOnlyNotice.blocked("nosql")) {
                    return;
                }
                Fx.error(I18n.t("nosql.readOnlyTitle"), I18n.t("nosql.readOnlyText", command));
            }

            @Override
            public Optional<Boolean> exportAll(int limit) {
                ButtonType all = new ButtonType(I18n.t("nosql.doc.exportAll"), ButtonBar.ButtonData.YES);
                ButtonType first = new ButtonType(I18n.t("nosql.doc.exportFirst", limit), ButtonBar.ButtonData.NO);
                Alert alert = new Alert(Alert.AlertType.CONFIRMATION, I18n.t("nosql.doc.exportScopeText", limit), all,
                        first, ButtonType.CANCEL);
                alert.initOwner(Fx.owner());
                alert.setTitle(I18n.t("nosql.doc.export"));
                alert.setHeaderText(I18n.t("nosql.doc.exportScope"));
                return alert.showAndWait().filter(b -> b == all || b == first).map(b -> b == all);
            }

            @Override
            public boolean dangerous(String commandName, String command) {
                if (!ask(Alert.AlertType.WARNING, I18n.t("nosql.confirm.dangerTitle", commandName),
                        I18n.t("nosql.confirm.danger"), command)) {
                    return false;
                }
                Alert second = new Alert(Alert.AlertType.WARNING, "", ButtonType.OK, ButtonType.CANCEL);
                second.initOwner(Fx.owner());
                second.setTitle(I18n.t("nosql.confirm.dangerTitle", commandName));
                second.setHeaderText(I18n.t("nosql.confirm.typeName", commandName));
                TextField typed = A11y.name(new TextField(), I18n.t("nosql.confirm.typeName", commandName));
                second.getDialogPane().setContent(new VBox(8, new Label(I18n.t("nosql.confirm.second")), typed));
                defaultCancel(second);
                Fx.focusOnShow(second, typed);
                Optional<ButtonType> answer = second.showAndWait();
                return answer.isPresent() && answer.get() == ButtonType.OK
                        && WriteGate.secondConfirmation(commandName, typed.getText());
            }
        };
    }

    private static boolean ask(Alert.AlertType type, String title, String text, String command) {
        Alert alert = new Alert(type, "", ButtonType.OK, ButtonType.CANCEL);
        alert.initOwner(Fx.owner());
        alert.setTitle(title);
        alert.setHeaderText(title);
        TextArea area = A11y.name(new TextArea(command), I18n.t("nosql.confirm.command"));
        area.setEditable(false);
        area.setWrapText(true);
        area.setPrefRowCount(Math.min(14, Math.max(3, command.split("\n").length + 1)));
        area.getStyleClass().add("feature-code");
        alert.getDialogPane().setContent(new VBox(8, new Label(text), area));
        defaultCancel(alert);
        Optional<ButtonType> answer = alert.showAndWait();
        return answer.isPresent() && answer.get() == ButtonType.OK;
    }

    private static void defaultCancel(Alert alert) {
        ((Button) alert.getDialogPane().lookupButton(ButtonType.OK)).setDefaultButton(false);
        ((Button) alert.getDialogPane().lookupButton(ButtonType.CANCEL)).setDefaultButton(true);
    }
}
