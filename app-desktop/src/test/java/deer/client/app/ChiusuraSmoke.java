package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar.ButtonData;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TablePosition;
import javafx.scene.control.TableView;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import org.fxmisc.richtext.CodeArea;

/**
 * Il modo «chiusura»: chiudere script con modifiche nell'app vera. La domanda ha «Salva», «Non
 * salvare» e «Annulla», è una sola per più schede, e un salvataggio rinunciato o non riuscito lascia la
 * scheda aperta.
 */
final class ChiusuraSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final List<String> failures = new ArrayList<>();
    private final PauseTransition watcher = new PauseTransition(Duration.millis(50));
    private final List<Window> seen = new ArrayList<>();
    private final java.util.Map<Window, Long> appeared = new java.util.HashMap<>();
    /** I testi delle domande e degli errori arrivati. */
    private final List<String> questions = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    /** La risposta alle prossime domande. */
    private ButtonData reply = ButtonData.CANCEL_CLOSE;
    private Path dir;

    ChiusuraSmoke(Stage stage, AppContext app, MainWindow window) {
        this.stage = stage;
        this.app = app;
        this.window = window;
    }

    void run() {
        guard();
        watcher.setOnFinished(e -> {
            try {
                answer();
            } finally {
                watcher.playFromStart();
            }
        });
        watcher.play();
        Path first = file("primo.sql");
        Path second = file("secondo.sql");
        window.openFile(first);
        window.openFile(second);
        until("le due schede", () -> find(window, first) != null && find(window, second) != null,
                () -> severalTabs(first, second));
    }

    /** Oltre il limite esce con errore: una domanda senza risposta lascerebbe la prova appesa. */
    private static void guard() {
        Thread fx = Thread.currentThread();
        Thread.ofPlatform().daemon().start(() -> {
            try {
                Thread.sleep(java.time.Duration.ofMinutes(2));
            } catch (InterruptedException e) {
                return;
            }
            for (StackTraceElement line : fx.getStackTrace()) {
                System.out.println("\tat " + line);
            }
            System.out.println("SMOKE chiusura ERRORE: oltre il limite di tempo");
            System.out.println("SMOKE esito=FALLITO");
            System.out.flush();
            Runtime.getRuntime().halt(1);
        });
    }

    private void severalTabs(Path first, Path second) {
        SqlEditorTab a = find(window, first);
        SqlEditorTab b = find(window, second);
        a.code().appendText("-- uno\n");
        b.code().appendText("-- due\n");

        check(!window.closeTab(a) && has(window, a), "«Annulla»: la scheda si è chiusa");
        check(questions.size() == 1 && questions.getFirst().contains("primo.sql"), "una scheda: " + questions);

        questions.clear();
        window.closeAllTabs();
        check(questions.size() == 1, "«Chiudi tutte»: domande " + questions.size() + " " + questions);
        check(!questions.isEmpty() && questions.getFirst().contains("primo.sql")
                && questions.getFirst().contains("secondo.sql"), "la domanda non elenca le schede: " + questions);
        check(has(window, a) && has(window, b), "«Annulla» su «Chiudi tutte» ha chiuso delle schede");

        questions.clear();
        reply = ButtonData.NO;
        window.closeAllTabs();
        check(questions.size() == 1, "«Non salvare»: domande " + questions);
        check(!has(window, a) && !has(window, b), "«Non salvare»: le schede sono rimaste");
        check(read(first).equals("select 1;\n") && read(second).equals("select 1;\n"), "«Non salvare» ha scritto");

        saveSeveral();
    }

    private void saveSeveral() {
        Path third = file("terzo.sql");
        Path fourth = file("quarto.sql");
        window.openFile(third);
        window.openFile(fourth);
        until("altre due schede", () -> find(window, third) != null && find(window, fourth) != null, () -> {
            find(window, third).code().appendText("-- tre\n");
            find(window, fourth).code().appendText("-- quattro\n");
            questions.clear();
            reply = ButtonData.YES;
            window.closeAllTabs();
            check(questions.size() == 1, "«Salva»: domande " + questions);
            check(find(window, third) == null && find(window, fourth) == null, "«Salva»: le schede sono rimaste");
            check(read(third).equals("select 1;\n-- tre\n") && read(fourth).equals("select 1;\n-- quattro\n"),
                    "«Salva» non ha scritto: " + read(third) + read(fourth));
            withoutFile();
        });
    }

    /** Uno script senza file: «Salva» chiede dove, e rinunciando la scheda resta. */
    private void withoutFile() {
        SqlEditorTab t = newEditor(window);
        t.code().appendText("select 'senza file';\n");
        int[] asked = new int[1];
        t.setSaveDialog(chooser -> {
            asked[0]++;
            return null;
        });
        questions.clear();
        reply = ButtonData.YES;
        check(!window.closeTab(t) && has(window, t), "scelta del file rinunciata: la scheda si è chiusa");
        check(questions.size() == 1 && asked[0] == 1, "senza file: domande " + questions + ", scelte " + asked[0]);
        check(t.unsaved(), "rinunciando, la scheda non è più da salvare");

        Path chosen = dir.resolve("scelto.sql");
        t.setSaveDialog(chooser -> chosen.toFile());
        check(window.closeTab(t) && !has(window, t), "file scelto: la scheda non si chiude");
        check(read(chosen).equals("select 'senza file';\n"), "file scelto non scritto: " + read(chosen));

        SqlEditorTab empty = newEditor(window);
        questions.clear();
        check(window.closeTab(empty) && questions.isEmpty(), "un editor vuoto chiede: " + questions);
        failedSave();
    }

    private void failedSave() {
        Path broken = file("guasto.sql");
        window.openFile(broken);
        until("la scheda di guasto.sql", () -> find(window, broken) != null, () -> {
            SqlEditorTab t = find(window, broken);
            t.code().appendText("-- mio\n");
            // Una cartella al posto del file: la scrittura non può riuscire.
            try {
                Files.delete(broken);
                Files.createDirectory(broken);
            } catch (IOException e) {
                check(false, String.valueOf(e));
            }
            questions.clear();
            errors.clear();
            reply = ButtonData.YES;
            check(!window.closeTab(t) && has(window, t), "salvataggio fallito: la scheda si è chiusa");
            check(errors.size() == 1, "salvataggio fallito: errori " + errors);
            check(t.unsaved() && t.code().getText().endsWith("-- mio\n"), "salvataggio fallito: testo perso");
            reply = ButtonData.NO;
            check(window.closeTab(t), "la scheda non si chiude");
            otherWindow();
        });
    }

    /** Una finestra in più, che la sessione non conserva: una sola domanda per le sue schede. */
    private void otherWindow() {
        MainWindow extra = window.newWindow();
        SqlEditorTab a = current(extra);
        a.code().appendText("select 'a';\n");
        SqlEditorTab b = newEditor(extra);
        b.code().appendText("select 'b';\n");
        questions.clear();
        reply = ButtonData.CANCEL_CLOSE;
        check(!extra.close() && has(extra, a) && has(extra, b), "finestra in più, «Annulla»: chiusa");
        check(questions.size() == 1 && questions.getFirst().contains(a.title())
                && questions.getFirst().contains(b.title()), "finestra in più: domande " + questions);
        questions.clear();
        reply = ButtonData.NO;
        check(extra.close(), "finestra in più, «Non salvare»: resta aperta");
        check(questions.size() == 1, "finestra in più: domande " + questions);
        extra.stage().hide();
        restored();
    }

    /** Il testo di uno script senza file torna con la sessione ancora da salvare: chiuderlo chiede. */
    private void restored() {
        SqlEditorTab t = newEditor(window);
        t.code().appendText("select 'resta';\n");
        questions.clear();
        check(window.switchWorkspace("chiusura"), "non si cambia workspace");
        check(window.switchWorkspace(""), "non si torna al predefinito");
        check(questions.isEmpty(), "cambiare workspace ha chiesto: " + questions);
        until("la scheda ripristinata", () -> window.editorTabs().getSelectionModel().getSelectedItem()
                instanceof SqlEditorTab e && e.code().getText().equals("select 'resta';\n"), () -> {
                    SqlEditorTab back = current(window);
                    check(back.unsaved() && back.getText().endsWith("•"), "ripristinata: non è da salvare");
                    reply = ButtonData.CANCEL_CLOSE;
                    check(!window.closeTab(back) && questions.size() == 1, "ripristinata: chiusa senza chiedere");
                    reply = ButtonData.NO;
                    check(window.closeTab(back), "la scheda non si chiude");
                    gridChanges();
                });
    }

    /** Le modifiche della griglia di uno script salvato si chiedono prima di chiudere o cambiare workspace. */
    private void gridChanges() {
        Path script = file("griglia.sql", "SELECT id, citta FROM clienti ORDER BY id;\n");
        window.navigatorPane().selectConnection(app.connections().all().getFirst().id());
        window.openFile(script);
        until("lo script con la griglia", () -> find(window, script) != null, () -> {
            SqlEditorTab editor = find(window, script);
            editor.runCurrent();
            until("la griglia modificabile", () -> editor.hasMainResults()
                    && editor.mainResults().lookup(".table-view") instanceof TableView<?> table && table.isEditable(),
                    () -> askGridChanges(editor));
        });
    }

    @SuppressWarnings("unchecked")
    private void askGridChanges(SqlEditorTab editor) {
        var grid = editor.mainResults();
        var table = (TableView<List<Object>>) grid.lookup(".table-view");
        var column = (TableColumn<List<Object>, Object>) table.getColumns().get(1);
        var cell = new TablePosition<>(table, 0, column);
        column.getOnEditCommit().handle(new TableColumn.CellEditEvent<>(table, cell, TableColumn.editCommitEvent(),
                "Torino"));
        check(!editor.unsaved() && grid.hasChanges(), "lo script salvato non ha la modifica in griglia");
        reply = ButtonData.CANCEL_CLOSE;
        questions.clear();
        Event.fireEvent(editor, new Event(Tab.TAB_CLOSE_REQUEST_EVENT));
        check(questions.size() == 1 && grid.hasChanges(), "la × della scheda non chiede della griglia");
        questions.clear();
        check(!window.closeTab(editor) && has(window, editor) && grid.hasChanges() && questions.size() == 1,
                "chiusura della scheda: Annulla non conserva la griglia");
        questions.clear();
        window.closeAllTabs();
        check(has(window, editor) && grid.hasChanges() && questions.size() == 1,
                "chiusura di tutte le schede: Annulla non conserva la griglia");
        questions.clear();
        check(!window.switchWorkspace("chiusura") && has(window, editor) && grid.hasChanges() && questions.size() == 1,
                "cambio di workspace: Annulla non conserva la griglia");
        reply = ButtonData.NO;
        questions.clear();
        check(window.closeTab(editor) && !has(window, editor) && questions.size() == 1,
                "Non salvare: la scheda è rimasta aperta");
        sessionNotWritten();
    }

    /** La sessione non si scrive: gli script tornerebbero solo da lì, quindi uscire chiede. */
    private void sessionNotWritten() {
        Path session = app.platform().directories().data().resolve("session.json");
        app.writes().drain(AppContext.WRITE_LIMIT);
        try {
            // Una cartella non vuota al posto del file: la scrittura non può riuscire.
            Files.deleteIfExists(session);
            Files.writeString(Files.createDirectory(session).resolve("ostacolo"), "");
            SqlEditorTab t = newEditor(window);
            t.code().appendText("select 'solo qui';\n");
            questions.clear();
            reply = ButtonData.CANCEL_CLOSE;
            check(!window.close() && has(window, t), "sessione non scritta, «Annulla»: chiusa");
            check(questions.size() == 1 && questions.getFirst().contains(t.title()),
                    "sessione non scritta: domande " + questions);
            reply = ButtonData.NO;
            check(window.closeTab(t), "la scheda non si chiude");
            app.writes().drain(AppContext.WRITE_LIMIT);
            Files.delete(session.resolve("ostacolo"));
            Files.delete(session);
        } catch (IOException e) {
            check(false, String.valueOf(e));
        }
        secondCopy();
    }

    /** Un'altra copia dell'app, un altro processo, sugli stessi dati: non tocca la sessione di questa. */
    private void secondCopy() {
        SqlEditorTab mine = newEditor(window);
        mine.code().appendText("select 'della prima';\n");
        window.saveWorkspace();
        app.writes().drain(AppContext.WRITE_LIMIT);
        Path session = app.platform().directories().data().resolve("session.json");
        String before = read(session);
        check(before.contains("della prima"), "la prima copia non ha salvato la sessione");
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .filter(a -> a.startsWith("-D") || a.startsWith("--enable-native-access")).forEach(command::add);
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), SecondCopyMain.class.getName()));
        try {
            Process copy = new ProcessBuilder(command).inheritIO().start();
            until("la seconda copia", () -> !copy.isAlive(), () -> {
                check(copy.exitValue() == 0, "seconda copia: uscita " + copy.exitValue());
                check(read(session).equals(before), "la seconda copia ha cambiato la sessione");
                reply = ButtonData.NO;
                check(window.closeTab(mine), "la scheda non si chiude");
                unsavedSource();
            }, System.nanoTime() + java.time.Duration.ofSeconds(60).toNanos());
        } catch (IOException e) {
            check(false, String.valueOf(e));
            end();
        }
    }

    /** All'uscita una bozza del sorgente resta aperta se si annulla. */
    private void unsavedSource() {
        ConnectionProfile profile = app.connections().byId("smoke-sqlite").orElseThrow();
        MetaNode view = new MetaNode(MetaKind.VIEW, "totali", null, null, null, null, "", false);
        window.openObject(profile, view, ObjectEditorTab.Page.SOURCE);
        ObjectEditorTab tab = (ObjectEditorTab) window.editorTabs().getSelectionModel().getSelectedItem();
        until("il sorgente della vista", () -> source(tab) != null && source(tab).getText().contains("SUM("), () -> {
            CodeArea code = source(tab);
            String original = code.getText();
            String draft = original + "\n-- bozza";
            code.replaceText(draft);
            questions.clear();
            reply = ButtonData.CANCEL_CLOSE;
            check(!window.close() && has(window, tab) && tab.hasUnsavedChanges() && code.getText().equals(draft),
                    "«Esci»: Annulla non conserva la bozza");
            check(questions.equals(List.of(I18n.t("objects.discardSource"))), "domande sul sorgente: " + questions);
            code.replaceText(original);
            check(window.closeTab(tab), "la scheda con il sorgente ripristinato non si chiude");
            end();
        });
    }

    private static CodeArea source(ObjectEditorTab tab) {
        return ProvaFile.nodes(tab.getContent()).filter(CodeArea.class::isInstance).map(CodeArea.class::cast)
                .filter(area -> I18n.t("access.sourceCode").equals(area.getAccessibleText()))
                .findFirst().orElse(null);
    }

    /** Nel processo della seconda copia: avvisa, parte senza le schede dell'altra e chiudendosi chiede. */
    private void runAsSecondCopy() {
        guard();
        watcher.setOnFinished(e -> {
            try {
                answer();
            } finally {
                watcher.playFromStart();
            }
        });
        watcher.play();
        window.restoreWorkspace();
        until("l'avviso della seconda copia", () -> !errors.isEmpty(), () -> {
            check(errors.getFirst().equals(I18n.t("workspace.secondCopy.text")), "avviso: " + errors);
            check(window.editorTabs().getTabs().stream().noneMatch(t -> t instanceof SqlEditorTab e
                    && e.text().contains("della prima")), "la seconda copia mostra le schede della prima");
            SqlEditorTab t = newEditor(window);
            t.code().appendText("select 'della seconda';\n");
            questions.clear();
            reply = ButtonData.CANCEL_CLOSE;
            check(!window.close() && has(window, t), "seconda copia, «Annulla»: chiusa");
            check(questions.size() == 1, "seconda copia: domande " + questions);
            reply = ButtonData.NO;
            check(window.close(), "seconda copia, «Non salvare»: resta aperta");
            app.close();
            System.out.println("SMOKE chiusura, seconda copia: problemi=" + failures);
            System.out.flush();
            Runtime.getRuntime().halt(failures.isEmpty() ? 0 : 1);
        });
    }

    /** Sul class path la classe main non estende Application. */
    static final class SecondCopyMain {
        private SecondCopyMain() {}

        public static void main(String[] args) {
            Application.launch(SecondCopy.class, args);
        }
    }

    /** L'app della seconda copia. */
    public static final class SecondCopy extends Application {
        @Override
        public void start(Stage stage) throws Exception {
            AppContext app = new AppContext();
            I18n.init(app.settings().language());
            MainWindowExtras.preload(app);
            MainWindow window = new MainWindow(app, stage);
            Fx.setOwner(stage);
            stage.setScene(window.scene());
            stage.show();
            new ChiusuraSmoke(stage, app, window).runAsSecondCopy();
        }
    }

    private void end() {
        watcher.stop();
        System.out.println("SMOKE chiusura: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }

    /** Risponde alla finestra aperta: un errore si chiude, una domanda ha i tre pulsanti del sistema. */
    private void answer() {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w == stage || !w.isShowing() || seen.contains(w)
                    || !(w.getScene().getRoot() instanceof DialogPane pane) || ProvaFile.waiting(pane)) {
                continue;
            }
            // Su Windows una finestra si vede già mentre si apre, prima che showAndWait aspetti: chiusa lì,
            // l'attesa non finirebbe più. Si risponde qualche giro dopo.
            if (System.nanoTime() - appeared.computeIfAbsent(w, k -> System.nanoTime()) < 300_000_000L) {
                continue;
            }
            seen.add(w);
            String text = pane.getContent() instanceof javafx.scene.control.TextArea area ? area.getText()
                    : pane.getContentText();
            if (pane.getButtonTypes().size() == 1) {
                errors.add(text);
                ((Button) pane.lookupButton(pane.getButtonTypes().getFirst())).fire();
                return;
            }
            questions.add(text);
            List<ButtonData> data = pane.getButtonTypes().stream().map(ButtonType::getButtonData).toList();
            List<ButtonData> expected = text.equals(I18n.t("objects.discardSource"))
                    ? List.of(ButtonData.OK_DONE, ButtonData.CANCEL_CLOSE)
                    : List.of(ButtonData.YES, ButtonData.NO, ButtonData.CANCEL_CLOSE);
            check(data.equals(expected),
                    "pulsanti: " + pane.getButtonTypes().stream().map(ButtonType::getText).toList() + " " + data);
            ButtonType chosen = pane.getButtonTypes().stream().filter(b -> b.getButtonData() == reply)
                    .findFirst().orElse(ButtonType.CANCEL);
            if (pane.lookupButton(chosen) instanceof Button button) {
                button.fire();
            } else {
                w.hide();
            }
            return;
        }
    }

    private static SqlEditorTab newEditor(MainWindow w) {
        w.openEditor(null, "", false);
        return current(w);
    }

    private static SqlEditorTab current(MainWindow w) {
        return (SqlEditorTab) w.editorTabs().getSelectionModel().getSelectedItem();
    }

    private static boolean has(MainWindow w, Tab tab) {
        return w.editorTabs().getTabs().contains(tab);
    }

    private static SqlEditorTab find(MainWindow w, Path file) {
        return w.editorTabs().getTabs().stream().filter(SqlEditorTab.class::isInstance)
                .map(SqlEditorTab.class::cast).filter(t -> file.equals(t.file())).findFirst().orElse(null);
    }

    private Path file(String name) {
        return file(name, "select 1;\n");
    }

    private Path file(String name, String sql) {
        try {
            if (dir == null) {
                dir = Files.createTempDirectory("deer-chiusura");
            }
            return Files.writeString(dir.resolve(name), sql);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            return "non si legge: " + e;
        }
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
            System.out.println("SMOKE chiusura FALLITO: " + what);
        }
    }

    private void until(String what, BooleanSupplier ready, Runnable then) {
        until(what, ready, then, System.nanoTime() + java.time.Duration.ofSeconds(20).toNanos());
    }

    /** Il passo dopo parte fuori dalle animazioni: lì una finestra modale non si può aprire. */
    private void until(String what, BooleanSupplier ready, Runnable then, long deadline) {
        if (ready.getAsBoolean()) {
            Platform.runLater(then);
            return;
        }
        if (System.nanoTime() > deadline) {
            check(false, "tempo scaduto aspettando " + what);
            end();
            return;
        }
        PauseTransition wait = new PauseTransition(Duration.millis(100));
        wait.setOnFinished(e -> until(what, ready, then, deadline));
        wait.play();
    }
}
