package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.sqleditor.FavoriteQueries;
import deer.client.app.sqleditor.MultiEdit;
import deer.client.app.sqleditor.WritingPreferences;
import deer.client.app.widgets.FindReplaceBar;
import deer.client.core.ConnectionProfile;
import deer.client.sqltools.check.Diagnostic;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.event.EventHandler;
import javafx.event.EventType;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import org.fxmisc.richtext.CodeArea;

/**
 * Il modo «scrittura» della prova dell'interfaccia, sul database d'esempio:
 * analisi e linter con la sottolineatura e il suggerimento, variabili,
 * snippet con i punti di sosta e il rispecchiamento, più cursori (tasti e
 * Alt+clic), Vim, zoom, riga sopra le istruzioni con l'ultima esecuzione,
 * piano evidenziato, confronto, preferite con parametri, ricerca negli script,
 * disposizione delle schede e le pagine delle preferenze. I tasti arrivano
 * all'editor come eventi veri, attraverso i suoi filtri.
 */
public final class ScritturaSmoke {
    private static final boolean MAC = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    private static final String FAVORITE_NAME = "Preferita con a capo";

    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<ConnectionProfile, String> openEditor;
    private final BiConsumer<Path, Integer> openFileAt;
    private final ConnectionProfile sqlite;
    private final String base;
    private final Consumer<Boolean> finish;
    private final BiConsumer<Stage, String> snapshot;
    private final List<String> failures = new ArrayList<>();
    private final Set<DialogPane> answered = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private Path config;
    private SqlEditorTab tab;
    private EditorWriting writing;
    private CodeArea code;

    public ScritturaSmoke(Stage stage, AppContext app, BiConsumer<ConnectionProfile, String> openEditor,
            BiConsumer<Path, Integer> openFileAt, ConnectionProfile sqlite, String png, Consumer<Boolean> finish,
            BiConsumer<Stage, String> snapshot) {
        this.stage = stage;
        this.app = app;
        this.openEditor = openEditor;
        this.openFileAt = openFileAt;
        this.sqlite = sqlite;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.finish = finish;
        this.snapshot = snapshot;
    }

    public void run() {
        config = app.platform().directories().config();
        try {
            WritingPreferences.save(app.writes(), config, WritingPreferences.defaults());
        } catch (Exception e) {
            failures.add("preferenze: " + e);
        }
        javafx.animation.Timeline answering = new javafx.animation.Timeline(new KeyFrame(Duration.millis(200),
                e -> answerDialogs()));
        answering.setCycleCount(Animation.INDEFINITE);
        answering.play();
        app.sessions().connect(sqlite).whenComplete((s, e) -> Platform.runLater(() -> {
            if (e != null) {
                failures.add("connessione: " + e);
                end();
                return;
            }
            analysis();
        }));
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
        System.out.println("SMOKE scrittura " + (ok ? "ok" : "NO") + ": " + what);
    }

    /** I dialoghi (il modulo dei parametri) si confermano con OK. */
    private void answerDialogs() {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (!w.isShowing() || w.getScene() == null || !(w.getScene().getRoot() instanceof DialogPane pane)
                    || answered.contains(pane)) {
                continue;
            }
            for (ButtonType t : pane.getButtonTypes()) {
                if (t.getButtonData() == ButtonBar.ButtonData.OK_DONE && pane.lookupButton(t) instanceof Button b) {
                    if (pane.getStyleClass().contains("favorite-dialog")) {
                        ((TextField) pane.lookup(".text-field")).setText(FAVORITE_NAME);
                    }
                    System.out.println("SMOKE scrittura dialogo: " + pane.getHeaderText() + " → " + t.getText());
                    Platform.runLater(b::fire);
                    answered.add(pane);
                    break;
                }
            }
        }
    }

    private SqlEditorTab open(String sql) {
        openEditor.accept(sqlite, sql);
        return selected();
    }

    private SqlEditorTab selected() {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e && e.isSelected()) {
                    return e;
                }
            }
        }
        return null;
    }

    private void until(BooleanSupplier condition, double seconds, String what, Runnable next) {
        long deadline = System.nanoTime() + (long) (seconds * 1e9);
        PauseTransition p = new PauseTransition(Duration.millis(150));
        p.setOnFinished(e -> {
            boolean ok;
            try {
                ok = condition.getAsBoolean();
            } catch (RuntimeException ex) {
                ok = false;
            }
            if (ok) {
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

    private void later(double millis, Runnable next) {
        PauseTransition p = new PauseTransition(Duration.millis(millis));
        p.setOnFinished(e -> Platform.runLater(next));
        p.play();
    }

    // --- Tasti --------------------------------------------------------------------------------

    private void type(String text) {
        for (char c : text.toCharArray()) {
            code.fireEvent(new KeyEvent(KeyEvent.KEY_TYPED, String.valueOf(c), "", KeyCode.UNDEFINED, false, false,
                    false, false));
        }
    }

    private void press(KeyCode k, boolean shortcut, boolean shift) {
        code.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", k, shift, shortcut && !MAC, false,
                shortcut && MAC));
    }

    private static void clipboard(String text) {
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    private boolean hasRule(String rule) {
        return writing.diagnostics().stream().anyMatch(d -> d.rule().equals(rule));
    }

    // --- Passi --------------------------------------------------------------------------------

    private static final String SCRIPT = String.join("\n",
            "@set soglia = 100",
            "SELECT nome, cognome FROM clienti;",
            "SELECT * FROM fornitori;",
            "SELECT c.id FROM clienti c, ordini o;",
            "UPDATE clienti SET credito = 0;",
            "SELECT nome FROM clienti WHERE citta = NULL;",
            "SELECT nome FROM clienti WHERE id = ;",
            "SELECT id FROM ordini WHERE importo > ${soglia};",
            "");

    /** Analisi e linter: i problemi arrivano senza bloccare, con la sottolineatura e il suggerimento. */
    private void analysis() {
        tab = open(SCRIPT);
        if (tab == null) {
            failures.add("editor non aperto");
            end();
            return;
        }
        writing = tab.writing();
        code = tab.code();
        until(() -> hasRule(Diagnostic.UNKNOWN_TABLE) && hasRule(Diagnostic.UNKNOWN_COLUMN), 25,
                "analisi con il catalogo", () -> {
                    check(hasRule(Diagnostic.UNKNOWN_TABLE), "tabella sconosciuta (fornitori)");
                    check(hasRule(Diagnostic.UNKNOWN_COLUMN), "colonna sconosciuta (cognome)");
                    check(hasRule(Diagnostic.SYNTAX), "errore di sintassi (WHERE id = ;)");
                    for (String rule : List.of("select-star", "missing-where", "equals-null", "implicit-join")) {
                        check(hasRule(rule), "linter " + rule);
                    }
                    int at = code.getText().indexOf("fornitori");
                    check(code.getStyleOfChar(at + 1).contains("sql-diag-error"), "sottolineatura ondulata");
                    List<Node> hover = writing.hover(at + 1);
                    check(!hover.isEmpty() && hover.getFirst() instanceof Label l && l.getText().contains("fornitori"),
                            "messaggio al passaggio del mouse");
                    check(!writing.problemsText().isEmpty(), "conteggio dei problemi nella barra: "
                            + writing.problemsText());
                    snapshot.accept(stage, base + "-scrittura-analisi.png");
                    variables();
                });
    }

    /** Variabili: completamento dopo il dollaro e la graffa, valore al passaggio, struttura. */
    private void variables() {
        int use = code.getText().indexOf("${soglia}");
        List<Node> hover = writing.hover(use + 3);
        check(hover.stream().anyMatch(n -> n instanceof Label l && l.getText().contains("100")), "valore di ${soglia}");
        code.moveTo(code.getLength());
        code.insertText(code.getLength(), "SELECT ${so");
        var items = writing.variableCompletions(code.getLength());
        check(items.size() == 1 && items.getFirst().label().equals("soglia"), "completamento della variabile");
        check(writing.outlineVariables().stream().anyMatch(e -> e.label().startsWith("soglia = 100")),
                "variabili nella struttura");
        tableCompletion();
    }

    /** Mentre si scrive, dove va una tabella l'elenco si apre dalla prima lettera; sull'alias no. */
    private void tableCompletion() {
        typed("select * from c", names -> {
            check(names.contains("clienti"), "elenco alla prima lettera dopo FROM: " + names);
            typed("select * from clienti c", alias -> {
                check(alias.isEmpty(), "nessun elenco scrivendo l'alias: " + alias);
                longScript();
            });
        });
    }

    /** In uno script lungo la domanda usa le istruzioni già divise: se ne rileggono poche. */
    private void longScript() {
        code.replaceText("SELECT id FROM clienti;\n".repeat(8_000));
        code.moveTo(code.getLength());
        later(2000, () -> {
            code.requestFocus();
            type("select * from c");
            later(1500, () -> {
                List<String> names = completionNames();
                check(names.contains("clienti"), "script lungo: elenco alla prima lettera: " + names);
                check(tab.scriptReread() >= 0 && tab.scriptReread() < 10,
                        "script lungo: istruzioni rilette " + tab.scriptReread());
                press(KeyCode.ESCAPE, false, false);
                later(200, this::snippets);
            });
        });
    }

    /** Scrive in un editor vuoto, aspetta l'apertura automatica, legge l'elenco e lo chiude. */
    private void typed(String text, Consumer<List<String>> next) {
        code.replaceText("");
        code.requestFocus();
        type(text);
        later(1500, () -> {
            check(code.isFocused(), "l'editor ha il fuoco");
            List<String> names = completionNames();
            if (!names.isEmpty()) {
                press(KeyCode.ESCAPE, false, false);
            }
            later(200, () -> next.accept(names));
        });
    }

    private List<String> completionNames() {
        for (Window w : Window.getWindows()) {
            if (w instanceof javafx.stage.PopupWindow && w.isShowing() && w.getScene() != null
                    && w.getScene().getRoot().lookup(".completion-list") instanceof javafx.scene.control.ListView<?> l) {
                return l.getItems().stream().map(i -> ((deer.client.app.widgets.CompletionItem) i).label()).toList();
            }
        }
        return List.of();
    }

    /** Snippet: punti di sosta con Tab e lo stesso numero che si rispecchia; i modelli di prima. */
    private void snippets() {
        code.replaceText("");
        code.insertText(0, "sel");
        code.moveTo(3);
        check(tab.expandTemplate(), "modello «sel» espanso");
        check(code.getText().toUpperCase(Locale.ROOT).startsWith("SELECT"), "testo del modello: " + code.getText());
        code.replaceText("");
        writing.insertSnippet(0, 0, "SELECT ${1:a} FROM t WHERE ${1:a} > ${2:0}${0}");
        check(code.getSelectedText().equals("a"), "primo punto di sosta selezionato");
        type("x");
        later(200, () -> {
            check(code.getText().equals("SELECT x FROM t WHERE x > 0"), "rispecchiamento: " + code.getText());
            press(KeyCode.TAB, false, false);
            check(code.getSelectedText().equals("0"), "Tab al secondo punto di sosta");
            press(KeyCode.TAB, false, false);
            check(!writing.snippetActive() && code.getCaretPosition() == code.getLength(), "Tab all'uscita");
            fastSnippet("join", List.of("clienti", "ordini", "cliente_id"), "SELECT *\nFROM clienti a\n"
                    + "JOIN ordini b ON b.cliente_id = a.cliente_id;",
                    () -> fastSnippet("grp", List.of("citta", "clienti"), null, this::editorKeys));
        });
    }

    /**
     * Un modello riempito con due tasti per ogni giro del thread JavaFX: il testo rispecchiato è
     * giusto e le istruzioni sotto restano com'erano.
     */
    private void fastSnippet(String abbreviation, List<String> values, String expected, Runnable next) {
        String tail = "\nSELECT 987654321;\nSELECT 73;\n";
        code.replaceText(abbreviation + tail);
        code.moveTo(abbreviation.length());
        check(tab.expandTemplate(), "modello «" + abbreviation + "» espanso");
        pairs(values, 0, 0, () -> {
            String text = code.getText();
            check(text.endsWith(tail), "tasti veloci in «" + abbreviation + "», istruzioni dopo intatte: " + text);
            String first = values.getFirst();
            check(expected != null ? text.equals(expected + tail) : text.split(first, -1).length == 3,
                    "tasti veloci in «" + abbreviation + "», testo rispecchiato: " + text);
            press(KeyCode.ESCAPE, false, false);
            code.replaceText("");
            next.run();
        });
    }

    /** Due tasti per giro; il Tab segue subito l'ultimo tasto, senza lasciar passare un giro. */
    private void pairs(List<String> values, int value, int from, Runnable next) {
        String text = values.get(value);
        int to = Math.min(from + 2, text.length());
        type(text.substring(from, to));
        if (to < text.length()) {
            Platform.runLater(() -> pairs(values, value, to, next));
        } else if (value + 1 < values.size()) {
            press(KeyCode.TAB, false, false);
            Platform.runLater(() -> pairs(values, value + 1, 0, next));
        } else {
            later(200, next);
        }
    }

    /** Tasti che devono fare ciò che dicono: maiuscolo, margine, «Accetta (Tab)» e modello con Tab. */
    private void editorKeys() {
        code.replaceText("abc");
        code.selectAll();
        boolean linux = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("linux");
        code.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.U, !linux, !MAC, linux, MAC));
        check(code.getText().equals("ABC"), "maiuscolo dalla tastiera: " + code.getText());
        code.applyCss();
        code.layout();
        var gutter = code.lookup(".paragraph-box:has-caret .sql-gutter");
        check(gutter instanceof javafx.scene.layout.Region r && r.getBackground() != null
                && r.getBackground().getFills().stream()
                        .anyMatch(f -> f.getFill() instanceof javafx.scene.paint.Color c && c.isOpaque()),
                "margine opaco sulla riga del cursore");
        boolean[] accepted = new boolean[1];
        var proposal = new deer.client.app.ai.AiSuggestion(code, "prova", "");
        proposal.show(0);
        proposal.ready("a", "b", () -> accepted[0] = true);
        Window.getWindows().stream()
                .filter(w -> w instanceof javafx.stage.Popup && w.getScene().getRoot().lookup(".ai-suggestion") != null)
                .findFirst().ifPresent(w -> w.getScene().getRoot().lookup(".ai-suggestion").fireEvent(
                        new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.TAB, false, false, false, false)));
        check(accepted[0], "Tab accetta la proposta anche con il fuoco su di lei");
        proposal.reject();
        code.replaceText("");
        code.insertText(0, "se");
        code.moveTo(2);
        type("l");
        until(() -> tab.completionShowing(), 5, "completamento di «sel»", () -> {
            press(KeyCode.TAB, false, false);
            check(code.getText().contains("FROM") || code.getText().contains("from"),
                    "Tab espande il modello con il completamento aperto: " + code.getText());
            code.replaceText("");
            code.insertText(0, "se");
            code.moveTo(2);
            type("l");
            until(() -> tab.completionShowing(), 5, "completamento di «sel», di nuovo", () -> {
                press(KeyCode.DOWN, false, false);
                press(KeyCode.UP, false, false);
                press(KeyCode.TAB, false, false);
                check(!code.getText().contains("\n") && code.getText().length() > 3,
                        "dopo le frecce Tab inserisce la voce scelta: " + code.getText());
                code.replaceText("");
                multiCursor();
            });
        });
    }

    /** Più cursori: scrivere, cancellare, Shortcut+D, Alt+clic. */
    private void multiCursor() {
        MultiCaret multi = writing.multiCaret();
        code.replaceText("a\nb\nc");
        code.moveTo(5);
        multi.add(1, 1);
        multi.add(3, 3);
        type(",");
        check(code.getText().equals("a,\nb,\nc,"), "scrivere a tre cursori: " + code.getText().replace("\n", "⏎"));
        press(KeyCode.BACK_SPACE, false, false);
        check(code.getText().equals("a\nb\nc"), "cancellare a tre cursori");
        code.undo();
        check(code.getText().equals("a,\nb,\nc,"), "un solo passo da annullare");
        press(KeyCode.ESCAPE, false, false);
        check(!multi.active(), "Esc torna a un cursore");
        code.replaceText("id, id, id");
        code.moveTo(0);
        press(KeyCode.D, true, false);
        press(KeyCode.D, true, false);
        check(multi.count() == 2, "Shortcut+D aggiunge la prossima occorrenza");
        type("x");
        check(code.getText().equals("x, x, id"), "scrivere sulle occorrenze: " + code.getText());
        multi.clear();
        // Ogni «Incolla» vale per tutti i cursori, con gli a capo degli appunti.
        code.replaceText("id, id");
        code.moveTo(0);
        press(KeyCode.D, true, false);
        press(KeyCode.D, true, false);
        clipboard("uno\ndue");
        press(KeyCode.INSERT, false, true);
        check(code.getText().equals("uno, due"), "Maiusc+Ins, una riga per cursore: " + code.getText());
        code.undo();
        check(code.getText().equals("id, id"), "un solo passo annulla l'incolla: " + code.getText());
        check(multi.count() == 2, "annullando l'incolla tornano i due cursori: " + multi.count());
        press(KeyCode.ESCAPE, false, false);
        code.moveTo(0);
        press(KeyCode.D, true, false);
        press(KeyCode.D, true, false);
        clipboard("a\rb\rc");
        code.paste();
        check(code.getText().equals("a\nb\nc, a\nb\nc") && code.getCaretPosition() == code.getLength(),
                "incollare più righe a ogni cursore: " + code.getText() + " " + code.getCaretPosition());
        check(tab.text().equals("a\rb\rc, a\rb\rc"), "gli a capo incollati restano: "
                + tab.text().replace("\r", "\\r").replace("\n", "\\n"));
        code.undo();
        check(tab.text().equals("id, id"), "annullando tornano gli a capo di prima: " + tab.text());
        multi.clear();
        // Annulla e Ripeti rimettono i cursori insieme al testo.
        code.replaceText("SELECT id, id");
        code.moveTo(7);
        press(KeyCode.D, true, false);
        press(KeyCode.D, true, false);
        type("x");
        type("y");
        code.undo();
        code.undo();
        check(code.getText().equals("SELECT id, id") && multi.count() == 2 && code.getSelectedText().equals("id"),
                "annullando tornano le due selezioni: " + code.getText() + " " + multi.count());
        code.redo();
        check(code.getText().equals("SELECT x, x") && multi.count() == 2, "ripetendo tornano i due cursori: "
                + code.getText() + " " + multi.count());
        type("z");
        check(code.getText().equals("SELECT xz, xz"), "dopo Ripeti si scrive a tutti e due: " + code.getText());
        multi.clear();
        // Dopo Ctrl+A c'è una selezione sola: le righe incollate ci sono tutte.
        code.replaceText("SELECT 11;\nSELECT 22;");
        code.moveTo(0);
        multi.add(11, 11);
        type("-");
        check(multi.count() == 2 && code.getText().equals("-SELECT 11;\n-SELECT 22;"), "due cursori: " + code.getText());
        code.selectAll();
        clipboard("SELECT 33;\nSELECT 44;");
        code.paste();
        check(code.getText().equals("SELECT 33;\nSELECT 44;"), "incollare su tutto il testo: " + code.getText());
        multi.clear();
        multi.add(0, 0);
        press(KeyCode.A, true, false);
        check(!multi.active(), "Ctrl+A torna a un cursore");
        // Due incolla danno lo stesso testo del primo stato con altri a capo: due Annulla tornano a quello.
        code.replaceText("");
        clipboard("13 'A\r\nB'");
        code.paste();
        for (String clip : List.of("27 'A\nB'", "13 'A\rB'")) {
            code.selectAll();
            clipboard(clip);
            code.paste();
        }
        code.undo();
        code.undo();
        check(tab.text().equals("13 'A\r\nB'"), "a capo dopo due Annulla: "
                + tab.text().replace("\r", "\\r").replace("\n", "\\n"));
        code.redo();
        check(tab.text().equals("27 'A\nB'"), "a capo dopo Ripeti: " + tab.text().replace("\r", "\\r"));
        code.undo();
        // Lo stesso testo con altri a capo è un passo a sé, e toglie quelli da ripetere.
        code.selectAll();
        clipboard("13 'A\rB'");
        code.paste();
        check(tab.text().equals("13 'A\rB'") && !code.getUndoManager().isRedoAvailable(),
                "incolla di soli a capo: " + tab.text().replace("\r", "\\r"));
        code.undo();
        check(tab.text().equals("13 'A\r\nB'"), "a capo dopo l'Annulla di soli a capo: "
                + tab.text().replace("\r", "\\r"));
        code.redo();
        check(tab.text().equals("13 'A\rB'"), "a capo dopo il Ripeti di soli a capo: "
                + tab.text().replace("\r", "\\r"));
        // Di nuovo tutti «\n»: ciò che segue parte da lì.
        code.selectAll();
        clipboard("x");
        code.paste();
        // In un segnaposto ripetuto gli a capo incollati valgono per tutte le ripetizioni, anche dopo Ripeti.
        code.replaceText("");
        writing.insertSnippet(0, 0, "SELECT '${1:k}',\n'${1:k}'${0}");
        String empty = code.getText();
        clipboard("a\r\nb");
        code.paste();
        String filled = code.getText();
        check(tab.text().equals("SELECT 'a\r\nb',\n'a\r\nb'"), "a capo incollati nelle ripetizioni: "
                + tab.text().replace("\r", "\\r").replace("\n", "\\n"));
        for (int i = 0; i < 2 && !code.getText().equals(empty); i++) {
            code.undo();
        }
        for (int i = 0; i < 2 && !code.getText().equals(filled); i++) {
            code.redo();
        }
        check(tab.text().equals("SELECT 'a\r\nb',\n'a\r\nb'"), "a capo delle ripetizioni dopo Ripeti: "
                + tab.text().replace("\r", "\\r").replace("\n", "\\n"));
        // Anche quando cambiano solo gli a capo, che nell'area non si vedono.
        code.selectAll();
        clipboard("x");
        code.paste();
        code.replaceText("");
        writing.insertSnippet(0, 0, "SELECT '${1:k}',\n'${1:k}'${0}");
        for (String clip : List.of("a\nb", "a\r\nb", "a\nb")) {
            code.selectRange(8, code.getText().indexOf("',"));
            clipboard(clip);
            code.paste();
            // Senza «\r» le ripetizioni si riempiono al giro dopo.
            writing.mirrorNow();
            check(tab.text().equals("SELECT '" + clip + "',\n'" + clip + "'"),
                    "incolla di soli a capo nelle ripetizioni: "
                            + tab.text().replace("\r", "\\r").replace("\n", "\\n"));
        }
        // Su una ripetizione vale ciò che si incolla lì: il segnaposto non lo copre.
        code.selectRange(code.getLength() - 4, code.getLength() - 1);
        clipboard("a\r\nb");
        code.paste();
        check(tab.text().equals("SELECT 'a\nb',\n'a\r\nb'"), "incolla di soli a capo su una ripetizione: "
                + tab.text().replace("\r", "\\r").replace("\n", "\\n"));
        code.selectAll();
        clipboard("x");
        code.paste();
        code.replaceText("uno\ndue\ntre");
        code.moveTo(0);
        later(300, () -> {
            Optional<Bounds> b = code.getCharacterBoundsOnScreen(5, 6);
            if (b.isPresent()) {
                // Le coordinate dell'evento sono quelle della scena: l'editor le riporta alle sue.
                Point2D p = code.localToScene(code.screenToLocal(b.get().getMinX() + 1, b.get().getCenterY()));
                for (var type : List.of(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)) {
                    code.fireEvent(new MouseEvent(type, p.getX(), p.getY(), b.get().getMinX() + 1,
                            b.get().getCenterY(), MouseButton.PRIMARY, 1, false, false, true, false,
                            type == MouseEvent.MOUSE_PRESSED, false, false, false, false, true, null));
                }
                check(multi.count() == 2, "Alt+clic aggiunge un cursore");
                type("_");
                check(code.getText().equals("_uno\nd_ue\ntre"), "Alt+clic e scrittura: " + code.getText());
                multi.clear();
            } else {
                failures.add("Alt+clic: limiti del carattere non disponibili");
            }
            check(MultiEdit.rectangle(code.getText(), 0, 1, 2, 2).size() == 3, "selezione rettangolare");
            vim();
        });
    }

    /** Vim: si accende dalle preferenze, dd u, ricerca, indicatore del modo. */
    private void vim() {
        code.replaceText("SELECT 1;\nSELECT 2;\nSELECT 3;");
        code.moveTo(0);
        save(p -> new WritingPreferences(p.analysis(), p.lint(), p.disabledRules(), p.acceptKeys(), true,
                p.codeLens(), p.tabLayout()));
        until(() -> writing.vim().enabled(), 5, "Vim acceso", () -> {
            VimKeys vim = writing.vim();
            check(vim.modeLabel().isVisible() && !vim.modeLabel().getText().isEmpty(),
                    "indicatore del modo: " + vim.modeLabel().getText());
            type("dd");
            check(code.getText().equals("SELECT 2;\nSELECT 3;"), "dd: " + code.getText().replace("\n", "⏎"));
            type("u");
            check(code.getText().startsWith("SELECT 1;"), "u annulla");
            type("ggjyyP");
            check(code.getText().equals("SELECT 1;\nSELECT 2;\nSELECT 2;\nSELECT 3;"), "yy P");
            vim.command('/', "3");
            check(code.getCaretPosition() == code.getText().indexOf('3'), "ricerca con /");
            type("i");
            type("z");
            check(code.getText().contains("SELECT z3"), "modo inserimento scrive");
            press(KeyCode.ESCAPE, false, false);
            save(p -> new WritingPreferences(p.analysis(), p.lint(), p.disabledRules(), p.acceptKeys(), false,
                    p.codeLens(), p.tabLayout()));
            until(() -> !writing.vim().enabled(), 5, "Vim spento", this::zoom);
        });
    }

    private void save(java.util.function.UnaryOperator<WritingPreferences> change) {
        try {
            WritingPreferences.save(app.writes(), config, change.apply(WritingPreferences.load(config)));
        } catch (Exception e) {
            failures.add("preferenze: " + e);
        }
    }

    /** Zoom dell'editor e dei risultati, ognuno il suo, con il ritorno al 100%. */
    private void zoom() {
        press(KeyCode.EQUALS, true, false);
        press(KeyCode.EQUALS, true, false);
        check(writing.editorZoom().percent() == 120, "zoom dell'editor: " + writing.editorZoom().percent());
        check(code.getStylesheets().stream().anyMatch(s -> s.startsWith("data:text/css")), "foglio dello zoom");
        writing.resultsZoom().step(-1);
        check(writing.resultsZoom().percent() == 90, "zoom dei risultati");
        press(KeyCode.DIGIT0, true, false);
        check(writing.editorZoom().percent() == 100 && code.getStylesheets().stream()
                .noneMatch(x -> x.startsWith("data:text/css")), "Shortcut+0 torna al 100%: "
                + writing.editorZoom().percent() + " " + code.getStylesheets().size());
        writing.resultsZoom().set(100);
        trackpad(writing.editorZoom(), writing.resultsZoom(), "editor");
        trackpad(writing.resultsZoom(), writing.editorZoom(), "risultati");
        lens();
    }

    /**
     * Zoom con Shortcut e il trackpad, con eventi sintetici: lo stesso
     * spostamento in un evento e in venti, l'inerzia, il cambio di direzione,
     * la fine del gesto, la rotella del mouse e lo scorrimento senza Shortcut.
     * Stampa percentuale finale e numero di cambi di stile.
     */
    private void trackpad(EditorZoom zoom, EditorZoom other, String name) {
        Parent view = zoom.node();
        int[] changes = {0};
        ListChangeListener<String> styles = c -> {
            while (c.next()) {
                changes[0] += (int) c.getAddedSubList().stream().filter(s -> s.startsWith("data:text/css")).count();
            }
        };
        int[] passed = {0};
        EventHandler<ScrollEvent> reached = e -> passed[0]++;
        view.getStylesheets().addListener(styles);
        view.addEventHandler(ScrollEvent.SCROLL, reached);

        gesture(view, 1, 120);
        int single = zoom.percent();
        int singleChanges = changes[0];
        zoom.set(100);
        changes[0] = 0;
        gesture(view, 20, 6);
        int split = zoom.percent();
        int splitChanges = changes[0];
        for (int i = 0; i < 20; i++) {
            scroll(view, ScrollEvent.SCROLL, 6, true, true);
        }
        System.out.println("SMOKE scrittura zoom " + name + ": un evento " + single + "% cambi=" + singleChanges
                + "; venti eventi " + split + "% cambi=" + splitChanges + "; dopo 20 inerziali " + zoom.percent()
                + "% cambi=" + changes[0]);
        check(single == 130 && singleChanges == 1, name + ": un evento da 120: " + single + "%");
        check(split == single && splitChanges == 3, name + ": venti eventi da 6: " + split + "%");
        check(zoom.percent() == split && changes[0] == splitChanges, name + ": l'inerzia non aggiunge passi: "
                + zoom.percent() + "%");
        check(other.percent() == 100, name + ": l'altra vista resta al 100%: " + other.percent());

        zoom.set(100);
        scroll(view, ScrollEvent.SCROLL_STARTED, 0, true, false);
        scroll(view, ScrollEvent.SCROLL, 30, true, false);
        scroll(view, ScrollEvent.SCROLL, -30, true, false);
        check(zoom.percent() == 100, name + ": cambiando direzione il resto si azzera: " + zoom.percent() + "%");
        scroll(view, ScrollEvent.SCROLL, -10, true, false);
        check(zoom.percent() == 90, name + ": 40 nella nuova direzione sono un passo: " + zoom.percent() + "%");
        scroll(view, ScrollEvent.SCROLL, -30, true, false);
        scroll(view, ScrollEvent.SCROLL_FINISHED, 0, true, false);
        gesture(view, 1, -30);
        check(zoom.percent() == 90, name + ": a fine gesto il resto si azzera: " + zoom.percent() + "%");

        zoom.set(100);
        for (double notch : new double[] {40, 10, 4}) {
            scroll(view, ScrollEvent.SCROLL, notch, true, false);
        }
        check(zoom.percent() == 130, name + ": la rotella dà un passo per scatto: " + zoom.percent() + "%");

        zoom.set(100);
        passed[0] = 0;
        scroll(view, ScrollEvent.SCROLL_STARTED, 0, false, false);
        scroll(view, ScrollEvent.SCROLL, 120, false, false);
        scroll(view, ScrollEvent.SCROLL_FINISHED, 0, false, false);
        scroll(view, ScrollEvent.SCROLL, 120, false, true);
        check(zoom.percent() == 100 && passed[0] == 2, name + ": senza Shortcut si scorre come prima: "
                + zoom.percent() + "%, eventi passati " + passed[0]);

        gesture(view, 100, 40);
        check(zoom.percent() == EditorZoom.MAX, name + ": limite superiore: " + zoom.percent() + "%");
        gesture(view, 100, -40);
        check(zoom.percent() == EditorZoom.MIN, name + ": limite inferiore: " + zoom.percent() + "%");
        zoom.set(100);
        view.getStylesheets().removeListener(styles);
        view.removeEventHandler(ScrollEvent.SCROLL, reached);
    }

    /** Un gesto del trackpad con Shortcut: inizio, {@code events} eventi uguali, fine. */
    private void gesture(Parent view, int events, double deltaY) {
        scroll(view, ScrollEvent.SCROLL_STARTED, 0, true, false);
        for (int i = 0; i < events; i++) {
            scroll(view, ScrollEvent.SCROLL, deltaY, true, false);
        }
        scroll(view, ScrollEvent.SCROLL_FINISHED, 0, true, false);
    }

    private void scroll(Parent view, EventType<ScrollEvent> type, double deltaY, boolean shortcut, boolean inertia) {
        view.fireEvent(new ScrollEvent(type, 5, 5, 5, 5, false, shortcut && !MAC, false, shortcut && MAC, false,
                inertia, 0, deltaY, 0, deltaY, ScrollEvent.HorizontalTextScrollUnits.NONE, 0,
                ScrollEvent.VerticalTextScrollUnits.NONE, 0, 0, null));
    }

    /** La riga sopra le istruzioni: «Esegui» esegue, poi mostra l'ultima esecuzione dalla cronologia. */
    private void lens() {
        code.replaceText("SELECT id, nome FROM clienti WHERE id <= 3;\n\nSELECT count(*) AS n FROM ordini;");
        writing.lens().refresh();
        // Il suggerimento compare sull'istruzione col cursore (o sotto il mouse), non su tutte.
        code.moveTo(0);
        later(500, () -> {
            check(writing.hasLens(0) && writing.hasLens(2), "suggerimento sulle due istruzioni");
            List<Hyperlink> links = new ArrayList<>();
            for (Node n : writing.lens().layer().lookupAll(".hyperlink")) {
                links.add((Hyperlink) n);
            }
            check(links.size() == 2, "collegamenti Esegui e Spiega sulla sola istruzione col cursore: "
                    + links.size());
            if (links.isEmpty()) {
                lensPlacement();
                return;
            }
            lensZoom(() -> {
                links.getFirst().fire();
                later(400, () -> until(() -> !tab.isRunning() && writing.lens().layer().lookupAll(".sql-lens-info").stream()
                        .anyMatch(n -> n instanceof Label l && l.getText().contains("ms")), 15, "ultima esecuzione", () -> {
                            snapshot.accept(stage, base + "-scrittura-lens.png");
                            rowsZoom(this::lensPlacement);
                        }));
            });
        });
    }

    /** Con lo zoom il suggerimento non resta sopra il testo: sparisce, e torna dopo la fine della riga. */
    private void lensZoom(Runnable next) {
        writing.editorZoom().set(150);
        check(!writing.lens().layer().isVisible(), "durante lo zoom il suggerimento non riceve clic");
        until(() -> writing.lens().layer().isVisible(), 5, "suggerimento al 150%", () -> {
            lensAfterText("al 150%");
            writing.editorZoom().set(100);
            until(() -> writing.lens().layer().isVisible(), 5, "suggerimento di nuovo al 100%", () -> {
                lensAfterText("di nuovo al 100%");
                next.run();
            });
        });
    }

    private void lensAfterText(String when) {
        Node lens = writing.lens().layer().lookup(".sql-lens");
        int end = code.getText().indexOf('\n');
        Optional<Bounds> last = code.getCharacterBoundsOnScreen(end - 1, end);
        check(lens != null && last.isPresent(), "suggerimento e fine della riga visibili " + when);
        if (lens != null && last.isPresent()) {
            double x = lens.localToScreen(lens.getLayoutBounds()).getMinX();
            check(x >= last.get().getMaxX(), "suggerimento dopo il testo " + when + ": " + x + ", il testo finisce a "
                    + last.get().getMaxX());
        }
    }

    /** Lo zoom dei risultati alza le righe, che restano di altezza fissa, e al 100% tornano come prima. */
    private void rowsZoom(Runnable next) {
        writing.resultsZoom().set(200);
        until(() -> rowsHigh(ResultsView.ROW_HEIGHT * 2), 5, "righe della griglia al 200%", () -> {
            writing.resultsZoom().set(100);
            until(() -> rowsHigh(ResultsView.ROW_HEIGHT), 5, "righe della griglia di nuovo al 100%", next);
        });
    }

    private boolean rowsHigh(double height) {
        var grid = tab.mainResults().grid();
        Node row = grid.lookup(".table-row-cell");
        return grid.getFixedCellSize() == height && row != null
                && Math.abs(row.getLayoutBounds().getHeight() - height) < 1;
    }

    /**
     * Il suggerimento sta sulla linea della sua istruzione, e cursore e selezione restano dove sono:
     * in una scheda appena aperta, dopo «Formatta», dopo l'esecuzione che apre i risultati, dopo «Esegui»
     * del suggerimento e con un testo selezionato.
     */
    private void lensPlacement() {
        SqlEditorTab first = tab;
        tab = open("select c.nome,sum(o.importo) from clienti c join ordini o on o.cliente_id=c.id "
                + "where c.nome is not null group by c.nome");
        writing = tab.writing();
        code = tab.code();
        code.moveTo(code.getText().indexOf("not null") + 1);
        lensStays("scheda aperta", () -> {
            press(KeyCode.F, true, true);
            int not = code.getText().toLowerCase(Locale.ROOT).indexOf("not null");
            check(code.getParagraphs().size() > 3, "formattato su più righe: " + code.getParagraphs().size());
            check(code.getCaretPosition() == not + 1, "Formatta lascia il cursore sulla stessa parola: "
                    + code.getCaretPosition() + ", NOT comincia a " + not);
            lensStays("Formatta", () -> {
                int caret = code.getCaretPosition();
                press(KeyCode.ENTER, true, false);
                lensStays("Ctrl+Invio", () -> until(() -> !tab.isRunning() && tab.mainResults().rowCount() == 3, 15,
                        "tre righe", () -> {
                            check(code.getSelection().getLength() == 0 && code.getCaretPosition() == caret,
                                    "l'esecuzione lascia il cursore dov'era: " + code.getCaretPosition() + ", era "
                                            + caret + ", selezione " + code.getSelection());
                            lensLink(caret, first);
                        }));
            });
        });
    }

    /** «Esegui» del suggerimento non sposta il cursore; poi l'esecuzione di un testo selezionato. */
    private void lensLink(int caret, SqlEditorTab first) {
        code.moveTo(caret);
        lensStays("dopo l'ultima esecuzione", () -> {
            Node run = writing.lens().layer().lookup(".sql-lens-run");
            check(run != null, "collegamento Esegui");
            if (run != null) {
                ((Hyperlink) run).fire();
            }
            until(() -> !tab.isRunning(), 15, "Esegui del suggerimento", () -> {
                check(code.getSelection().getLength() == 0 && code.getCaretPosition() == caret,
                        "«Esegui» del suggerimento lascia il cursore dov'era: " + code.getCaretPosition());
                // Senza GROUP BY la riga è una: dice che è partito il testo selezionato, non l'istruzione.
                int end = code.getText().toLowerCase(Locale.ROOT).indexOf("group by");
                code.selectRange(end, 0);
                press(KeyCode.ENTER, true, false);
                until(() -> !tab.isRunning() && tab.mainResults().rowCount() == 1, 15, "una riga", () -> {
                    check(code.getAnchor() == end && code.getCaretPosition() == 0,
                            "la selezione resta: " + code.getAnchor() + "→" + code.getCaretPosition());
                    code.replaceText("select 1 as a, 2 as b;\nselect 3");
                    code.selectRange(code.getText().indexOf(';'), 0);
                    press(KeyCode.F, true, true);
                    check(code.getCaretPosition() == 0 && code.getText().substring(code.getAnchor())
                            .equals(";\nselect 3"), "Formatta sulla selezione la lascia: " + code.getAnchor() + "→"
                            + code.getCaretPosition());
                    tab = first;
                    writing = tab.writing();
                    code = tab.code();
                    tab.getTabPane().getSelectionModel().select(tab);
                    plan();
                });
            });
        });
    }

    /** Per due secondi, dopo i primi 100 ms, il suggerimento deve stare dentro la prima linea del testo. */
    private void lensStays(String when, Runnable next) {
        List<String> wrong = new ArrayList<>();
        int[] seen = {0};
        javafx.animation.Timeline watch = new javafx.animation.Timeline(new KeyFrame(Duration.millis(50), e -> {
            Node lens = writing.lens().layer().lookup(".sql-lens");
            Optional<Integer> row = code.allParToVisibleParIndex(0);
            if (lens == null || row.isEmpty()) {
                return;
            }
            Bounds line = code.getVisibleParagraphBoundsOnScreen(row.get());
            Bounds b = lens.localToScreen(lens.getLayoutBounds());
            seen[0]++;
            if (b.getHeight() < 5 || b.getMinY() < line.getMinY() - 1 || b.getMaxY() > line.getMaxY() + 1) {
                wrong.add(String.format(Locale.ROOT, "%.1f-%.1f invece di %.1f-%.1f", b.getMinY(), b.getMaxY(),
                        line.getMinY(), line.getMaxY()));
            }
        }));
        watch.setDelay(Duration.millis(100));
        watch.setCycleCount(40);
        watch.setOnFinished(e -> {
            check(seen[0] > 20 && wrong.isEmpty(), "suggerimento sulla sua linea, " + when + ": misure " + seen[0]
                    + ", fuori posto " + wrong.size() + (wrong.isEmpty() ? "" : ", l'ultima " + wrong.getLast()));
            Platform.runLater(next);
        });
        watch.play();
    }

    /** Il piano come testo evidenziato, con la struttura dei nodi. */
    private void plan() {
        code.replaceText("SELECT o.id, c.nome FROM ordini o JOIN clienti c ON c.id = o.cliente_id WHERE o.importo > 10");
        code.moveTo(0);
        tab.explain(false);
        until(() -> !tab.planView().getText().isEmpty(), 15, "piano", () -> {
            check(!tab.planView().nodes().isEmpty(), "nodi del piano: " + tab.planView().nodes().size());
            String text = tab.planView().getText();
            int scan = Math.max(text.indexOf("SCAN"), text.indexOf("SEARCH"));
            check(scan >= 0 && !tab.planView().stylesAt(scan).isEmpty(), "evidenziazione del piano");
            diff();
        });
    }

    /** Il confronto affiancato. */
    private void diff() {
        ScriptDiffWindow w = ScriptDiffWindow.show(app, tab);
        // Le voci della cronologia arrivano dopo l'apertura: si leggono fuori dal thread JavaFX.
        until(() -> !w.sources().isEmpty(), 10, "versioni da confrontare", () -> {
            check(!w.sources().isEmpty(), "versioni da confrontare: " + w.sources().size());
            w.show("SELECT 1;\nSELECT 2;\nSELECT 3;", "SELECT 1;\nSELECT 20;\nSELECT 3;\nSELECT 4;");
            check(w.result().deleted() == 1 && w.result().inserted() == 2, "confronto: -" + w.result().deleted()
                    + " +" + w.result().inserted());
            snapshot.accept(w.stage(), base + "-scrittura-diff.png");
            w.stage().close();
            favorites();
        });
    }

    /** La preferita di uno script conserva gli a capo nei valori e i parametri. */
    private void favorites() {
        String sql = "SELECT 'A\r\nB', 'C\rD', 'caffè 😀', :cliente;";
        Path file = app.scriptsFolder().resolve("scrittura-preferita.sql");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, sql);
        } catch (Exception e) {
            failures.add("file da salvare come preferita: " + e);
            search();
            return;
        }
        openFileAt.accept(file, 1);
        until(() -> selected() != null && file.equals(selected().file()), 10, "file da salvare come preferita", () -> {
            SqlEditorTab opened = selected();
            if (opened == null || !file.equals(opened.file())) {
                search();
                return;
            }
            FavoritesUi.saveFromEditor(app, opened);
            var store = FavoritesUi.store(app);
            until(() -> store.all().stream().anyMatch(f -> f.name().equals(FAVORITE_NAME)), 10,
                    "preferita salvata", () -> runFavorite(store, sql));
        });
    }

    private void runFavorite(FavoriteQueries store, String sql) {
        FavoriteQueries.Favorite f = store.all().stream().filter(x -> x.name().equals(FAVORITE_NAME))
                .findFirst().orElse(null);
        if (f == null) {
            search();
            return;
        }
        check(f.sql().equals(sql), "testo della preferita con CRLF e CR");
        AtomicReference<String> ran = new AtomicReference<>();
        Platform.runLater(() -> FavoritesUi.run(app, f, Optional.of(sqlite), (p, text) -> ran.set(text)));
        until(() -> ran.get() != null, 10, "preferita eseguita", () -> {
            check(ran.get() != null && !ran.get().contains(":cliente"), "parametro sostituito: " + ran.get());
            try {
                store.remove(f.id());
            } catch (Exception e) {
                failures.add("preferita: " + e);
            }
            search();
        });
    }

    /** La ricerca negli script apre il file alla riga. */
    private void search() {
        Path file = app.scriptsFolder().resolve("scrittura-ricerca.sql");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "-- prova\nSELECT 'ago nel pagliaio';\n");
        } catch (Exception e) {
            failures.add("file da cercare: " + e);
        }
        SearchInFilesWindow w = SearchInFilesWindow.show(app, openFileAt);
        w.searchFor("pagliaio");
        until(() -> !w.results().isEmpty(), 10, "risultati della ricerca", () -> {
            check(w.results().size() == 1 && w.results().getFirst().line() == 2, "riga trovata");
            w.openFirst();
            later(300, () -> {
                SqlEditorTab opened = selected();
                check(opened != null && opened.file() != null && opened.file().getFileName().toString()
                        .equals("scrittura-ricerca.sql") && opened.code().getCurrentParagraph() == 1,
                        "file aperto alla riga");
                w.stage().close();
                try {
                    Files.deleteIfExists(file);
                } catch (Exception e) {
                    failures.add("pulizia: " + e);
                }
                formatFiles();
            });
        });
    }

    /** La formattazione di più file mostra l'anteprima e, chiusa senza scrivere, non cambia niente. */
    private void formatFiles() {
        Path file = app.scriptsFolder().resolve("scrittura-formatta.sql");
        String original = "select a,b from t;\n";
        try {
            Files.writeString(file, original);
        } catch (Exception e) {
            failures.add("file da formattare: " + e);
        }
        FormatFilesWindow w = FormatFilesWindow.show(app, deer.client.sql.SqlFlavor.STANDARD);
        w.scan(java.util.List.of(file));
        until(() -> !w.preview().isEmpty(), 10, "anteprima della formattazione", () -> {
            w.stage().close();
            try {
                check(Files.readString(file).equals(original), "senza «Scrivi» il file resta com'era");
                Files.deleteIfExists(file);
            } catch (Exception e) {
                failures.add("pulizia: " + e);
            }
            replaceAll();
        });
    }

    /**
     * «Sostituisci tutto» oltre le corrispondenze che la barra elenca: il testo e il file sono giusti
     * fino in fondo, si annulla in un passo, e un gruppo che non c'è lascia il testo com'era.
     */
    private void replaceAll() {
        Path file = app.scriptsFolder().resolve("scrittura-sostituisci.sql");
        String comments = ("--" + "x".repeat(271) + "\n").repeat(369);
        String original = comments + "SELECT '15x' AS codice, 'x' AS altro;\n";
        String expected = "--\n".repeat(369) + "SELECT '15' AS codice, '' AS altro;\n";
        try {
            Files.writeString(file, original);
        } catch (Exception e) {
            failures.add("file da sostituire: " + e);
        }
        openFileAt.accept(file, 1);
        until(() -> selected() != null && selected().file() != null && selected().file().equals(file)
                && selected().code().getLength() == original.length(), 10, "file da sostituire aperto", () -> {
            SqlEditorTab opened = selected();
            CodeArea area = opened.code();
            FindReplaceBar bar = new FindReplaceBar(area);
            bar.showReplace();
            bar.findField().setText("x");
            bar.replaceAll();
            check(area.getText().equals(expected), "100.001 sostituzioni, fine del testo: " + end(area));
            area.undo();
            check(area.getText().equals(original), "sostituzioni annullate in un passo: " + end(area));
            area.redo();
            check(area.getText().equals(expected), "sostituzioni ripetute: " + end(area));
            opened.save(false).whenComplete((saved, e) -> Platform.runLater(() -> {
                try {
                    check(e == null && saved && Files.readString(file).equals(expected), "file dopo le sostituzioni");
                    Files.deleteIfExists(file);
                } catch (Exception ex) {
                    failures.add("file dopo le sostituzioni: " + ex);
                }
                replaceCaret(bar, area);
                wrongGroup(bar, area);
                tabs();
            }));
        });
    }

    private static String end(CodeArea area) {
        return area.getText(Math.max(0, area.getLength() - 60), area.getLength());
    }

    /** Dopo Annulla e Ripeti il cursore è dove l'aveva lasciato «Sostituisci tutto». */
    private void replaceCaret(FindReplaceBar bar, CodeArea area) {
        area.replaceText("SELECT id, id");
        area.moveTo(3);
        ((TextField) bar.lookup(".replace-field")).setText("codice");
        bar.findField().setText("id");
        bar.replaceAll();
        area.undo();
        check(area.getText().equals("SELECT id, id") && area.getCaretPosition() == 3,
                "annullare le sostituzioni: " + area.getText() + " " + area.getCaretPosition());
        area.redo();
        check(area.getText().equals("SELECT codice, codice") && area.getCaretPosition() == 7,
                "ripetere le sostituzioni: " + area.getText() + " " + area.getCaretPosition());
    }

    private void wrongGroup(FindReplaceBar bar, CodeArea area) {
        // Sostituita l'ultima, la barra dice che non ne restano.
        area.replaceText("SELECT id, id");
        area.moveTo(0);
        ((TextField) bar.lookup(".replace-field")).setText("codice");
        bar.findField().setText("id");
        bar.replace();
        bar.replace();
        String left = ((Label) bar.lookup(".find-count")).getText();
        check(area.getText().equals("SELECT codice, codice") && left.equals(I18n.t("widgets.find.none")),
                "conteggio dopo l'ultima sostituzione: " + area.getText() + " " + left);
        area.replaceText("SELECT nome FROM clienti");
        ((ToggleButton) bar.lookup(".find-regex")).setSelected(true);
        ((TextField) bar.lookup(".replace-field")).setText("$2");
        bar.findField().setText("(nome)");
        bar.replaceAll();
        String error = ((Label) bar.lookup(".find-count")).getText();
        check(error.equals(I18n.t("widgets.find.invalidReplacement")), "gruppo che non c'è, tutte: " + error);
        bar.findField().setText("nome()");
        bar.replace();
        error = ((Label) bar.lookup(".find-count")).getText();
        check(error.equals(I18n.t("widgets.find.invalidReplacement")), "gruppo che non c'è, una: " + error);
        check(area.getText().equals("SELECT nome FROM clienti"), "gruppo che non c'è, testo: " + area.getText());
    }

    /** Le schede degli editor su più righe e in elenco verticale. */
    private void tabs() {
        open("SELECT 1;");
        open("SELECT 2;");
        EditorTabsLayout layout = (EditorTabsLayout) stage.getScene().getRoot().lookup(".editor-tabs-layout");
        check(layout != null, "disposizione delle schede");
        if (layout == null) {
            pages();
            return;
        }
        save(p -> new WritingPreferences(p.analysis(), p.lint(), p.disabledRules(), p.acceptKeys(), p.vim(),
                p.codeLens(), "wrap"));
        until(() -> layout.arrangement().equals("wrap"), 5, "schede su più righe", () -> {
            check(layout.shown() >= 3, "schede nella vista a più righe: " + layout.shown());
            snapshot.accept(stage, base + "-scrittura-schede.png");
            save(p -> new WritingPreferences(p.analysis(), p.lint(), p.disabledRules(), p.acceptKeys(), p.vim(),
                    p.codeLens(), "vertical"));
            until(() -> layout.arrangement().equals("vertical"), 5, "schede in elenco", () -> {
                check(layout.shown() >= 3, "schede nell'elenco: " + layout.shown());
                save(p -> new WritingPreferences(p.analysis(), p.lint(), p.disabledRules(), p.acceptKeys(), p.vim(),
                        p.codeLens(), "single"));
                until(() -> layout.arrangement().equals("single"), 5, "schede su una riga", this::pages);
            });
        });
    }

    /** Le pagine delle preferenze e i tasti che accettano un completamento. */
    private void pages() {
        WritingPreferencesPage page = new WritingPreferencesPage(app);
        check(page.node() != null && page.value().equals(WritingPreferences.load(config)), "pagina «Scrittura»");
        SnippetsPreferencesPage snippets = new SnippetsPreferencesPage(app);
        check(snippets.node() != null, "pagina «Snippet»");
        save(p -> new WritingPreferences(p.analysis(), p.lint(), p.disabledRules(), "enter", p.vim(), p.codeLens(),
                p.tabLayout()));
        check(!WritingPreferences.load(config).tabAccepts(), "solo Invio accetta un completamento");
        end();
    }

    private void end() {
        if (config != null) {
            try {
                WritingPreferences.save(app.writes(), config, WritingPreferences.defaults());
            } catch (Exception e) {
                failures.add("preferenze: " + e);
            }
        }
        System.out.println("SMOKE scrittura: problemi=" + failures);
        finish.accept(failures.isEmpty());
    }
}
