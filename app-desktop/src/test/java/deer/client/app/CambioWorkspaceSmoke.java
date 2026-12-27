package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.shell.Workspaces;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Tab;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «cambio-workspace» di {@link UiSmoke}: due script con testo
 * non salvato, un notebook modificato e una scheda che chiede prima di chiudersi. Mentre
 * la domanda è aperta la sessione si salva, come ogni 30 secondi: deve avere
 * ancora i due script. Annullando il cambio non si chiude niente; accettando,
 * script e notebook non chiedono e al ritorno hanno il testo e il segno di modifica.
 * Alla fine il workspace non si può scrivere, poi l'altro non si può leggere: il
 * cambio si ferma. Le domande si aspettano: nessun esito dipende da una pausa fissa.
 */
final class CambioWorkspaceSmoke {
    private static final String OTHER = "altro lavoro";

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final List<String> failures = new ArrayList<>();
    private final List<String> questions = new ArrayList<>();
    private final List<Window> answered = new ArrayList<>();
    private final PauseTransition answerer = new PauseTransition(Duration.millis(100));
    /** Vero per annullare la domanda, falso per accettarla senza salvare. */
    private boolean refuse;
    private Path first;
    private Path second;

    CambioWorkspaceSmoke(Stage stage, AppContext app, MainWindow window) {
        this.stage = stage;
        this.app = app;
        this.window = window;
    }

    void run() {
        try {
            Path dir = Files.createTempDirectory("deer-cambio-workspace");
            first = Files.writeString(dir.resolve("primo.sql"), "select 1;\n");
            second = Files.writeString(dir.resolve("secondo.sql"), "select 2;\n");
            MainWindowExtras.workspaces(app).write(OTHER, WorkspaceState.empty());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        answerer.setOnFinished(e -> {
            answer();
            answerer.playFromStart();
        });
        answerer.play();
        window.openFile(first);
        window.openFile(second);
        until("le due schede", () -> find(first) != null && find(second) != null, () -> {
            find(first).code().appendText("-- mio primo\n");
            find(second).code().appendText("-- mio secondo\n");
            window.newNotebook().changed();
            Tab asking = new Tab("da chiedere");
            asking.setOnCloseRequest(e -> {
                if (!Fx.confirm("da chiedere", "si chiude?")) {
                    e.consume();
                }
            });
            window.editorTabs().getTabs().add(asking);
            int before = window.editorTabs().getTabs().size();

            refuse = true;
            check(!window.switchWorkspace(OTHER), "il cambio annullato è avvenuto");
            check(questions.size() == 1, "annullando, le domande sono " + questions);
            check(window.editorTabs().getTabs().size() == before, "annullando, si sono chiuse delle schede");
            window.saveWorkspace();
            bothInSession("dopo l'annullamento");

            refuse = false;
            questions.clear();
            check(window.switchWorkspace(OTHER), "non si cambia workspace");
            check(questions.size() == 1, "script e notebook hanno chiesto di chiudersi: " + questions);
            check(find(first) == null && find(second) == null, "gli script sono rimasti nell'altro workspace");
            bothInSession("nel workspace lasciato");
            check(window.switchWorkspace(""), "non si torna al predefinito");
            until("le schede al ritorno", () -> find(first) != null && find(second) != null, this::back);
        });
    }

    private void back() {
        check(window.editorTabs().getTabs().stream().anyMatch(t -> t.getText().equals(
                I18n.t("notebook.untitled") + " •")), "il notebook modificato non è tornato");
        kept(first, "select 1;\n-- mio primo\n");
        kept(second, "select 2;\n-- mio secondo\n");
        try {
            check(Files.readString(first).equals("select 1;\n"), "il file è stato scritto senza chiederlo");
            // Il file della sessione al posto di una cartella piena: la scrittura non può riuscire.
            Path session = app.platform().directories().data().resolve("session.json");
            app.writes().drain(AppContext.WRITE_LIMIT);
            Path aside = session.resolveSibling("session-da-parte.json");
            Files.move(session, aside);
            Files.createDirectory(session);
            Files.writeString(session.resolve("ostacolo"), "");
            check(!window.switchWorkspace(OTHER), "si è cambiato senza aver salvato il workspace");
            check(find(first) != null && find(second) != null, "la sessione non si salva e le schede si sono chiuse");
            Files.delete(session.resolve("ostacolo"));
            Files.delete(session);
            Files.move(aside, session);
        } catch (IOException e) {
            check(false, String.valueOf(e));
        }
        // L'errore arriva dopo: si aspetta, così la chiusura non lo trova aperto.
        until("l'errore di salvataggio", () -> questions.size() >= 2, this::unreadable);
    }

    /** Un workspace che non si legge non si apre vuoto: il salvataggio periodico scriverebbe il vuoto sul suo file. */
    private void unreadable() {
        Path other = new Workspaces(app.platform().directories().data()).path(OTHER);
        try {
            String saved = Files.readString(other);
            Files.writeString(other, "{ non è json");
            check(!window.switchWorkspace(OTHER), "si è aperto un workspace illeggibile");
            check(find(first) != null && find(second) != null, "l'altro workspace non si legge e le schede si sono chiuse");
            window.saveWorkspace();
            app.writes().drain(AppContext.WRITE_LIMIT);
            check(Files.readString(other).equals("{ non è json"), "il file illeggibile è stato riscritto");
            Files.writeString(other, saved);
        } catch (IOException e) {
            check(false, String.valueOf(e));
        }
        until("l'errore di lettura", () -> questions.size() >= 3, this::slowFile);
    }

    /** Uno script chiesto e non ancora letto quando si cambia workspace non si apre in quello nuovo. */
    private void slowFile() {
        Path slow = first.resolveSibling("lento.sql");
        try {
            // Una FIFO: chi la legge aspetta che qualcuno la scriva.
            if (new ProcessBuilder("mkfifo", slow.toString()).inheritIO().start().waitFor() != 0) {
                throw new IOException("mkfifo " + slow);
            }
        } catch (IOException | InterruptedException e) {
            check(false, String.valueOf(e));
        }
        window.openFile(slow);
        check(window.switchWorkspace(OTHER), "con un file in lettura non si cambia workspace");
        java.util.concurrent.CompletableFuture<Void> written = java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                Files.writeString(slow, "select 3;\n");
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        Path lines = first.resolveSibling("righe.sql");
        try {
            Files.writeString(lines, "select 1;\nselect 2;\nselect 3;\nselect 4;\n");
        } catch (IOException e) {
            check(false, String.valueOf(e));
        }
        until("il file lento letto", written::isDone, () -> {
            check(!written.isCompletedExceptionally(), "il file lento non si è letto");
            window.openFileAt(lines, 2);
            window.openFileAt(lines, 4);
            until("lo script delle righe", () -> find(lines) != null, () -> end(slow, lines));
        });
    }

    private void end(Path slow, Path lines) {
        PauseTransition settled = new PauseTransition(Duration.millis(500));
        settled.setOnFinished(e -> {
            check(find(slow) == null, "un file chiesto nel workspace di prima si è aperto in quello nuovo");
            check(find(lines).code().getCurrentParagraph() == 3, "il cursore non è alla riga chiesta per ultima: "
                    + (find(lines).code().getCurrentParagraph() + 1));
            answerer.stop();
            System.out.println("SMOKE cambio-workspace: problemi=" + failures);
            UiSmoke.finishSmoke(app, window, failures.isEmpty());
        });
        settled.play();
    }

    private void kept(Path file, String text) {
        SqlEditorTab tab = find(file);
        check(tab.code().getText().equals(text), file.getFileName() + " al ritorno: " + tab.code().getText());
        check(tab.unsaved() && tab.getText().endsWith("•"), file.getFileName() + " al ritorno non è da salvare");
    }

    /** Risponde alla finestra aperta; prima salva la sessione, come farebbe il salvataggio periodico. */
    private void answer() {
        // Su Windows una finestra si vede già mentre si apre, prima che showAndWait aspetti: chiusa lì,
        // l'attesa non finirebbe più.
        if (!javafx.application.Platform.isNestedLoopRunning()) {
            return;
        }
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w == stage || !w.isShowing() || answered.contains(w)
                    || !(w.getScene().getRoot() instanceof DialogPane pane) || ProvaFile.waiting(pane)) {
                continue;
            }
            answered.add(w);
            questions.add(pane.getContentText());
            window.saveWorkspace();
            if (pane.getButtonTypes().size() > 1) {
                bothInSession("con la domanda aperta");
            }
            ((Button) button(pane)).fire();
            return;
        }
    }

    private Node button(DialogPane pane) {
        ButtonType chosen = pane.getButtonTypes().size() == 1 ? pane.getButtonTypes().getFirst()
                : pane.getButtonTypes().stream().filter(b -> (b == ButtonType.CANCEL
                        || b.getButtonData() == ButtonBar.ButtonData.CANCEL_CLOSE) == refuse
                        && !b.getText().equals(I18n.t("editor.unsaved.save"))).findFirst().orElseThrow();
        return pane.lookupButton(chosen);
    }

    private void bothInSession(String when) {
        List<WorkspaceState.Editor> editors = app.readWorkspace().editors();
        for (Path file : List.of(first, second)) {
            check(editors.stream().anyMatch(e -> e.file().equals(file.toString()) && e.unsaved()
                    && e.text().contains("-- mio")), when + ": la sessione non ha " + file.getFileName());
        }
    }

    private SqlEditorTab find(Path file) {
        return window.editorTabs().getTabs().stream().filter(SqlEditorTab.class::isInstance)
                .map(SqlEditorTab.class::cast).filter(t -> file.equals(t.file())).findFirst().orElse(null);
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
            System.out.println("SMOKE cambio-workspace FALLITO: " + what);
        }
    }

    private void until(String what, java.util.function.BooleanSupplier ready, Runnable then) {
        until(what, ready, then, System.nanoTime() + java.time.Duration.ofSeconds(20).toNanos());
    }

    private void until(String what, java.util.function.BooleanSupplier ready, Runnable then, long deadline) {
        if (ready.getAsBoolean()) {
            then.run();
            return;
        }
        if (System.nanoTime() > deadline) {
            check(false, "non arriva: " + what);
            answerer.stop();
            UiSmoke.finishSmoke(app, window, false);
            return;
        }
        PauseTransition p = new PauseTransition(Duration.millis(50));
        // Non nell'animazione: lì non si può aprire una finestra che aspetta la risposta, né aspettare il
        // disco per un cambio di workspace.
        p.setOnFinished(e -> Platform.runLater(() -> until(what, ready, then, deadline)));
        p.play();
    }
}
