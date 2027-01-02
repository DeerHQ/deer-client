package deer.client.app.admin;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.time.LocalDate;
import java.util.concurrent.CompletableFuture;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** La nota di un piano fissato: motivo, misure e data del controllo. */
public final class PlanNoteDialog {
    /** Fra quanti giorni si ricontrolla un piano, se non si sceglie altro. */
    static final int REVIEW_DAYS = 90;

    private final TextArea reason = A11y.name(new TextArea(), I18n.t("plans.note.reason"));
    private final TextArea measures = A11y.name(new TextArea(), I18n.t("plans.note.measures"));
    private final DatePicker review = A11y.name(new DatePicker(), I18n.t("plans.note.review"));
    private final Button save = new Button(I18n.t("plans.note.save"));
    private final Stage stage;

    private PlanNoteDialog(PlanNotes notes, PlanNotes.Note note, Runnable saved) {
        reason.setText(note.reason());
        reason.setPrefRowCount(4);
        reason.setWrapText(true);
        measures.setText(note.measures());
        measures.setPrefRowCount(3);
        measures.setWrapText(true);
        review.setValue(note.review());
        Button close = new Button(I18n.t("admin.run.close"));
        close.setCancelButton(true);
        save.setDefaultButton(true);
        HBox buttons = new HBox(8, save, close);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        VBox root = new VBox(6, new Label(I18n.t("plans.note.reason")), reason,
                new Label(I18n.t("plans.note.measures")), measures, new Label(I18n.t("plans.note.review")), review,
                buttons);
        root.setPadding(new Insets(12));
        this.stage = AdminWindows.open(I18n.t("plans.note.title"), root, 520, 420);
        close.setOnAction(e -> stage.hide());
        save.setOnAction(e -> {
            PlanNotes.Note written = new PlanNotes.Note(note.connectionId(), note.queryId(), note.planId(),
                    reason.getText().strip(), measures.getText().strip(), note.created(), review.getValue(),
                    note.query());
            save.setDisable(true);
            Fx.on(CompletableFuture.runAsync(() -> notes.save(written)), done -> {
                stage.hide();
                saved.run();
            }, error -> {
                save.setDisable(false);
                Fx.error(I18n.t("plans.note.title"), Fx.message(error));
            });
        });
    }

    /** Apre la nota; {@code saved} gira sul thread JavaFX dopo il salvataggio. */
    public static PlanNoteDialog show(PlanNotes notes, PlanNotes.Note note, Runnable saved) {
        return new PlanNoteDialog(notes, note, saved);
    }

    /** Una nota nuova, con la data del controllo già proposta. */
    public static PlanNotes.Note blank(String connection, String queryId, String planId, String measures,
            String query) {
        LocalDate today = LocalDate.now();
        return new PlanNotes.Note(connection, queryId, planId, "", measures, today, today.plusDays(REVIEW_DAYS), query);
    }

    /** La finestra, per le prove. */
    public Stage stage() {
        return stage;
    }
}
