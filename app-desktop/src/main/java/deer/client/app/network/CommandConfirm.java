package deer.client.app.network;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionCommand;
import deer.client.core.ConnectionProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;

/**
 * Prima di eseguire un comando della shell di una connessione, ne mostra il
 * testo e chiede conferma: la prima volta, e di nuovo dopo ogni modifica. Il
 * sì si ricorda con l'impronta del testo in
 * {@link deer.client.connections.CommandApprovals}, fuori dal profilo: un
 * comando arrivato con un file importato si chiede sempre. Il pulsante
 * predefinito è «Annulla».
 */
public final class CommandConfirm {
    private CommandConfirm() {}

    /** Un comando del profilo che l'utente non ha ancora approvato così com'è. */
    public record Pending(ConnectionCommand.Kind kind, String command) {}

    /** I comandi del profilo ancora da approvare, nell'ordine in cui si eseguono. */
    public static List<Pending> pending(AppContext app, ConnectionProfile profile) {
        List<Pending> out = new ArrayList<>();
        for (ConnectionCommand.Kind kind : List.of(ConnectionCommand.Kind.BEFORE_CONNECT,
                ConnectionCommand.Kind.PASSWORD, ConnectionCommand.Kind.AFTER_DISCONNECT)) {
            ConnectionCommand c = profile.options().hooks().get(kind);
            if (c.present() && !app.commandApprovals().approved(kind, profile.id(), c.command())) {
                out.add(new Pending(kind, c.command()));
            }
        }
        return out;
    }

    /**
     * Come {@link #ensure}, da ogni thread; subito se non c'è niente da chiedere.
     *
     * @param wanted se serve ancora: a un'apertura annullata non si chiede
     */
    public static CompletableFuture<Boolean> approved(AppContext app, ConnectionProfile profile,
            BooleanSupplier wanted) {
        return pending(app, profile).isEmpty() ? CompletableFuture.completedFuture(true)
                : app.questions().ask(() -> wanted.getAsBoolean() && ensure(app, profile));
    }

    /**
     * Chiede, sul thread dell'interfaccia, ogni comando non ancora approvato.
     *
     * @return falso se l'utente ne ha rifiutato uno: la connessione non si apre
     */
    public static boolean ensure(AppContext app, ConnectionProfile profile) {
        for (Pending p : pending(app, profile)) {
            Dialog<ButtonType> dialog = build(profile.name(), p);
            Optional<ButtonType> answer = dialog.showAndWait();
            if (answer.isEmpty() || answer.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) {
                return false;
            }
            app.commandApprovals().approve(p.kind(), profile.id(), p.command());
            app.saveApprovals();
        }
        return true;
    }

    /** Il nome di un uso, per l'interfaccia. */
    public static String label(ConnectionCommand.Kind kind) {
        return switch (kind) {
            case BEFORE_CONNECT -> I18n.t("conn.cmd.before");
            case AFTER_DISCONNECT -> I18n.t("conn.cmd.after");
            case PASSWORD -> I18n.t("conn.cmd.password");
        };
    }

    /** La finestra della domanda, non ancora mostrata: «Annulla» è il predefinito. */
    public static Dialog<ButtonType> build(String connection, Pending p) {
        ButtonType run = new ButtonType(I18n.t("conn.cmd.approve"), ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType(I18n.t("conn.cmd.refuse"), ButtonBar.ButtonData.CANCEL_CLOSE);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("conn.cmd.confirmTitle"));
        dialog.setHeaderText(I18n.t("conn.cmd.confirmHeader", connection, label(p.kind())));
        TextArea text = new TextArea(p.command());
        text.setEditable(false);
        text.setWrapText(true);
        text.setPrefRowCount(4);
        text.setPrefColumnCount(60);
        text.setId("cmd-confirm-text");
        text.setAccessibleText(I18n.t("conn.cmd.confirmText"));
        Label warn = new Label(I18n.t("conn.cmd.confirmWarning"));
        warn.setWrapText(true);
        warn.setMaxWidth(520);
        dialog.getDialogPane().setContent(new VBox(8, warn, text));
        dialog.getDialogPane().getButtonTypes().addAll(cancel, run);
        ((javafx.scene.control.Button) dialog.getDialogPane().lookupButton(cancel)).setDefaultButton(true);
        ((javafx.scene.control.Button) dialog.getDialogPane().lookupButton(run)).setDefaultButton(false);
        dialog.setResizable(true);
        return dialog;
    }
}
