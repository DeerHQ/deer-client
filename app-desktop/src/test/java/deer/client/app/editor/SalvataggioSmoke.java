package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.app.grid.BulkEdit;
import java.util.List;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Popup;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Salvare nella griglia: «Salva» e «Annulla modifiche» sono accesi solo
 * con modifiche, un salvataggio riuscito si dice con un avviso che sparisce da
 * solo, premere due volte «Salva» scrive una volta sola e «Annulla modifiche»
 * si disfa con Ctrl+Z. La connessione è in commit manuale: alla fine si annulla
 * tutto.
 */
final class SalvataggioSmoke {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final ObjectEditorTab tab;
    private final ResultsView view;
    private final List<String> failures;
    private final Runnable then;
    private int toasts;

    /** @param tab la scheda di «clienti», aperta sulla pagina «Dati» con le tre righe della prova */
    SalvataggioSmoke(AppContext app, ConnectionProfile profile, ObjectEditorTab tab, ResultsView view,
            List<String> failures, Runnable then) {
        this.app = app;
        this.profile = profile;
        this.tab = tab;
        this.view = view;
        this.failures = failures;
        this.then = then;
    }

    void run() {
        tab.dataFilters().whereField().clear();
        tab.loadData();
        waitFor(() -> view.rowCount() == 3 && view.isEditing(), () -> {
            buttons("appena aperta", false, false);
            edit(0, "Ada Uno");
            buttons("con una cella cambiata", true, true);
            whileSaving();
            save().fire();
            waitFor(() -> !view.isSaving() && view.rowCount() == 3 && value(0).equals("Ada Uno") && !view.hasChanges(),
                    this::savedQuietly, "salvataggio di una cella");
        }, "righe di clienti");
    }

    /** Finché il database non risponde la griglia sta ferma: qui la risposta non arriva finché non lo diciamo. */
    private void whileSaving() {
        view.setSaving(true);
        buttons("mentre salva", false, false);
        button(I18n.t("data.addRow")).fire();
        edit(1, "altro");
        check(view.changeCount() == 1, "mentre salva si può modificare: " + view.changeCount());
        check(!view.features().undo() && view.hasChanges(), "mentre salva Ctrl+Z toglie ciò che si sta scrivendo");
        check(!view.grid().isEditable(), "mentre salva si apre l'editor di una cella");
        view.setSaving(false);
        buttons("salvataggio non riuscito", true, true);
        check(view.grid().isEditable(), "dopo un salvataggio non riuscito la griglia non si modifica più");
    }

    /** L'avviso compare, senza una finestra da chiudere. */
    private void savedQuietly() {
        String said = notice();
        boolean dialog = dialogOpen();
        System.out.println("SMOKE salvataggio: avviso=" + said + " finestra=" + dialog);
        check(said.contains(I18n.t("data.saved", 1)), "l'avviso non dice «" + I18n.t("data.saved", 1) + "»: " + said);
        check(!dialog, "un salvataggio riuscito apre una finestra");
        buttons("dopo il salvataggio", false, false);
        check(!view.features().undo(), "dopo il salvataggio c'è ancora un passo da annullare");
        whileWriting();
    }

    /** Con l'editor di una cella aperto «Salva» conferma la cella e la salva. */
    private void whileWriting() {
        toasts = Toast.shownCount();
        view.selectCell(1, name());
        view.grid().edit(1, view.gridColumn(name()));
        later(0.3, () -> {
            buttons("con l'editor di una cella aperto", true, false);
            TextField field = (TextField) view.grid().lookup(".table-cell .text-field");
            field.setText("Alan Due");
            save().requestFocus();
            check(view.changeCount() == 1, "lasciata la cella, la modifica non c'è");
            save().fire();
            waitFor(() -> !view.isSaving() && !view.hasChanges() && value(1).equals("Alan Due"), this::insertsOnce,
                    "salvataggio con l'editor aperto");
        });
    }

    private void insertsOnce() {
        button(I18n.t("data.addRow")).fire();
        edit(3, "Barbara");
        save().fire();
        save().fire();
        waitFor(() -> !view.isSaving() && !view.hasChanges() && view.rowCount() >= 4, () -> {
            System.out.println("SMOKE salvataggio: righe=" + view.rowCount() + " avvisi="
                    + (Toast.shownCount() - toasts));
            check(view.rowCount() == 4, "due pressioni di «Salva» hanno inserito più righe: " + view.rowCount());
            check(Toast.shownCount() - toasts == 2, "avvisi di due salvataggi: " + (Toast.shownCount() - toasts));
            changedMeanwhile();
        }, "salvataggio di una riga nuova");
    }

    /** Una riga cambiata dopo la lettura: «Salva» chiede, un no lascia tutto com'è, un sì sovrascrive. */
    private void changedMeanwhile() {
        edit(1, "Alan Mio");
        app.sessions().connect(profile).thenCompose(s -> s.execute(
                "UPDATE clienti SET nome = 'Alan Altrui' WHERE nome = 'Alan Due'", ExecutionOptions.DEFAULT))
                .whenComplete((done, x) -> Platform.runLater(() -> {
                    check(x == null, "modifica di un altro: " + x);
                    // Se il salvataggio finisce subito la domanda si apre dentro fire(), che torna solo dopo la risposta.
                    Platform.runLater(save()::fire);
                    waitFor(SalvataggioSmoke::dialogOpen, () -> {
                        String said = answer(ButtonType.CANCEL);
                        System.out.println("SMOKE salvataggio: conflitto=" + said);
                        check(said.contains("Alan Due") && said.contains("Alan Altrui"),
                                "la finestra non dice che cosa è cambiato: " + said);
                        later(0.3, () -> {
                            check(!view.isSaving() && value(1).equals("Alan Mio") && view.changeCount() == 1,
                                    "dopo il no la modifica non è più in sospeso");
                            Platform.runLater(save()::fire);
                            waitFor(SalvataggioSmoke::dialogOpen, () -> {
                                answer(ButtonType.OK);
                                waitFor(() -> !view.isSaving() && !view.hasChanges() && value(1).equals("Alan Mio"),
                                        this::discards, "salvataggio dopo il sì");
                            }, "domanda ripetuta");
                        });
                    }, "domanda per una riga cambiata");
                }));
    }

    /** Il testo della finestra aperta, chiusa con quella risposta. */
    private static String answer(ButtonType button) {
        DialogPane pane = Window.getWindows().stream().filter(Window::isShowing).map(w -> w.getScene().getRoot())
                .filter(DialogPane.class::isInstance).map(DialogPane.class::cast).findFirst().orElseThrow();
        Platform.runLater(((Button) pane.lookupButton(button))::fire);
        return pane.getContentText();
    }

    /** Una cella, una riga nuova e una da eliminare: «Annulla modifiche» le toglie, Ctrl+Z le riporta. */
    private void discards() {
        edit(0, "Ada Tre");
        view.selectCell(2, name());
        button(I18n.t("data.deleteRow")).fire();
        button(I18n.t("data.addRow")).fire();
        edit(4, "Carla");
        check(view.changeCount() == 3, "modifiche preparate: " + view.changeCount());
        revert().fire();
        check(!view.hasChanges() && view.rowCount() == 4 && value(0).equals("Ada Uno"),
                "«Annulla modifiche» lascia qualcosa: " + view.changeCount() + " modifiche, " + view.rowCount() + " righe");
        buttons("dopo «Annulla modifiche»", false, false);
        view.grid().fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.Z, false, true, false, false));
        System.out.println("SMOKE salvataggio: dopo Ctrl+Z modifiche=" + view.changeCount() + " righe="
                + view.rowCount());
        check(view.changeCount() == 3 && view.rowCount() == 5 && value(0).equals("Ada Tre")
                && value(4).equals("Carla"), "Ctrl+Z non riporta le modifiche scartate: " + view.changeCount());
        buttons("dopo Ctrl+Z", true, true);
        view.features().redo();
        check(!view.hasChanges() && view.rowCount() == 4, "Ripeti non le scarta di nuovo");
        view.clearChanges();
        app.sessions().connect(profile).thenCompose(DatabaseSession::rollback)
                .whenComplete((done, x) -> Platform.runLater(() -> {
                    check(x == null, "rollback: " + x);
                    tab.loadData();
                    waitFor(() -> view.rowCount() == 3, this::end, "righe dopo il rollback");
                }));
    }

    // ------------------------------------------------- aiuti

    private int name() {
        for (int i = 0; i < view.columns().size(); i++) {
            if (view.columns().get(i).label().equalsIgnoreCase("nome")) {
                return i;
            }
        }
        throw new IllegalStateException("manca la colonna nome");
    }

    private String value(int row) {
        return String.valueOf(view.shownValue(view.shown().get(row), name()));
    }

    private void edit(int row, String text) {
        view.selectCell(row, name());
        view.features().bulkEdit(BulkEdit.set(text));
    }

    private Button save() {
        return button("✓ " + I18n.t("data.save"));
    }

    private Button revert() {
        return button(I18n.t("data.revert"));
    }

    private Button button(String text) {
        return view.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> text.equals(b.getText())).findFirst().orElseThrow();
    }

    private void buttons(String when, boolean save, boolean revert) {
        check(save().isDisabled() != save, when + " «Salva» è " + (save ? "spento" : "acceso"));
        check(revert().isDisabled() != revert, when + " «Annulla modifiche» è " + (revert ? "spento" : "acceso"));
    }

    private static String notice() {
        return Window.getWindows().stream().filter(w -> w instanceof Popup && w.isShowing())
                .flatMap(w -> ((Popup) w).getContent().stream()).map(n -> String.valueOf(n.getAccessibleText()))
                .filter(t -> t.startsWith(I18n.t("data.savedTitle"))).findFirst().orElse("nessuno");
    }

    private static boolean dialogOpen() {
        return Window.getWindows().stream().anyMatch(w -> w.isShowing() && w.getScene() != null
                && w.getScene().getRoot() instanceof DialogPane);
    }

    private void end() {
        System.out.println("SMOKE salvataggio: finito");
        then.run();
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add("salvataggio: " + what);
        }
    }

    private void waitFor(BooleanSupplier condition, Runnable next, String what) {
        poll(condition, 60, next, what);
    }

    private void poll(BooleanSupplier condition, int left, Runnable next, String what) {
        later(0.25, () -> {
            if (condition.getAsBoolean()) {
                next.run();
            } else if (left <= 0) {
                failures.add("salvataggio, tempo scaduto: " + what);
                end();
            } else {
                poll(condition, left - 1, next, what);
            }
        });
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        // Fuori dall'animazione: ciò che si prova può aprire una finestra e aspettarne la risposta.
        p.setOnFinished(e -> Platform.runLater(r));
        p.play();
    }
}
