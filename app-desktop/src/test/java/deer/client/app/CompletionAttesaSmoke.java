package deer.client.app;

import deer.client.app.widgets.CompletionItem;
import deer.client.app.widgets.CompletionPopup;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.event.Event;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.fxmisc.richtext.CodeArea;

/**
 * Il modo «attesa-completamento» della prova dell'interfaccia: l'elenco
 * chiesto mentre il catalogo si sta leggendo, con il popup e l'attesa di tre
 * secondi veri. Le proposte e lo stato del catalogo li dà la prova. Se la
 * finestra perde il fuoco il popup rinuncia, giustamente: la prova lo dice al
 * posto di dare la colpa al popup.
 */
final class CompletionAttesaSmoke {
    private static final List<CompletionItem> SCHEMAS =
            List.of(new CompletionItem("public", "public", "schema", "", 14, 14));
    private static final String NO_FOCUS = "la finestra della prova non ha il fuoco";

    private final Stage stage;
    private final Consumer<Boolean> finish;
    private final CodeArea area = new CodeArea("SELECT * FROM ");
    private final CompletionPopup popup = new CompletionPopup(area);
    private final List<String> failures = new ArrayList<>();
    private List<CompletionItem> found = List.of();
    private Scene original;
    private boolean reading = true;
    /** Vero se la prossima richiesta di proposte fa ripartire una lettura. */
    private boolean restart;
    private boolean awaiting = true;
    private boolean focusLost;

    CompletionAttesaSmoke(Stage stage, Consumer<Boolean> finish) {
        this.stage = stage;
        this.finish = finish;
    }

    void run() {
        original = stage.getScene();
        stage.setScene(new Scene(area, 600, 400));
        popup.setProvider(caret -> {
            if (restart) {
                restart = false;
                reading = true;
            }
            return found;
        });
        popup.setPending(() -> reading);
        popup.setAwaitingTables(() -> awaiting);
        later(1.5, () -> {
            area.moveTo(area.getLength());
            area.requestFocus();
            later(0.5, this::beforeSchemas);
        });
    }

    /** La richiesta arriva prima dell'elenco degli schemi: i tre secondi partono lo stesso. */
    private void beforeSchemas() {
        if (!area.isFocused() || !stage.isFocused()) {
            failures.add(NO_FOCUS);
            end();
            return;
        }
        // Anche un fuoco perso e ripreso tra due verifiche ferma l'attesa.
        stage.focusedProperty().addListener((o, was, now) -> focusLost |= !now);
        area.focusedProperty().addListener((o, was, now) -> focusLost |= !now);
        popup.show();
        check(!popup.isShowing(), "senza proposte il popup è aperto");
        later(1, () -> {
            found = SCHEMAS;
            popup.reload();
            check(!popup.isShowing(), "i soli schemi si sono aperti prima dei tre secondi");
            later(3, () -> {
                check(popup.items().equals(SCHEMAS), "dopo tre secondi gli schemi non si vedono");
                afterDeadline();
            });
        });
    }

    /** La scadenza passa con l'elenco ancora vuoto: vale per gli schemi arrivati dopo. */
    private void afterDeadline() {
        popup.hide();
        found = List.of();
        popup.show();
        later(3.5, () -> {
            check(!popup.isShowing(), "senza proposte il popup si è aperto");
            found = SCHEMAS;
            popup.reload();
            check(popup.items().equals(SCHEMAS), "scaduta l'attesa, gli schemi arrivati dopo non si vedono");
            closed();
        });
    }

    /** Una richiesta nuova aspetta di nuovo; alla chiusura non resta nulla. */
    private void closed() {
        popup.hide();
        popup.show();
        check(!popup.isShowing(), "la richiesta nuova non aspetta le tabelle");
        popup.hide();
        later(3.5, () -> {
            popup.reload();
            check(!popup.isShowing(), "dopo la chiusura l'elenco si riapre da sé");
            restartedByReload();
            reopened();
            end();
        });
    }

    /** La richiesta fatta da reload() fa ripartire una lettura: il popup aspetta anche quella. */
    private void restartedByReload() {
        awaiting = false;
        CompletionItem other = new CompletionItem("altro", "altro", "schema", "", 14, 14);
        CompletionItem table = new CompletionItem("clienti", "clienti", "table", "", 14, 14);
        found = List.of(SCHEMAS.getFirst(), other);
        reading = true;
        popup.show();
        reading = false;
        restart = true;
        popup.reload();
        found = List.of(table, other, SCHEMAS.getFirst());
        reading = false;
        popup.reload();
        check(popup.items().equals(found), "la lettura ripartita con reload() non aggiorna l'elenco");
        popup.hide();
    }

    /** Riaperto, l'elenco parte dalla prima riga e non dalla scelta di prima. */
    private void reopened() {
        reading = false;
        found = List.of(new CompletionItem("a", "a", "table", "", 14, 14),
                new CompletionItem("b", "b", "table", "", 14, 14));
        popup.show();
        press(KeyCode.DOWN);
        popup.hide();
        popup.show();
        press(KeyCode.ENTER);
        check(area.getText().equals("SELECT * FROM a"), "riaperto, Invio non inserisce la prima riga: "
                + area.getText());
    }

    private void press(KeyCode code) {
        Event.fireEvent(area, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false));
    }

    private void check(boolean ok, String failure) {
        if (focusLost || !area.isFocused() || !stage.isFocused()) {
            if (!failures.contains(NO_FOCUS)) {
                failures.add(NO_FOCUS);
            }
        } else if (!ok) {
            failures.add(failure);
        }
    }

    private void end() {
        popup.hide();
        stage.setScene(original);
        failures.forEach(f -> System.out.println("SMOKE attesa completamento: " + f));
        System.out.println("SMOKE attesa completamento: errori=" + failures.size());
        finish.accept(failures.isEmpty());
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}
