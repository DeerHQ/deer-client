package deer.client.app.editor;

import deer.client.core.ConnectionProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «chiusura-forzata» della prova dell'interfaccia, sul
 * database SQLite di {@code scripts/smoke-home.py}, con una query che non
 * finisce mai.
 * <ol>
 *   <li>«Annulla» la ferma: l'editor non offre di chiudere la connessione.</li>
 *   <li>La stessa query, e l'offerta come se l'annullamento non fosse bastato
 *       ({@link SqlEditorTab#offerForceClose()}, che in uso arriva da sola dopo
 *       {@link SqlEditorTab#FORCE_CLOSE_AFTER}): compare il pulsante, la
 *       conferma si accetta, l'istruzione finisce con l'errore della chiusura
 *       forzata e il pulsante sparisce.</li>
 *   <li>Una query breve sulla stessa scheda riesce: la connessione è stata
 *       riaperta.</li>
 * </ol>
 * SQLite l'annullamento lo ascolta: che una chiusura interrompa un'istruzione
 * sorda lo provano {@code ChiusuraForzataTest} e, su Oracle, {@code LiveCancelTest}.
 */
public final class ChiusuraForzataSmoke {
    private static final String ENDLESS = "WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c) "
            + "SELECT COUNT(*) FROM c";

    private final Stage stage;
    private final BiConsumer<ConnectionProfile, String> openEditor;
    private final ConnectionProfile profile;
    private final String base;
    private final Consumer<Boolean> finish;
    private final BiConsumer<Stage, String> snapshot;
    private final List<String> failures = new ArrayList<>();
    private String confirmText = "";

    public ChiusuraForzataSmoke(Stage stage, BiConsumer<ConnectionProfile, String> openEditor,
            ConnectionProfile profile, String png, Consumer<Boolean> finish, BiConsumer<Stage, String> snapshot) {
        this.snapshot = snapshot;
        this.stage = stage;
        this.openEditor = openEditor;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.finish = finish;
    }

    public void run() {
        openEditor.accept(profile, ENDLESS);
        SqlEditorTab tab = null;
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e && e.isSelected()) {
                    tab = e;
                }
            }
        }
        if (tab == null) {
            failures.add("editor non aperto");
            end();
            return;
        }
        cancelIsEnough(tab);
    }

    /** L'annullamento ferma la query: nessuna offerta. */
    private void cancelIsEnough(SqlEditorTab tab) {
        tab.code().moveTo(0);
        tab.runCurrent();
        started(tab, () -> {
            long start = System.nanoTime();
            tab.cancel();
            until(() -> !tab.isRunning(), 15, "l'annullamento ferma la query", () -> {
                System.out.println("CHIUSURA-FORZATA annullamento ms=" + (System.nanoTime() - start) / 1_000_000);
                check(!tab.offersForceClose(), "offerta dopo un annullamento riuscito");
                check(tab.lookupForceClose() == null || !tab.lookupForceClose().isVisible(),
                        "il pulsante si vede senza motivo");
                forced(tab);
            });
        });
    }

    /** L'annullamento «non basta»: offerta, conferma, errore, pulsante tolto. */
    private void forced(SqlEditorTab tab) {
        tab.runCurrent();
        started(tab, () -> {
            tab.offerForceClose();
            check(tab.offersForceClose(), "il pulsante non compare");
            check(tab.outputText().contains(deer.client.app.I18n.t("editor.forceClose")),
                    "l'output non dice dell'offerta: " + tab.outputText());
            snapshot.accept(stage, base + "-offerta.png");
            Button button = tab.lookupForceClose();
            long start = System.nanoTime();
            // Fuori da questo passo: la conferma è modale.
            Platform.runLater(button::fire);
            until(this::confirm, 10, "la conferma si apre", () ->
                    until(() -> !tab.isRunning(), 20, "la chiusura forzata ferma la query", () -> {
                        System.out.println("CHIUSURA-FORZATA chiusura ms=" + (System.nanoTime() - start) / 1_000_000);
                        check(confirmText.contains(profile.name()), "la conferma non nomina la connessione: "
                                + confirmText);
                        check(tab.outputText().contains("chiusa su richiesta"),
                                "manca l'errore della chiusura forzata: " + tab.outputText());
                        check(tab.outputText().contains("non è stata eseguita di nuovo"),
                                "l'errore non dice che l'istruzione non si ripete");
                        check(!tab.offersForceClose(), "il pulsante resta dopo la chiusura");
                        after(tab);
                    }));
        });
    }

    /** La scheda lavora ancora, sulla connessione riaperta. */
    private void after(SqlEditorTab tab) {
        tab.code().replaceText("SELECT COUNT(*) AS dopo_la_chiusura FROM clienti");
        tab.code().moveTo(0);
        tab.runCurrent();
        PauseTransition settle = new PauseTransition(Duration.millis(300));
        settle.setOnFinished(e -> until(() -> !tab.isRunning(), 20, "la query dopo la chiusura", () -> {
            check(tab.outputText().contains("✓ SELECT COUNT(*) AS dopo_la_chiusura"),
                    "la query dopo la chiusura non è riuscita: " + tab.outputText());
            snapshot.accept(stage, base + ".png");
            end();
        }));
        settle.play();
    }

    /** Aspetta che la query sia in corso sul database da un po'. */
    private void started(SqlEditorTab tab, Runnable next) {
        until(() -> tab.isRunning() && tab.openSession().isPresent(), 20, "la query parte", () -> {
            PauseTransition wait = new PauseTransition(Duration.millis(1200));
            wait.setOnFinished(e -> {
                check(tab.isRunning(), "la query senza fine è finita da sola");
                Platform.runLater(next);
            });
            wait.play();
        });
    }

    /** Accetta la conferma della chiusura, se è aperta. */
    private boolean confirm() {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w.isShowing() && w.getScene() != null && w.getScene().getRoot() instanceof DialogPane pane
                    && deer.client.app.I18n.t("editor.forceClose.title").equals(pane.getHeaderText())) {
                confirmText = pane.getContentText();
                System.out.println("CHIUSURA-FORZATA conferma: " + confirmText.replace('\n', ' '));
                for (ButtonType t : pane.getButtonTypes()) {
                    if (t.getButtonData() == ButtonBar.ButtonData.OK_DONE && pane.lookupButton(t) instanceof Button b) {
                        Platform.runLater(b::fire);
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Aspetta una condizione, al massimo {@code seconds}, poi va avanti comunque. */
    private void until(BooleanSupplier condition, double seconds, String what, Runnable next) {
        long deadline = System.nanoTime() + (long) (seconds * 1e9);
        PauseTransition p = new PauseTransition(Duration.millis(100));
        p.setOnFinished(e -> {
            if (condition.getAsBoolean()) {
                Platform.runLater(next);
            } else if (System.nanoTime() > deadline) {
                failures.add("tempo scaduto: " + what);
                Platform.runLater(next);
            } else {
                p.playFromStart();
            }
        });
        p.play();
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    private void end() {
        failures.forEach(f -> System.out.println("CHIUSURA-FORZATA fallito: " + f));
        System.out.println("CHIUSURA-FORZATA " + (failures.isEmpty() ? "ok" : "problemi=" + failures.size()));
        finish.accept(failures.isEmpty());
    }
}
