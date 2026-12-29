package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.notebook.Notebook;
import deer.client.app.notebook.NotebookFile;
import deer.client.app.notebook.NotebookTab;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Labeled;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;

/**
 * Il modo «riapertura» di {@link UiSmoke}: un notebook mai salvato, uno
 * salvato, uno salvato e poi modificato, uno il cui file sparisce, una tabella
 * e un editor. La sessione si salva come ogni 30 secondi, le schede spariscono
 * senza chiudersi, come con il processo terminato, e la sessione si ripristina:
 * devono tornare tutte, nell'ordine di prima. Si costruisce solo ciò che si
 * sceglie, e la tabella aspetta che la connessione sia aperta.
 */
final class RiaperturaSmoke {
    private static final int NEVER_SAVED = 0;
    private static final int SAVED = 1;
    private static final int TABLE = 2;
    private static final int EDITOR = 3;
    private static final int CHANGED = 4;
    private static final int GONE = 5;

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final ProvaFile prova = new ProvaFile("riapertura");
    private TabPane tabs;

    RiaperturaSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
    }

    void run(Consumer<Boolean> done) {
        prova.run(this::steps, done);
    }

    private void steps() throws Exception {
        Path dir = Files.createTempDirectory("deer-riapertura");
        Path saved = notebook(dir.resolve("salvato.deernb"), "Salvato");
        Path changed = notebook(dir.resolve("modificato.deernb"), "Prima");
        Path gone = notebook(dir.resolve("sparito.deernb"), "Sparito");
        // Il TabPane preso dalla scena: MainWindow.editorTabs() costruirebbe gli editor in attesa.
        tabs = fx(() -> (TabPane) stage.getScene().getRoot().lookup(".editor-tabs"));
        act(() -> tabs.getTabs().clear());

        act(() -> retitle(window.newNotebook(), "Mai salvato"));
        open(saved);
        act(() -> window.openObject(profile, new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "",
                false), ObjectEditorTab.Page.DATA));
        act(() -> window.openEditor(profile, "SELECT 3 AS editor", false));
        // Scritto da chi usa l'app: senza file resta da salvare, prima e dopo.
        act(() -> ((SqlEditorTab) tabs.getSelectionModel().getSelectedItem()).code().appendText(";"));
        open(changed);
        act(() -> retitle((NotebookTab) tab(CHANGED), "Dopo"));
        open(gone);
        // La stessa tabella con lo schema scritto: due titoli da distinguere, prima e dopo.
        act(() -> window.openObject(profile, new MetaNode(MetaKind.TABLE, "clienti", null, "main", null, null, "",
                false), ObjectEditorTab.Page.DATA));
        require("le righe della tabella", () -> fx(this::rows));
        act(() -> tabs.getSelectionModel().select(NEVER_SAVED));
        List<String> before = titles();
        prova.check(before.size() == 7 && !before.getLast().equals(before.get(TABLE))
                        && before.get(NEVER_SAVED).endsWith("•") && before.get(CHANGED).endsWith("•"),
                "le schede da ritrovare sono " + before);

        act(window::saveWorkspace);
        app.writes().drain(AppContext.WRITE_LIMIT);
        Files.delete(gone);
        String session = Files.readString(app.platform().directories().data().resolve("session.json"));
        prova.check(!session.contains("riga riservata"), "la sessione contiene i risultati di un notebook");
        // Come un processo terminato: nessuna scheda si chiude, nessuno chiede niente.
        act(() -> tabs.getTabs().clear());
        act(() -> app.sessions().disconnect(profile.id()));
        // Come all'avvio: la sessione si legge fuori dal thread JavaFX.
        app.preloadWorkspace();
        act(window::restoreWorkspace);

        prova.check(titles().equals(before), "tornano le schede " + titles() + " invece di " + before);
        if (!titles().equals(before)) {
            return;
        }
        prova.check(fx(() -> tabs.getSelectionModel().getSelectedIndex()) == NEVER_SAVED,
                "la scheda scelta non è quella di prima");
        require("il notebook mai salvato", () -> fx(() -> tab(NEVER_SAVED) instanceof NotebookTab));
        prova.check(fx(() -> tabs.getTabs().stream().filter(t -> t instanceof NotebookTab
                || t instanceof ObjectEditorTab || t instanceof SqlEditorTab).count()) == 1,
                "si sono costruite anche schede non scelte");
        NotebookTab never = (NotebookTab) fx(() -> tab(NEVER_SAVED));
        prova.check(fx(() -> never.isDirty() && never.file() == null && never.notebook().title().equals("Mai salvato")
                && never.notebook().cells().size() == 2), "il notebook mai salvato non è quello di prima");

        // Aperto di nuovo dal menu è la scheda in attesa, non un'altra.
        act(() -> window.openFile(saved));
        require("il notebook salvato", () -> fx(() -> tab(SAVED) instanceof NotebookTab));
        NotebookTab clean = (NotebookTab) fx(() -> tab(SAVED));
        prova.check(fx(() -> !clean.isDirty() && saved.equals(clean.file()) && result(clean)),
                "il notebook salvato non è come il suo file");

        choose(TABLE);
        Thread.sleep(1000);
        prova.check(!app.sessions().isOpen(profile.id()) && !app.sessions().isConnecting(profile.id())
                && fx(() -> !(tab(TABLE) instanceof ObjectEditorTab)), "la tabella ha aperto la connessione da sola");
        act(window::saveWorkspace);
        prova.check(titles().equals(before), "con la tabella in attesa le schede sono " + titles());
        act(() -> button(TABLE).fire());
        require("la tabella con la connessione aperta", () -> fx(() -> tab(TABLE) instanceof ObjectEditorTab));
        require("le righe della tabella riaperta", () -> fx(this::rows));

        // Ancora in attesa, chiede come il notebook aperto; con «Annulla» resta.
        Platform.runLater(() -> window.closeTab(tab(CHANGED)));
        Stage question = ProvaFile.awaitWindow(I18n.t("editor.unsaved.title"));
        act(() -> ((Button) ((DialogPane) question.getScene().getRoot()).lookupButton(ButtonType.CANCEL)).fire());
        prova.check(titles().equals(before), "annullata la chiusura le schede sono " + titles());

        choose(CHANGED);
        require("il notebook modificato", () -> fx(() -> tab(CHANGED) instanceof NotebookTab));
        NotebookTab dirty = (NotebookTab) fx(() -> tab(CHANGED));
        prova.check(fx(() -> dirty.isDirty() && changed.equals(dirty.file())
                && dirty.notebook().title().equals("Dopo") && result(dirty)),
                "il notebook modificato non ha le modifiche, o ha perso i risultati del file");
        prova.check(NotebookFile.read(changed).title().equals("Prima"), "il file è stato scritto senza chiederlo");

        // Cambiato da un altro programma: salvare chiede, e «Annulla» lascia tutto com'è.
        notebook(changed, "Esterno");
        Platform.runLater(() -> dirty.save(false));
        Stage external = ProvaFile.awaitWindow(I18n.t("save.external.title"));
        act(() -> ((Button) ((DialogPane) external.getScene().getRoot()).lookupButton(ButtonType.CANCEL)).fire());
        prova.check(fx(dirty::isDirty) && NotebookFile.read(changed).title().equals("Esterno"),
                "il notebook cambiato da fuori è stato sovrascritto con «Annulla»");

        choose(GONE);
        require("l'avviso del file sparito", () -> fx(() -> text(GONE).contains(gone.toString())));
        choose(EDITOR);
        require("l'editor", () -> fx(() -> tab(EDITOR) instanceof SqlEditorTab));

        // Le ultime modifiche si salvano da sole appena chi scrive si ferma, prima dei 30 secondi.
        Path stored = app.platform().directories().data().resolve("session.json");
        act(() -> {
            ((SqlEditorTab) tab(EDITOR)).code().appendText("-- appena scritto");
            retitle((NotebookTab) tab(NEVER_SAVED), "Appena rinominato");
        });
        long edited = System.nanoTime();
        require("le ultime modifiche nella sessione", () -> {
            String now = Files.readString(stored);
            return now.contains("-- appena scritto") && now.contains("Appena rinominato");
        });
        prova.check(System.nanoTime() - edited < 10_000_000_000L, "la sessione si è salvata tardi");
        act(() -> retitle((NotebookTab) tab(NEVER_SAVED), "Mai salvato"));

        // Il file torna: basta riprovare. E la sessione ha ancora tutto.
        notebook(gone, "Sparito");
        choose(GONE);
        act(() -> {
            if (!(tab(GONE) instanceof NotebookTab)) {
                button(GONE).fire();
            }
        });
        require("il notebook del file tornato", () -> fx(() -> tab(GONE) instanceof NotebookTab));
        prova.check(titles().equals(before), "alla fine le schede sono " + titles());
        act(() -> tabs.getTabs().clear());
    }

    private static Path notebook(Path file, String title) throws java.io.IOException {
        Notebook.Result result = new Notebook.Result("2026-12-24T08:00:00Z", 1, false, null, null,
                List.of(new Notebook.Column("nome", "TEXT", java.sql.Types.VARCHAR)), null,
                List.of(List.of("riga riservata")));
        NotebookFile.write(new Notebook(Notebook.FORMAT, title, null, List.of(new Notebook.Cell("a", Notebook.Kind.SQL,
                "q1", null, "SELECT nome FROM clienti", null, result))), file);
        return file;
    }

    /** Vero se la prima cella mostra il risultato salvato nel file. */
    private static boolean result(NotebookTab tab) {
        return tab.notebook().cells().getFirst().result() != null;
    }

    private void open(Path file) throws Exception {
        int count = fx(() -> tabs.getTabs().size());
        act(() -> window.openFile(file));
        require("la scheda di " + file.getFileName(), () -> fx(() -> tabs.getTabs().size() == count + 1));
    }

    private void choose(int index) throws Exception {
        act(() -> tabs.getSelectionModel().select(index));
    }

    private Tab tab(int index) {
        return tabs.getTabs().get(index);
    }

    private List<String> titles() throws Exception {
        return fx(() -> tabs.getTabs().stream().map(Tab::getText).toList());
    }

    /** Vero se la scheda Dati mostra i tre clienti. */
    private boolean rows() {
        return tab(TABLE) instanceof ObjectEditorTab table && nodes(table.getContent()).anyMatch(
                n -> n instanceof TableView<?> t && !t.getItems().isEmpty() && t.getItems().getFirst() instanceof List<?>
                        && t.getItems().size() == 3);
    }

    private String text(int index) {
        Node content = tab(index).getContent();
        return content == null ? "" : String.join("\n", nodes(content).filter(Labeled.class::isInstance)
                .map(n -> String.valueOf(((Labeled) n).getText())).toList());
    }

    private Button button(int index) {
        return (Button) nodes(tab(index).getContent()).filter(Button.class::isInstance).findFirst().orElseThrow();
    }

    private static void retitle(NotebookTab tab, String title) {
        // La pagina sta nello ScrollPane, che la mette nella scena solo quando si disegna.
        ScrollPane scroll = (ScrollPane) ((BorderPane) tab.getContent()).getCenter();
        ((TextField) ((Parent) scroll.getContent()).lookup(".nb-title")).setText(title);
    }

    private static void act(Runnable action) throws Exception {
        fx(() -> {
            action.run();
            return null;
        });
    }

    private static void require(String what, Callable<Boolean> ready) throws Exception {
        if (!await(ready)) {
            throw new IllegalStateException("non arriva: " + what);
        }
    }
}
