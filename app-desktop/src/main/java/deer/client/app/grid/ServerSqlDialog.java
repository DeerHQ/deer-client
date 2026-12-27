package deer.client.app.grid;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.function.BiPredicate;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;

/**
 * Mostra l'SQL che l'analisi dei risultati sta per eseguire sul server e
 * chiede se eseguirlo. È solo lettura, ma chi lavora deve vedere che cosa
 * arriva al database prima che ci arrivi.
 */
public final class ServerSqlDialog {
    /**
     * Chi decide: la finestra vera, o, nelle prove, una risposta già scritta.
     * Riceve il titolo e l'SQL.
     */
    private static BiPredicate<String, String> confirmer = ServerSqlDialog::ask;

    private ServerSqlDialog() {}

    /** Vero se l'utente sceglie di eseguire l'SQL. */
    public static boolean confirm(String title, String sql) {
        return confirmer.test(title, sql);
    }

    /** Sostituisce la conferma: per le prove automatiche dell'interfaccia. {@code null} rimette la finestra. */
    public static void setConfirmer(BiPredicate<String, String> c) {
        confirmer = c == null ? ServerSqlDialog::ask : c;
    }

    private static boolean ask(String title, String sql) {
        Dialog<ButtonType> d = new Dialog<>();
        d.initOwner(Fx.owner());
        d.setTitle(title);
        d.setHeaderText(title);
        TextArea area = A11y.name(new TextArea(sql), I18n.t("grid.server.sql"));
        area.setEditable(false);
        area.setWrapText(false);
        area.setPrefRowCount(Math.min(18, Math.max(5, sql.split("\n").length + 1)));
        area.setPrefColumnCount(70);
        area.getStyleClass().add("sql-preview");
        Label note = new Label(I18n.t("grid.server.note"));
        note.setWrapText(true);
        d.getDialogPane().setContent(new VBox(8, note, area));
        ButtonType run = new ButtonType(I18n.t("grid.server.run"), ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().setAll(run, ButtonType.CANCEL);
        d.getDialogPane().getStyleClass().add("grid-dialog");
        return d.showAndWait().filter(b -> b == run).isPresent();
    }
}
