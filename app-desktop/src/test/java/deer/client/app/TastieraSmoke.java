package deer.client.app;

import deer.client.app.editor.ResultsView;
import deer.client.core.ConnectionProfile;
import deer.client.transfer.ExportFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import javafx.animation.PauseTransition;
import javafx.event.Event;
import javafx.scene.AccessibleAttribute;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.Labeled;
import javafx.scene.control.MenuButton;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.PopupWindow;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «tastiera» di {@link UiSmoke}: i flussi principali fatti solo con
 * la tastiera, come li farebbe chi non usa il mouse. Ogni passo è un
 * tasto mandato al controllo che ha il fuoco: nessun metodo della finestra
 * viene chiamato per aprire, scegliere o eseguire. Le scorciatoie passano
 * dalla scena come quelle vere, e così {@code Tab}, {@code F6}, le frecce.
 *
 * <ol>
 * <li>pagina iniziale: {@code Tab} fino a «Nuova connessione…», {@code Spazio};</li>
 * <li>connessione: {@code Tab} fino a Nome e File, si scrive, {@code Invio}
 * salva;</li>
 * <li>navigator: {@code F6} fino all'albero, frecce fino alla connessione di
 * prova;</li>
 * <li>editor: {@code Tab} fino a «Apri un editor SQL» della pagina iniziale,
 * {@code Spazio}, si scrive la query, {@code Cmd/Ctrl+Invio};</li>
 * <li>risultati: {@code F6} fino alla griglia, frecce tra le celle;</li>
 * <li>export: {@code Tab} fino a «Esporta», {@code Spazio}, {@code Invio}
 * sulla prima voce (CSV);</li>
 * <li>parametri: una query con {@code :nome} e {@code :citta}, si scrive
 * subito il primo valore, {@code Tab}, il secondo, {@code Invio}; la volta
 * dopo il primo valore è selezionato e si riscrive.</li>
 * </ol>
 *
 * Dopo la connessione apre le finestre che chiedono un testo
 * ({@link FocusWindows}).
 *
 * La finestra di salvataggio dell'export è quella del sistema, che gli eventi
 * di JavaFX non raggiungono: al suo posto la prova dà un file nella cartella
 * di prova ({@link ResultsView#useExportChooser}). Si lancia con
 * {@code ./gradlew :app-desktop:uiSmoke -PsmokeArgs="tastiera"}.
 */
final class TastieraSmoke {
    private static final String NAME = "Prova da tastiera";
    private static final String SQL = "SELECT id, cliente_id, importo FROM ordini ORDER BY id";
    private static final boolean MAC = System.getProperty("os.name", "").startsWith("Mac");

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile sample;
    private final String png;
    private final Path dir;
    private final Set<String> findings = new LinkedHashSet<>();
    private final List<String> done = new ArrayList<>();
    private final List<Runnable> steps = new ArrayList<>();
    private ExportFormat exported;
    private Path exportFile;
    private int keys;

    TastieraSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile sample, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.sample = sample;
        this.png = png;
        this.dir = Path.of(System.getProperty("java.io.tmpdir")).resolve("deer-tastiera-" + ProcessHandle.current().pid());
    }

    void run() {
        ResultsView.useExportChooser((format, base) -> {
            exported = format;
            exportFile = dir.resolve(base + "." + format.extension());
            return exportFile;
        });
        try {
            Files.createDirectories(dir);
        } catch (java.io.IOException e) {
            findings.add("cartella di prova: " + e);
        }
        // 1. Pagina iniziale → Nuova connessione.
        step(() -> {
            Scene s = stage.getScene();
            if (s.getFocusOwner() == null) {
                findings.add("all'avvio nessun controllo ha il fuoco");
            }
            if (tabTo(s, n -> n instanceof ButtonBase b && I18n.t("home.action.newConnection").equals(b.getText()))) {
                press(s, KeyCode.SPACE);
            }
        });
        // 2. Connessione: Nome, File, Invio.
        step(() -> {
            Scene s = top();
            if (s == stage.getScene()) {
                findings.add("Spazio su «Nuova connessione…» non apre la finestra");
                return;
            }
            if (tabTo(s, n -> I18n.t("conn.name").equals(labelOf(n)))) {
                shortcut(s, KeyCode.A);
                type(s, NAME);
            }
            if (tabTo(s, n -> I18n.t("conn.file").equals(labelOf(n)))) {
                shortcut(s, KeyCode.A);
                type(s, dir.resolve("tastiera.db").toString());
            }
            press(s, KeyCode.ENTER);
        });
        step(() -> {
            if (top() != stage.getScene()) {
                findings.add("Invio non chiude la finestra della connessione");
                press(top(), KeyCode.ESCAPE);
            }
            boolean saved = app.connections().all().stream().anyMatch(p -> p.name().equals(NAME)
                    && p.database().endsWith("tastiera.db"));
            check(saved, "connessione salvata da tastiera");
        });
        // Le finestre che chiedono un testo: il primo tasto va nel primo campo.
        FocusWindows.steps(new FocusWindows.Keyboard() {
            @Override
            public void step(Runnable r) {
                TastieraSmoke.this.step(r);
            }

            @Override
            public Scene top() {
                return TastieraSmoke.this.top();
            }

            @Override
            public void press(Scene s, KeyCode code) {
                TastieraSmoke.this.press(s, code);
            }

            @Override
            public void type(Scene s, String text) {
                TastieraSmoke.this.type(s, text);
            }

            @Override
            public void check(boolean ok, String what) {
                TastieraSmoke.this.check(ok, what);
            }
        }, stage.getScene(), app, sample);
        // 3. Navigator: F6 fino all'albero, frecce fino alla connessione del campione.
        step(() -> {
            Scene s = stage.getScene();
            TreeView<?> tree = f6To(s, n -> n instanceof TreeView<?>, TreeView.class);
            if (tree == null) {
                return;
            }
            press(s, KeyCode.HOME);
            for (int i = 0; i < 40 && !selected(tree).equals(sample.name()); i++) {
                TreeItem<?> item = tree.getSelectionModel().getSelectedItem();
                press(s, item != null && !item.isLeaf() && !item.isExpanded() ? KeyCode.RIGHT : KeyCode.DOWN);
            }
            check(selected(tree).equals(sample.name()), "connessione «" + sample.name() + "» scelta con le frecce");
        });
        // 4. Editor: nuovo script sulla connessione scelta, la query, esecuzione.
        // Su macOS i menu stanno nella barra del sistema e le loro scorciatoie non passano dalla scena:
        // si apre l'editor dalla pagina iniziale, con Tab e Spazio, che vale ovunque.
        step(() -> {
            Scene s = stage.getScene();
            if (tabTo(s, n -> n instanceof ButtonBase b && I18n.t("home.action.editor").equals(b.getText()))) {
                press(s, KeyCode.SPACE);
            }
        });
        step(() -> {
            Scene s = stage.getScene();
            Node owner = s.getFocusOwner();
            check(owner != null && I18n.t("access.sqlCode").equals(owner.getAccessibleText()),
                    "il fuoco va nell'editor nuovo (" + describe(owner) + ")");
            type(s, SQL);
            shortcut(s, KeyCode.ENTER);
        });
        // 5. Risultati: F6 fino alla griglia, frecce.
        step(() -> {
            Scene s = stage.getScene();
            TableView<?> grid = f6To(s, n -> n instanceof TableView<?> t
                    && I18n.t("access.resultsGrid").equals(t.getAccessibleText()), TableView.class);
            if (grid == null) {
                return;
            }
            check(!grid.getItems().isEmpty(), "la query ha dato righe");
            // Le frecce a sinistra portano alla prima colonna.
            for (int i = 0; i < grid.getVisibleLeafColumns().size(); i++) {
                press(s, KeyCode.LEFT);
            }
            var start = grid.getFocusModel().getFocusedCell();
            press(s, KeyCode.DOWN);
            press(s, KeyCode.RIGHT);
            var cell = grid.getFocusModel().getFocusedCell();
            check(start != null && cell != null && cell.getRow() == start.getRow() + 1
                    && cell.getColumn() == start.getColumn() + 1, "frecce nella griglia: da "
                    + (start == null ? "nessuna" : start.getRow() + "," + start.getColumn()) + " a "
                    + (cell == null ? "nessuna" : cell.getRow() + "," + cell.getColumn()));
            // 6. Export: Tab fino a «Esporta», Spazio, giù, destra nel sottomenu, Invio sulla prima voce.
            if (tabTo(s, n -> n instanceof MenuButton m && I18n.t("results.exportMenu").equals(m.getText()))) {
                press(s, KeyCode.SPACE);
            }
        });
        step(() -> {
            Scene menu = popup();
            if (menu == null) {
                findings.add("Spazio su «Esporta» non apre il menu");
                return;
            }
            press(menu, KeyCode.DOWN);
            press(menu, KeyCode.RIGHT);
        });
        step(() -> {
            Scene menu = popup();
            if (menu == null) {
                findings.add("il sottomenu di «Esporta» non si apre");
                return;
            }
            press(menu, KeyCode.ENTER);
        });
        step(() -> {
            // La finestra delle opzioni dell'export: Invio conferma.
            if (top() != stage.getScene()) {
                press(top(), KeyCode.ENTER);
            }
        });
        step(() -> {
            check(exported == ExportFormat.CSV, "export scelto da tastiera: " + exported);
            try {
                check(exportFile != null && Files.isRegularFile(exportFile)
                        && Files.readAllLines(exportFile).size() > 1, "file CSV scritto: " + exportFile);
            } catch (java.io.IOException e) {
                findings.add("file dell'export: " + e);
            }
        });
        // 7. Parametri: nella finestra si scrive subito, senza cercare il campo.
        step(() -> runSql("SELECT :nome AS nome, :citta AS citta"));
        step(() -> {
            Scene s = parameters();
            if (s == null) {
                return;
            }
            checkButtons(s);
            type(s, "Rossi");
            press(s, KeyCode.TAB);
            type(s, "Roma");
            press(s, KeyCode.ENTER);
        });
        step(() -> {
            checkRow("Rossi", "Roma");
            runSql("SELECT :nome AS nome, :citta AS citta");
        });
        step(() -> {
            Scene s = parameters();
            if (s == null) {
                return;
            }
            check(s.getFocusOwner() instanceof TextInputControl field && "Rossi".equals(field.getSelectedText()),
                    "il valore di prima è selezionato (" + describe(s.getFocusOwner()) + ")");
            type(s, "Bianchi");
            press(s, KeyCode.ENTER);
        });
        step(() -> checkRow("Bianchi", "Roma"));
        step(this::end);
        next(0);
    }

    // ---------------------------------------------------------------- passi

    /** {@code F6} fino all'editor, l'istruzione al posto di quella di prima, {@code Cmd/Ctrl+Invio}. */
    private void runSql(String sql) {
        Scene s = stage.getScene();
        if (f6To(s, n -> I18n.t("access.sqlCode").equals(n.getAccessibleText()), Node.class) == null) {
            return;
        }
        shortcut(s, KeyCode.A);
        type(s, sql);
        shortcut(s, KeyCode.ENTER);
    }

    /** La finestra «Parametri» aperta, con il fuoco già in un campo di testo. */
    private Scene parameters() {
        Scene s = top();
        if (s == stage.getScene()) {
            findings.add("la query con parametri non apre la finestra");
            return null;
        }
        check(s.getFocusOwner() instanceof TextInputControl,
                "in «" + title(s) + "» il fuoco è in un valore (" + describe(s.getFocusOwner()) + ")");
        return s;
    }

    private void checkButtons(Scene s) {
        for (Node n : s.getRoot().lookupAll(".button")) {
            if (n instanceof ButtonBase b && b.isTextTruncated()) {
                findings.add("pulsante tagliato: «" + b.getText() + "»");
            }
        }
    }

    /** La finestra dei parametri è chiusa e la riga del risultato ha i due valori scritti. */
    private void checkRow(String name, String city) {
        if (top() != stage.getScene()) {
            findings.add("Invio non chiude la finestra dei parametri");
            press(top(), KeyCode.ESCAPE);
            return;
        }
        List<String> row = new ArrayList<>();
        for (Node n : stage.getScene().getRoot().lookupAll(".table-view")) {
            if (n instanceof TableView<?> t && I18n.t("access.resultsGrid").equals(t.getAccessibleText())
                    && !t.getItems().isEmpty()) {
                row = t.getVisibleLeafColumns().stream().map(c -> String.valueOf(c.getCellData(0))).toList();
            }
        }
        check(row.contains(name) && row.contains(city), "la query usa " + name + " e " + city + ": " + row);
    }

    private void step(Runnable r) {
        steps.add(r);
    }

    private void next(int i) {
        if (i >= steps.size()) {
            return;
        }
        PauseTransition p = new PauseTransition(Duration.seconds(i == 0 ? 2.0 : 1.6));
        p.setOnFinished(e -> {
            // Il passo dopo è già in coda: un passo che apre una finestra modale aspetta lì dentro.
            next(i + 1);
            javafx.application.Platform.runLater(() -> {
                try {
                    steps.get(i).run();
                } catch (RuntimeException ex) {
                    findings.add("passo " + (i + 1) + ": " + ex);
                }
            });
        });
        p.play();
    }

    private void check(boolean ok, String what) {
        if (ok) {
            done.add(what);
        } else {
            findings.add("non riuscito: " + what);
        }
    }

    private void end() {
        ResultsView.useExportChooser(null);
        try (var files = Files.walk(dir)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
        } catch (java.io.IOException e) {
            System.out.println("TASTIERA cartella di prova non tolta: " + e.getMessage());
        }
        UiSmoke.snapshot(stage, png);
        for (String d : done) {
            System.out.println("TASTIERA ok: " + d);
        }
        for (String f : findings) {
            System.out.println("TASTIERA " + f);
        }
        System.out.println("SMOKE tastiera: tasti=" + keys + " passi riusciti=" + done.size() + " problemi=" + findings);
        UiSmoke.finishSmoke(app, window, findings.isEmpty());
    }

    // ------------------------------------------------------------- tastiera

    /** La scena della finestra in primo piano: l'ultima aperta che si vede, senza i menu. */
    private Scene top() {
        Scene last = stage.getScene();
        for (Window w : Window.getWindows()) {
            if (w.isShowing() && !(w instanceof PopupWindow) && w.getScene() != null) {
                last = w.getScene();
            }
        }
        return last;
    }

    private static Scene popup() {
        for (Window w : Window.getWindows()) {
            if (w.isShowing() && w instanceof javafx.scene.control.ContextMenu && w.getScene() != null) {
                return w.getScene();
            }
        }
        return null;
    }

    private static Node target(Scene s) {
        return s.getFocusOwner() != null ? s.getFocusOwner() : s.getRoot();
    }

    private void press(Scene s, KeyCode code) {
        key(s, code, false, false);
    }

    private void shortcut(Scene s, KeyCode code) {
        key(s, code, false, true);
    }

    private void key(Scene s, KeyCode code, boolean shift, boolean shortcut) {
        keys++;
        boolean ctrl = shortcut && !MAC;
        boolean meta = shortcut && MAC;
        Event.fireEvent(target(s), new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, ctrl, false, meta));
        Event.fireEvent(target(s), new KeyEvent(KeyEvent.KEY_RELEASED, "", "", code, shift, ctrl, false, meta));
    }

    private void type(Scene s, String text) {
        for (int i = 0; i < text.length(); i++) {
            keys++;
            String c = String.valueOf(text.charAt(i));
            Event.fireEvent(target(s), new KeyEvent(KeyEvent.KEY_TYPED, c, "", KeyCode.UNDEFINED, false, false,
                    false, false));
        }
    }

    /** {@code Tab} finché il fuoco arriva su un controllo che va bene; al massimo un giro della finestra. */
    private boolean tabTo(Scene s, Predicate<Node> wanted) {
        for (int i = 0; i < 80; i++) {
            Node owner = s.getFocusOwner();
            if (owner != null && (wanted.test(owner) || ancestor(owner, wanted))) {
                return true;
            }
            press(s, KeyCode.TAB);
        }
        findings.add("Tab non arriva a ciò che serve in «" + title(s) + "»");
        return false;
    }

    /** {@code F6} finché il fuoco entra nella zona che va bene. */
    private <T> T f6To(Scene s, Predicate<Node> wanted, Class<T> type) {
        for (int i = 0; i < 8; i++) {
            Node owner = s.getFocusOwner();
            for (Node n = owner; n != null; n = n.getParent()) {
                if (wanted.test(n)) {
                    return type.cast(n);
                }
            }
            press(s, KeyCode.F6);
        }
        findings.add("F6 non arriva alla zona cercata (" + type.getSimpleName() + ")");
        return null;
    }

    private static boolean ancestor(Node n, Predicate<Node> wanted) {
        for (Parent p = n.getParent(); p != null; p = p.getParent()) {
            if (wanted.test(p)) {
                return true;
            }
        }
        return false;
    }

    /** Il testo dell'etichetta che il lettore di schermo legge per questo controllo. */
    private static String labelOf(Node n) {
        return n.queryAccessibleAttribute(AccessibleAttribute.LABELED_BY) instanceof Labeled l ? l.getText() : "";
    }

    private static String selected(TreeView<?> tree) {
        TreeItem<?> item = tree.getSelectionModel().getSelectedItem();
        return item != null && item.getValue() instanceof deer.client.app.navigator.NavValue v ? v.label() : "";
    }

    private static String describe(Node n) {
        return n == null ? "nessuno" : n.getClass().getSimpleName() + " «" + n.getAccessibleText() + "»";
    }

    private String title(Scene s) {
        return s.getWindow() instanceof Stage st ? st.getTitle() : "?";
    }
}
