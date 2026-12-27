package deer.client.app;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.ModelFile;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.model.ModelDesignerWindow;
import deer.client.app.notebook.NotebookTab;
import deer.client.app.save.FileFermo;
import deer.client.app.simulation.Simulations;
import deer.client.app.tools.ScriptRunDialog;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TextField;
import javafx.scene.control.ToolBar;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

/**
 * {@code @include}, {@code @export}, «Esegui script», notebook e modelli con i
 * loro file fermi, usati dalle loro finestre: la chiamata torna subito e
 * l'effetto arriva dopo lo sblocco. L'apertura degli script con un file fermo
 * la prova {@link ScriptLentiSmoke}, che la CI non lancia; pannello Script, nuovo script e recenti li
 * prova {@link PannelloFermoSmoke}. Fa parte del modo «salvataggi», che risponde
 * alle domande; chiude ciò che apre.
 */
final class FileUtenteFinestreSmoke {
    private final AppContext app;
    private final MainWindow window;
    private final Consumer<Function<String, ButtonType>> answers;
    private final Consumer<String> fail;
    /** Dove vanno gli errori che la prova si aspetta; {@code null}: nessuno. */
    private final Consumer<List<String>> errors;
    private final Consumer<String> step;
    private final Runnable next;
    private final List<Tab> before = new ArrayList<>();
    private ConnectionProfile profile;
    private Path dir;

    FileUtenteFinestreSmoke(AppContext app, MainWindow window, Consumer<Function<String, ButtonType>> answers,
            Consumer<List<String>> errors, Consumer<String> fail, Consumer<String> step, Runnable next) {
        this.app = app;
        this.window = window;
        this.answers = answers;
        this.errors = errors;
        this.fail = fail;
        this.step = step;
        this.next = next;
    }

    void run() {
        try {
            dir = Files.createTempDirectory("deer-finestre-file");
            profile = app.connections().all().getFirst();
            before.addAll(window.editorTabs().getTabs());
            includeCancelled();
        } catch (IOException | InterruptedException e) {
            fail.accept("file di prova: " + e);
            next.run();
        }
    }

    private void includeCancelled() throws IOException, InterruptedException {
        Path included = file("incluso.sql", "SELECT 42 AS quarantadue;\n");
        SqlEditorTab tab = editor("@include \"" + included + "\"\n");
        FileFermo stuck = new FileFermo(app.writes(), included);
        tab.runScript();
        check(tab.preparingFile(), "@include: non aspetta il file");
        tab.runScript();
        check(tab.outputText().contains(I18n.t("editor.prepare.busy")),
                "@include chiesto due volte: la seconda richiesta non si dice");
        tab.cancel();
        check(!tab.preparingFile() && !tab.isRunning(), "@include annullato: l'editor risulta ancora occupato");
        stuck.sblocca();
        later(1.0, () -> {
            check(!tab.outputText().contains("quarantadue"), "@include annullato: eseguito lo stesso");
            guarded(() -> includeCancelledWhenRead(included));
        });
    }

    /** «Annulla» a lettura finita, con il risultato non ancora arrivato al thread JavaFX. */
    private void includeCancelledWhenRead(Path included) throws InterruptedException {
        SqlEditorTab tab = editor("@include \"" + included + "\"\n");
        FileFermo stuck = new FileFermo(app.writes(), included);
        tab.runScript();
        stuck.sblocca();
        // Il thread JavaFX occupato: la lettura finisce, il suo risultato resta in coda.
        Thread.sleep(2000);
        tab.cancel();
        later(1.0, () -> {
            check(tab.outputText().contains(I18n.t("editor.notExecuted")) && !tab.outputText().contains("quarantadue")
                    && !tab.isRunning(), "@include annullato a lettura finita: " + tab.outputText());
            guarded(() -> includeContextChanged(included, 0));
        });
    }

    /**
     * Con la lettura ferma cambiano, uno per volta, simulazione, schema e connessione: non si esegue
     * niente e l'output lo dice.
     */
    private void includeContextChanged(Path included, int change) throws IOException, InterruptedException {
        if (change == 3) {
            exportCancelled();
            return;
        }
        String what = List.of("simulazione", "schema", "connessione").get(change);
        // La riga in più dà a ogni editor il suo testo.
        SqlEditorTab tab = editor("-- " + what + "\n@include \"" + included + "\"\n");
        FileFermo stuck = new FileFermo(app.writes(), included);
        tab.runScript();
        check(tab.preparingFile(), "@include, " + what + ": non aspetta il file");
        BooleanSupplier changed = switch (change) {
            case 0 -> {
                // Un modello delle prove: senza, l'interruttore chiede di scaricare quello interno.
                Simulations.useModelForTests((system, user) -> CompletableFuture.completedFuture(""));
                tab.simulation().toggle().fire();
                yield () -> tab.simulation().active();
            }
            case 1 -> {
                tab.setActiveSchema("main");
                yield () -> tab.activeSchema().isPresent();
            }
            default -> {
                ToolBar bar = (ToolBar) ((VBox) ((BorderPane) tab.getContent()).getTop()).getChildren().getFirst();
                ((ComboBox<?>) bar.getItems().getFirst()).setValue(null);
                yield () -> tab.profile().isEmpty();
            }
        };
        until("il cambio di " + what, changed, () -> {
            stuck.sblocca();
            until("la fine dell'attesa, " + what, () -> !tab.preparingFile(), () -> later(0.5, () -> {
                check(tab.outputText().contains(I18n.t("editor.prepare.changed"))
                        && !tab.outputText().contains("quarantadue") && !tab.isRunning(),
                        "@include con " + what + " cambiata: " + tab.outputText());
                if (change == 0) {
                    tab.simulation().toggle().fire();
                    Simulations.useModelForTests(null);
                }
                guarded(() -> includeContextChanged(included, change + 1));
            }));
        });
    }

    private void exportCancelled() throws IOException, InterruptedException {
        Path csv = file("righe.csv", "esportazione di prima\n");
        SqlEditorTab tab = editor("@export \"" + csv + "\"\nSELECT 7 AS sette;\n");
        FileFermo stuck = new FileFermo(app.writes(), csv);
        tab.runScript();
        until("il file di @export in apertura", tab::preparingFile, () -> {
            tab.cancel();
            check(!tab.isRunning(), "@export annullato: l'editor risulta ancora occupato");
            stuck.sblocca();
            until("la coda di righe.csv", () -> app.writes().await(csv, Duration.ZERO), () -> later(0.5, () -> {
                check(read(csv).equals("esportazione di prima\n"), "@export annullato: il file è " + read(csv));
                guarded(this::notebookClosedWhileSaving);
            }));
        });
    }

    /** La scheda si chiude senza aspettare un file fermo; la scrittura arriva lo stesso. */
    private void notebookClosedWhileSaving() throws IOException, InterruptedException {
        Path file = notebookFile("chiuso.deernb");
        // Anche l'apertura, chiesta con il file fermo: la finestra non lo aspetta.
        FileFermo opening = new FileFermo(app.writes(), file);
        window.openFile(file);
        check(notebook(file) == null, "apertura di un notebook fermo: la scheda c'è già");
        opening.sblocca();
        until("la scheda di chiuso.deernb", () -> notebook(file) != null, () -> guarded(() -> {
            NotebookTab tab = notebook(file);
            retitle(tab, "salvato");
            FileFermo stuck = new FileFermo(app.writes(), file);
            tab.save(false);
            int[] asked = new int[1];
            answers.accept(text -> {
                asked[0]++;
                return new ButtonType(I18n.t("close.dontWait"));
            });
            check(window.closeTab(tab), "notebook con il file fermo: la scheda non si chiude");
            answers.accept(null);
            check(asked[0] == 1, "notebook con il file fermo: domande " + asked[0]);
            check(!window.editorTabs().getTabs().contains(tab), "la scheda del notebook è ancora aperta");
            stuck.sblocca();
            until("il notebook dopo lo sblocco", () -> read(file).contains("salvato"),
                    () -> guarded(this::quitWithStuckNotebook));
        }));
    }

    /**
     * Uscendo, del notebook lasciato non si richiede. Intanto arriva un'altra scheda, e il notebook dopo
     * si chiede ancora: con «Annulla» l'applicazione resta aperta. In una finestra secondaria, che non
     * torna con la sessione: quelli della principale non chiedono.
     */
    private void quitWithStuckNotebook() throws IOException {
        Path left = notebookFile("uscita-ferma.deernb");
        Path discarded = notebookFile("uscita-scartata.deernb");
        Path kept = notebookFile("uscita-tenuta.deernb");
        Path arriving = file("in-arrivo.sql", "select 'in arrivo';\n");
        // Uno dopo l'altro: le schede restano in quest'ordine, che è quello delle domande.
        MainWindow other = window.newWindow();
        other.openFile(left);
        until("il primo notebook", () -> notebook(other, left) != null, () -> {
            other.openFile(discarded);
            until("il secondo notebook", () -> notebook(other, discarded) != null, () -> {
                other.openFile(kept);
                quitAsking(other, left, discarded, kept, arriving);
            });
        });
    }

    private void quitAsking(MainWindow other, Path left, Path discarded, Path kept, Path arriving) {
        until("i tre notebook", () -> notebook(other, left) != null && notebook(other, discarded) != null
                && notebook(other, kept) != null, () -> guarded(() -> {
                    NotebookTab first = notebook(other, left);
                    retitle(first, "ferma");
                    retitle(notebook(other, discarded), "scartata");
                    retitle(notebook(other, kept), "tenuta");
                    FileFermo stuck = new FileFermo(app.writes(), left);
                    first.save(false);
                    List<String> asked = new ArrayList<>();
                    boolean[] opened = new boolean[1];
                    answers.accept(text -> {
                        if (text.contains(left.toString())) {
                            asked.add("uscire");
                            return ButtonType.OK;
                        }
                        if (text.contains("uscita-scartata") && text.contains("uscita-tenuta")) {
                            // Una domanda sola per i due notebook.
                            if (!opened[0]) {
                                opened[0] = true;
                                other.openFile(arriving);
                            }
                            if (editors(other, arriving).isEmpty()) {
                                return null;
                            }
                            asked.add("notebook");
                            return ButtonType.CANCEL;
                        }
                        asked.add(text);
                        return ButtonType.CANCEL;
                    });
                    boolean closed = window.close();
                    answers.accept(null);
                    check(!closed, "con «Annulla» la finestra si è chiusa");
                    check(asked.equals(List.of("uscire", "notebook")), "domande all'uscita: " + asked);
                    stuck.sblocca();
                    until("il notebook lasciato, salvato", () -> !first.getText().endsWith("•"), () -> guarded(() -> {
                        discard(other);
                        quitFromSecondaryWindow(first);
                    }));
                }));
    }

    /**
     * Il notebook con il file fermo sta in una finestra secondaria: uscendo si chiede una volta sola, e la
     * finestra si chiude senza richiedere.
     */
    private void quitFromSecondaryWindow(NotebookTab saved) throws IOException {
        Path left = notebookFile("seconda-ferma.deernb");
        MainWindow other = window.newWindow();
        // Ferma l'uscita il notebook da salvare di un'altra finestra, che si chiude dopo.
        MainWindow last = window.newWindow();
        last.newNotebook().changed();
        other.openFile(left);
        until("il notebook nella seconda finestra", () -> notebook(other, left) != null, () -> guarded(() -> {
            NotebookTab second = notebook(other, left);
            retitle(second, "ferma");
            FileFermo stuck = new FileFermo(app.writes(), left);
            second.save(false);
            List<String> asked = new ArrayList<>();
            answers.accept(text -> {
                if (text.contains(left.toString())) {
                    asked.add("uscire");
                    return ButtonType.OK;
                }
                asked.add(text.contains("seconda-ferma") ? "di nuovo la seconda" : "ultima");
                return ButtonType.CANCEL;
            });
            boolean closed = window.close();
            answers.accept(null);
            check(!closed, "con «Annulla» la finestra principale si è chiusa");
            check(asked.equals(List.of("uscire", "ultima")),
                    "domande all'uscita con due finestre: " + asked);
            // La domanda viene prima di chiudere qualcosa: «Annulla» lascia aperte tutte le finestre.
            check(other.stage().isShowing(), "con «Annulla» la seconda finestra si è chiusa");
            discard(last);
            stuck.sblocca();
            until("il notebook della seconda finestra sul file",
                    () -> read(left).contains("ferma") && !second.getText().endsWith("•"), () -> guarded(() -> {
                        check(other.close(), "la seconda finestra non si chiude");
                        other.stage().hide();
                        quitWithFailedExport(saved);
                    }));
        }));
    }

    /** Chiude una finestra secondaria senza salvare i suoi notebook. */
    private void discard(MainWindow other) {
        answers.accept(text -> new ButtonType(I18n.t("editor.unsaved.discard")));
        check(other.close(), "la finestra secondaria non si chiude");
        answers.accept(null);
        other.stage().hide();
    }

    /** Un'esportazione finita male mentre si esce: un errore solo e l'applicazione resta aperta. */
    private void quitWithFailedExport(NotebookTab tab) throws IOException, InterruptedException {
        // Al posto del file c'è una cartella.
        Path target = Files.createDirectory(dir.resolve("esportazione.html"));
        List<String> shown = new ArrayList<>();
        errors.accept(shown);
        var exported = tab.export(target, false);
        check(!window.close(), "esportazione fallita in uscita: la finestra si è chiusa");
        until("l'esito dell'esportazione fallita", exported::isDone, () -> later(0.5, () -> {
            errors.accept(null);
            check(shown.size() == 1, "esportazione fallita in uscita: errori " + shown);
            guarded(this::model);
        }));
    }

    private void model() throws IOException, InterruptedException {
        Path file = dir.resolve("modello." + ModelFile.EXTENSION);
        ModelFile.write(DataModel.empty("uno"), file);
        ModelDesignerWindow designer = ModelDesignerWindow.show(app);
        FileFermo opening = new FileFermo(app.writes(), file);
        var loaded = designer.load(file);
        check(!loaded.isDone(), "modello: l'apertura ha aspettato il file fermo");
        opening.sblocca();
        until("il modello aperto", loaded::isDone, () -> guarded(() -> {
            check("uno".equals(designer.model().name()), "modello aperto: " + designer.model().name());
            designer.change(m -> m.withName("due"));
            FileFermo saving = new FileFermo(app.writes(), file);
            designer.save(file);
            designer.save(file);
            var saved = designer.save(file);
            check(!saved.isDone() && !designer.dirty(), "modello: il salvataggio in attesa non ha tutto");
            // Tornati a ciò che è nel file mentre si salva altro: resta da salvare.
            designer.undo();
            check(designer.dirty(), "modello: annullata la modifica in salvataggio, risulta salvato");
            designer.redo();
            check(!mayClose(designer, ButtonType.CANCEL), "modello: «Annulla» nell'attesa chiude la finestra");
            check(mayClose(designer, new ButtonType(I18n.t("close.dontWait"))),
                    "modello: la finestra non si chiude senza aspettare");
            saving.sblocca();
            until("il modello salvato", () -> saved.isDone() && !designer.dirty(), () -> guarded(() -> {
                check(read(file).contains("due"), "modello sul file: " + read(file));
                designer.stage().close();
                scriptDialog();
            }));
        }));
    }

    /** La richiesta di chiusura della finestra del modello, con la risposta data. */
    private boolean mayClose(ModelDesignerWindow designer, ButtonType answer) {
        WindowEvent request = new WindowEvent(designer.stage(), WindowEvent.WINDOW_CLOSE_REQUEST);
        answers.accept(text -> answer);
        designer.stage().getOnCloseRequest().handle(request);
        answers.accept(null);
        return !request.isConsumed();
    }

    private void scriptDialog() throws IOException {
        Path script = file("esegui.sql", "SELECT 1;\nSELECT 2;\n");
        ScriptRunDialog.show(app, profile);
        String title = I18n.t("tools.script.title", profile.name());
        until("la finestra «Esegui script»", () -> stage(title) != null, () -> guarded(() -> {
            Stage tool = stage(title);
            Parent root = tool.getScene().getRoot();
            ((TextField) root.lookup(".text-field")).setText(script.toString());
            Button run = root.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(b -> I18n.t("tools.script.run").equals(b.getText())).findFirst().orElseThrow();
            List<String> asked = new ArrayList<>();
            answers.accept(text -> {
                asked.add(text);
                return ButtonType.CANCEL;
            });
            FileFermo stuck = new FileFermo(app.writes(), script);
            run.fire();
            run.fire();
            check(run.isDisabled() && asked.isEmpty(), "«Esegui script»: non aspetta il file");
            stuck.sblocca();
            until("la conferma di «Esegui script»", () -> !asked.isEmpty(), () -> later(1.0, () -> {
                check(asked.size() == 1, "«Esegui script»: conferme " + asked.size());
                asked.clear();
                guarded(() -> scriptCancelledWhenRead(tool, run, script, asked));
            }));
        }));
    }

    /** «Annulla» a lettura finita, con il testo non ancora arrivato al thread JavaFX. */
    private void scriptCancelledWhenRead(Stage tool, Button run, Path script, List<String> asked)
            throws InterruptedException {
        Button cancel = tool.getScene().getRoot().lookupAll(".button").stream().filter(Button.class::isInstance)
                .map(Button.class::cast).filter(b -> I18n.t("export.cancel").equals(b.getText())).findFirst()
                .orElseThrow();
        FileFermo stuck = new FileFermo(app.writes(), script);
        run.fire();
        stuck.sblocca();
        // Il thread JavaFX occupato: la lettura finisce, il suo risultato resta in coda.
        Thread.sleep(2000);
        cancel.fire();
        later(1.0, () -> {
            check(asked.isEmpty() && !run.isDisabled(),
                    "«Esegui script» annullato a lettura finita: conferme " + asked.size());
            tool.close();
            cleanUp();
        });
    }

    private void cleanUp() {
        // Di un notebook non salvato si scartano le modifiche.
        answers.accept(text -> new ButtonType(I18n.t("editor.unsaved.discard")));
        for (Tab tab : List.copyOf(window.editorTabs().getTabs())) {
            if (!before.contains(tab)) {
                check(window.closeTab(tab), "non si chiude: " + tab.getText());
            }
        }
        answers.accept(null);
        System.out.println("SMOKE salvataggi: script, notebook e modelli con i file fermi provati");
        new PannelloFermoSmoke(app, window, answers, fail, step, next).run();
    }

    private SqlEditorTab editor(String text) {
        window.openEditor(profile, text, false);
        return (SqlEditorTab) window.editorTabs().getSelectionModel().getSelectedItem();
    }

    private List<SqlEditorTab> editors(Path file) {
        return editors(window, file);
    }

    private static List<SqlEditorTab> editors(MainWindow where, Path file) {
        return where.editorTabs().getTabs().stream().filter(SqlEditorTab.class::isInstance)
                .map(SqlEditorTab.class::cast).filter(t -> file.equals(t.file())).toList();
    }

    private NotebookTab notebook(Path file) {
        return notebook(window, file);
    }

    private static NotebookTab notebook(MainWindow where, Path file) {
        return where.editorTabs().getTabs().stream().filter(NotebookTab.class::isInstance)
                .map(NotebookTab.class::cast).filter(t -> file.equals(t.destination())).findFirst().orElse(null);
    }

    private static void retitle(NotebookTab tab, String title) {
        // La pagina sta nello ScrollPane, che la mette nella scena solo quando si disegna.
        ScrollPane scroll = (ScrollPane) ((BorderPane) tab.getContent()).getCenter();
        ((TextField) ((Parent) scroll.getContent()).lookup(".nb-title")).setText(title);
    }

    private static Stage stage(String title) {
        return Window.getWindows().stream().filter(Stage.class::isInstance).map(Stage.class::cast)
                .filter(s -> s.isShowing() && title.equals(s.getTitle())).findFirst().orElse(null);
    }

    private Path file(String name, String text) throws IOException {
        return Files.writeString(dir.resolve(name), text);
    }

    private Path notebookFile(String name) throws IOException {
        return file(name, "{\"format\":1,\"title\":\"Prova\",\"cells\":["
                + "{\"id\":\"a\",\"kind\":\"markdown\",\"text\":\"# Prova\"}]}");
    }

    private String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            return "non si legge: " + e;
        }
    }

    /** Un passo della prova: un errore la chiude e passa al resto. */
    @FunctionalInterface
    private interface Part {
        void run() throws IOException, InterruptedException;
    }

    private void guarded(Part part) {
        try {
            part.run();
        } catch (IOException | InterruptedException e) {
            fail.accept("file di prova: " + e);
            next.run();
        }
    }

    private void until(String what, BooleanSupplier ready, Runnable then) {
        until(what, ready, then, 300);
    }

    private void until(String what, BooleanSupplier ready, Runnable then, int tries) {
        step.accept(what);
        if (ready.getAsBoolean()) {
            then.run();
        } else if (tries == 0) {
            fail.accept("non arriva: " + what);
            next.run();
        } else {
            later(0.1, () -> until(what, ready, then, tries - 1));
        }
    }

    private static void later(double seconds, Runnable action) {
        PauseTransition pause = new PauseTransition(javafx.util.Duration.seconds(seconds));
        pause.setOnFinished(e -> Platform.runLater(action));
        pause.play();
    }

    private void check(boolean ok, String problem) {
        if (!ok) {
            fail.accept(problem);
        }
    }
}
