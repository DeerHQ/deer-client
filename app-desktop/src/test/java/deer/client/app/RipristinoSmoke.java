package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.beans.value.ChangeListener;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Il modo «ripristino» di {@link UiSmoke}: il ripristino progressivo della
 * sessione. Scrive una sessione con otto editor (uno con un file),
 * la ripristina e controlla che subito ci siano tutte le schede, nell'ordine
 * e con i titoli salvati, che la scelta sia quella salvata e che dopo il
 * primo disegno solo lei abbia il suo editor, con il fuoco, che ci resta e
 * riceve il primo carattere; che la sessione salvata in quel momento sia
 * quella di prima; che le altre restino in attesa finché non si scelgono, e
 * scelte siano un editor con il loro testo, la loro connessione e il loro
 * file; che «Salva tutto» costruisca solo la scheda con
 * modifiche da scrivere; che uno script senza file resti da salvare; e
 * che la sessione salvata sia ancora la stessa.
 * Poi il workspace con nome: letto in anticipo all'avvio, e ripristinato
 * allo stesso modo quando ci si passa dal menu.
 */
final class RipristinoSmoke {
    private static final int EDITORS = 8;
    private static final int SELECTED = 3;
    /** Una scheda con un file e un testo che non è nel file. */
    private static final int UNSAVED = 6;
    private static final String NAMED = "ripristino a nome";
    /** Quanto si aspetta il fuoco, e poi quanto lo si guarda restare: secondi. */
    private static final double FOCUS_LIMIT = 15;
    private static final double FOCUS_HOLD = 1.5;

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final List<String> failures = new ArrayList<>();
    private final List<WorkspaceState.Editor> saved = new ArrayList<>();
    private TabPane tabs;
    private Path changed;
    private final FocusWatch focus = new FocusWatch();
    private final ChangeListener<Node> watching =
            (o, was, now) -> focus.seen(String.valueOf(now), inChosenEditor(now));

    RipristinoSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
    }

    void run() {
        try {
            Path script = Files.createTempFile("deer-ripristino", ".sql");
            script.toFile().deleteOnExit();
            Files.writeString(script, "SELECT 5 AS da_file;\n", StandardCharsets.UTF_8);
            changed = Files.createTempFile("deer-ripristino-modificato", ".sql");
            changed.toFile().deleteOnExit();
            Files.writeString(changed, "SELECT 6 AS vecchia;\n", StandardCharsets.UTF_8);
            // Il file è ancora com'era quando la scheda lo ha letto: «Salva tutto» lo può scrivere.
            String stamp = "sha256:" + java.util.HexFormat.of().formatHex(java.security.MessageDigest
                    .getInstance("SHA-256").digest(Files.readAllBytes(changed)));
            for (int i = 0; i < EDITORS; i++) {
                boolean file = i == 5 || i == UNSAVED;
                saved.add(new WorkspaceState.Editor("Scheda " + (i + 1), i % 2 == 0 ? profile.id() : "",
                        i == UNSAVED ? "SELECT 6 AS modificata;\n" : file ? "SELECT 5 AS da_file;\n" : "SELECT " + i + " AS scheda;\n-- " + "riga ".repeat(i),
                        i == UNSAVED ? changed.toString() : file ? script.toString() : "", "", i == UNSAVED,
                        i == UNSAVED ? stamp : ""));
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        app.writeWorkspace(new WorkspaceState(saved, SELECTED));
        window.restoreWorkspace();
        // Il TabPane preso dalla scena: MainWindow.editorTabs() finirebbe il ripristino.
        tabs = (TabPane) stage.getScene().getRoot().lookup(".editor-tabs");
        check(tabs != null, "TabPane degli editor non trovato");
        if (tabs == null) {
            finish();
            return;
        }
        shape("subito");
        check(built().isEmpty(), "prima del primo disegno ci sono già gli editor " + built());
        // Salvata adesso, con tutte le schede ancora da costruire, la sessione è quella di prima.
        window.saveWorkspace();
        sameSession("salvata durante il ripristino");
        // Da adesso, prima di ogni disegno: uno spostamento anche breve non sfugge.
        Node owner = stage.getScene().getFocusOwner();
        focus.seen(String.valueOf(owner), inChosenEditor(owner));
        stage.getScene().focusOwnerProperty().addListener(watching);
        awaitFocus(System.nanoTime() + (long) (FOCUS_LIMIT * 1e9));
    }

    /**
     * Il fuoco arriva qualche disegno dopo l'editor, e sotto carico un'attesa fissa può scadere
     * prima: si aspetta che arrivi, con un limite, poi si guarda che resti.
     */
    private void awaitFocus(long deadline) {
        if (focus.arrived() || System.nanoTime() > deadline) {
            later(FOCUS_HOLD, this::afterFirstFrame);
        } else {
            later(0.05, () -> awaitFocus(deadline));
        }
    }

    private boolean inChosenEditor(Node node) {
        return tabs.getTabs().get(SELECTED) instanceof SqlEditorTab e && e.code() == node;
    }

    private void afterFirstFrame() {
        shape("dopo il primo disegno");
        check(built().equals(List.of(SELECTED)), "dopo il primo disegno gli editor costruiti sono " + built());
        check(tabs.getSelectionModel().getSelectedItem() instanceof SqlEditorTab e
                && e.code().getText().equals(saved.get(SELECTED).text()), "la scheda scelta non ha il suo testo");
        stage.getScene().focusOwnerProperty().removeListener(watching);
        focus.problem().ifPresent(problem -> check(false, problem));
        check(tabs.getSelectionModel().getSelectedItem() instanceof SqlEditorTab e && e.code().isFocused(),
                "il fuoco non è nell'editor scelto: " + stage.getScene().getFocusOwner());
        typeFirstCharacter();
        // Una scheda si costruisce quando si sceglie, al suo posto.
        tabs.getSelectionModel().select(EDITORS - 1);
        later(0.5, () -> {
            checkEditor(EDITORS - 1, "scelta");
            check(tabs.getSelectionModel().getSelectedIndex() == EDITORS - 1, "la scelta non è rimasta sull'ultima: "
                    + tabs.getSelectionModel().getSelectedIndex());
            shapeTitles("dopo la scelta");
            tabs.getSelectionModel().select(SELECTED);
            check(built().equals(List.of(SELECTED, EDITORS - 1)), "senza sceglierle si sono costruite " + built());
            window.saveWorkspace();
            sameSession("salvata con delle schede in attesa");
            // «Salva tutto» scrive la scheda modificata, che quindi si costruisce; le altre no.
            window.saveAll();
            later(1, this::end);
        });
    }

    /** Un tasto a chi ha il fuoco, come da tastiera: deve finire nell'editor scelto. */
    private void typeFirstCharacter() {
        Node owner = stage.getScene().getFocusOwner();
        if (!(tabs.getSelectionModel().getSelectedItem() instanceof SqlEditorTab e) || owner == null) {
            check(false, "nessun editor o nessun fuoco a cui scrivere");
            return;
        }
        int caret = e.code().getCaretPosition();
        String before = e.code().getText();
        // Non una lettera: aprirebbe il completamento.
        Event.fireEvent(owner, new KeyEvent(KeyEvent.KEY_TYPED, ";", "", KeyCode.UNDEFINED, false, false,
                false, false));
        boolean typed = e.code().getText().equals(new StringBuilder(before).insert(caret, ';').toString());
        check(typed, "il primo carattere digitato non è andato nell'editor scelto");
        if (typed) {
            // Il resto della prova confronta i testi con quelli salvati.
            e.code().deleteText(caret, caret + 1);
        }
    }

    /** Le posizioni delle schede che hanno il loro editor. */
    private List<Integer> built() {
        return java.util.stream.IntStream.range(0, tabs.getTabs().size())
                .filter(i -> tabs.getTabs().get(i) instanceof SqlEditorTab).boxed().toList();
    }

    private void end() {
        check(built().equals(List.of(SELECTED, UNSAVED, EDITORS - 1)), "«Salva tutto» ha lasciato gli editor " + built());
        try {
            check(Files.readString(changed).equals(saved.get(UNSAVED).text()), "«Salva tutto» non ha scritto il file");
        } catch (IOException e) {
            check(false, "file di «Salva tutto»: " + e);
        }
        saved.set(UNSAVED, new WorkspaceState.Editor("", saved.get(UNSAVED).connectionId(),
                saved.get(UNSAVED).text(), changed.toString()));
        shape("dopo «Salva tutto»");
        next(0);
    }

    /** Sceglie le schede una dopo l'altra: ognuna deve diventare il suo editor. */
    private void next(int i) {
        if (i < EDITORS) {
            tabs.getSelectionModel().select(i);
            later(0.3, () -> {
                checkEditor(i, "scelta alla fine");
                next(i + 1);
            });
            return;
        }
        tabs.getSelectionModel().select(SELECTED);
        shape("alla fine");
        window.saveWorkspace();
        sameSession("salvata alla fine");
        System.out.println("SMOKE ripristino: schede=" + tabs.getTabs().size() + " scelta="
                + tabs.getSelectionModel().getSelectedIndex() + " problemi=" + failures);
        named();
    }

    private void checkEditor(int i, String when) {
        WorkspaceState.Editor want = saved.get(i);
        if (!(tabs.getTabs().get(i) instanceof SqlEditorTab e)) {
            check(false, when + ": la scheda " + (i + 1) + " non è un editor");
            return;
        }
        check(e.getContent() != null, when + ": la scheda " + (i + 1) + " non mostra il suo contenuto");
        check(e.code().getText().equals(want.text()), when + ": testo della scheda " + (i + 1));
        check(e.profile().map(ConnectionProfile::id).orElse("").equals(want.connectionId()),
                when + ": connessione della scheda " + (i + 1));
        check((e.file() == null ? "" : e.file().toString()).equals(want.file()), when + ": file della scheda " + (i + 1));
    }

    /**
     * Il workspace con nome: letto dal thread dell'avvio insieme alla
     * sessione, e un cambio di workspace che costruisce solo la scheda scelta.
     */
    private void named() {
        var settings = deer.client.app.shell.ShellSettings.current();
        try {
            MainWindowExtras.workspaces(app).write(NAMED, new WorkspaceState(saved, SELECTED));
            settings.update(p -> p.withWorkspace(NAMED));
            app.preloadWorkspace();
            settings.update(p -> p.withWorkspace(""));
            app.readWorkspace(); // la sessione predefinita letta in anticipo: qui non serve
            // Tolto il file, la prima lettura viene ancora da quella in anticipo; la seconda no.
            MainWindowExtras.workspaces(app).write(NAMED, WorkspaceState.empty());
            check(app.readWorkspace(NAMED).editors().size() == EDITORS, "workspace con nome non letto in anticipo");
            check(app.readWorkspace(NAMED).editors().isEmpty(), "workspace con nome letto in anticipo due volte");
            MainWindowExtras.workspaces(app).write(NAMED, new WorkspaceState(saved, SELECTED));
        } catch (IOException | RuntimeException e) {
            check(false, "workspace con nome: " + e);
            finish();
            return;
        }
        check(window.switchWorkspace(NAMED), "il cambio di workspace è stato rifiutato");
        shape("dopo il cambio");
        later(2.5, () -> {
            check(built().equals(List.of(SELECTED)), "dopo il cambio gli editor costruiti sono " + built());
            shape("dopo il cambio, alla fine");
            check(window.switchWorkspace(""), "il ritorno al predefinito è stato rifiutato");
            later(2.5, () -> {
                shape("di nuovo nel predefinito");
                System.out.println("SMOKE ripristino, workspace con nome: problemi=" + failures);
                finish();
            });
        });
    }

    /** Stesse schede, stesso ordine, stessi titoli, stessa scelta. */
    private void shape(String when) {
        shapeTitles(when);
        check(tabs.getSelectionModel().getSelectedIndex() == SELECTED, when + ": la scheda scelta è "
                + tabs.getSelectionModel().getSelectedIndex());
    }

    private void shapeTitles(String when) {
        List<String> titles = tabs.getTabs().stream().map(Tab::getText).toList();
        List<String> want = saved.stream().map(e -> (e.file().isBlank() ? e.title()
                : Path.of(e.file()).getFileName().toString()) + (e.unsaved() || e.file().isBlank() ? " •" : "")).toList();
        check(titles.equals(want), when + ": schede " + titles + " invece di " + want);
    }

    private void sameSession(String when) {
        WorkspaceState now = app.readWorkspace();
        check(now.selected() == SELECTED, when + ": scelta " + now.selected());
        check(now.editors().size() == EDITORS, when + ": editor " + now.editors().size());
        for (int i = 0; i < Math.min(EDITORS, now.editors().size()); i++) {
            WorkspaceState.Editor a = saved.get(i);
            WorkspaceState.Editor b = now.editors().get(i);
            String title = a.file().isBlank() ? a.title() : Path.of(a.file()).getFileName().toString();
            check(b.title().equals(title) && b.text().equals(a.text()) && b.file().equals(a.file())
                    && b.connectionId().equals(a.connectionId()), when + ": editor " + (i + 1) + " diverso");
        }
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
            System.out.println("SMOKE ripristino FALLITO: " + what);
        }
    }

    private void finish() {
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        // Fuori dal giro delle animazioni, come un'azione dell'utente: un cambio di workspace aspetta il disco.
        p.setOnFinished(e -> javafx.application.Platform.runLater(r));
        p.play();
    }
}
