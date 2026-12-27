package deer.client.app;

import deer.client.app.shell.PreferencesSections;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.Cell;
import javafx.scene.control.Labeled;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.text.Text;
import javafx.stage.PopupWindow;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «lingue» di {@link UiSmoke}: l'interfaccia in una lingua, per chi
 * rivede le traduzioni. Apre la finestra principale con un editor e i
 * suoi risultati, con la barra «Chiedi all'AI» e il banner della simulazione,
 * poi le stesse finestre secondarie del modo «a11y»
 * ({@link A11ySmoke#windows}) più il pianificatore, la qualità dei dati e
 * «Parametri»,
 * ognuna con tutte le sue linguette, e di ogni
 * vista salva una fotografia. Segnala ogni testo che JavaFX ha dovuto tagliare
 * con i puntini perché non ci stava (etichette, pulsanti, caselle, linguette,
 * intestazioni) e ogni testo suggerito più lungo della sua casella.
 *
 * <p>Non conta come tagliato il contenuto delle celle (i dati) né un testo
 * che il suo autore ha voluto troncare, se il controllo ha un suggerimento
 * con il testo intero. Si lancia con
 * {@code ./gradlew :app-desktop:uiSmoke -PsmokeArgs="lingue de"}; le
 * fotografie vanno accanto a {@code smoke.png}, con il codice della lingua
 * nel nome.
 */
final class LingueSmoke {
    private static final String SQL = "SELECT id, cliente_id, importo, creato FROM ordini ORDER BY id";

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String language;
    private final String base;
    private final Set<String> findings = new LinkedHashSet<>();
    private int windows;
    private int texts;

    LingueSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String language,
            String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.language = language;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        java.io.File dir = new java.io.File(base).getAbsoluteFile().getParentFile();
        if (dir != null) {
            dir.mkdirs();
        }
        window.openEditor(profile, SQL, true);
        later(3.0, () -> {
            check(stage, "finestra principale");
            UiSmoke.snapshot(stage, base + "-lingua-" + language + ".png");
            window.openObject(profile, new MetaNode(MetaKind.TABLE, "ordini", null, null, null, null, "", false),
                    deer.client.app.objects.ObjectEditorTab.Page.DATA);
        });
        later(5.0, () -> {
            check(stage, "finestra principale › ordini");
            UiSmoke.snapshot(stage, base + "-lingua-" + language + "-ordini.png");
            // Le voci dell'assistente lavorano sull'editor SQL in primo piano.
            for (Node n : stage.getScene().getRoot().lookupAll(".editor-tabs")) {
                if (n instanceof javafx.scene.control.TabPane tp && !tp.getTabs().isEmpty()) {
                    tp.getSelectionModel().select(0);
                }
            }
            editorBars();
        });
    }

    /** La barra «Chiedi all'AI» e il banner della simulazione, sopra l'editor; poi le finestre. */
    private void editorBars() {
        later(0.5, () -> {
            toggle(".ai-button");
            // Un modello delle prove: senza, l'interruttore chiede di scaricare quello interno.
            deer.client.app.simulation.Simulations.useModelForTests((system, user) ->
                    java.util.concurrent.CompletableFuture.completedFuture(""));
            toggle(".simulation-toggle");
        });
        later(2.0, () -> {
            check(stage, "finestra principale › barre dell'editor");
            UiSmoke.snapshot(stage, base + "-lingua-" + language + "-barre.png");
            toggle(".simulation-toggle");
            toggle(".ai-button");
            // In più, rispetto ad «a11y»: pianificatore e qualità dei dati, con le loro intestazioni.
            List<Runnable> opens = new ArrayList<>(A11ySmoke.windows(app, window, profile, this::menu));
            opens.add(() -> deer.client.app.automation.SchedulerWindow.show(app));
            opens.add(() -> deer.client.app.automation.QualityWindow.show(app));
            opens.add(deer.client.app.editor.ParametersWindow::show);
            step(opens, 0);
        });
    }

    /** Preme il pulsante visibile con questa classe nella finestra principale. */
    private void toggle(String selector) {
        for (Node n : stage.getScene().getRoot().lookupAll(selector)) {
            if (n instanceof ButtonBase b && b.getScene() != null && b.getBoundsInParent().getWidth() > 0
                    && shown(b)) {
                b.fire();
                return;
            }
        }
        findings.add("pulsante non trovato: " + selector);
    }

    private static boolean shown(Node n) {
        for (Node p = n; p != null; p = p.getParent()) {
            if (!p.isVisible()) {
                return false;
            }
        }
        return true;
    }

    private void menu(String key) {
        MenuItem item = A11ySmoke.menuItem(window, key);
        if (item == null) {
            findings.add("voce di menu non trovata: " + key);
        } else {
            item.fire();
        }
    }

    private void step(List<Runnable> opens, int i) {
        if (i == opens.size()) {
            end();
            return;
        }
        Set<Window> before = new HashSet<>(Window.getWindows());
        later(0.4, () -> Platform.runLater(() -> {
            try {
                opens.get(i).run();
            } catch (RuntimeException e) {
                findings.add("finestra " + i + ": " + e);
            }
        }));
        later(1.8, () -> {
            List<Window> added = Window.getWindows().stream()
                    .filter(w -> !before.contains(w) && !(w instanceof PopupWindow)).toList();
            if (added.isEmpty()) {
                findings.add("finestra " + i + " non aperta");
            }
            for (Window w : added) {
                if (w instanceof Stage s && s.getScene() != null) {
                    String file = base + "-lingua-" + language + "-" + String.format("%02d", i);
                    check(s, "«" + s.getTitle() + "»");
                    UiSmoke.snapshot(s, file + ".png");
                    tabs(s, file);
                    s.close();
                }
            }
            step(opens, i + 1);
        });
    }

    /** Le altre linguette di una finestra: ognuna si controlla e si fotografa. */
    private void tabs(Stage s, String file) {
        int n = 0;
        for (Node node : s.getScene().getRoot().lookupAll(".tab-pane")) {
            if (!(node instanceof TabPane pane) || !shown(pane)) {
                continue;
            }
            Tab selected = pane.getSelectionModel().getSelectedItem();
            for (Tab tab : List.copyOf(pane.getTabs())) {
                if (tab == selected || tab.isDisable()) {
                    continue;
                }
                pane.getSelectionModel().select(tab);
                check(s, "«" + s.getTitle() + "» › " + tab.getText());
                windows--; // è la stessa finestra
                UiSmoke.snapshot(s, file + "-" + ++n + ".png");
            }
            pane.getSelectionModel().select(selected);
        }
        if (s.getScene().getRoot().lookup(".prefs-sections") != null && s.getScene().getRoot()
                .lookup(".prefs-sections").getParent() instanceof PreferencesSections sections) {
            PreferencesSections.Section selected = sections.selected();
            for (PreferencesSections.Section section : sections.listed()) {
                if (section != selected) {
                    sections.select(section);
                    check(s, "«" + s.getTitle() + "» › " + section.title());
                    windows--; // è la stessa finestra
                    UiSmoke.snapshot(s, file + "-" + ++n + ".png");
                }
            }
            sections.select(selected);
        }
    }

    /** I testi tagliati di una finestra. */
    private void check(Stage s, String where) {
        windows++;
        Parent root = s.getScene().getRoot();
        root.applyCss();
        root.layout();
        List<Labeled> labels = new ArrayList<>();
        collect(root, labels);
        for (Labeled l : labels) {
            texts++;
            if (l.isTextTruncated() && !wanted(l)) {
                findings.add("tagliato: " + where + " › " + l.getClass().getSimpleName() + " «" + l.getText()
                        + "» (" + Math.round(l.getWidth()) + " px)");
            }
        }
        prompts(root, where);
        cutSections(root, where);
        // Le linguette del pannello laterale sono tre e devono starci. Altrove (pagine di un
        // oggetto) sono più di dieci e la freccia «altre» è voluta.
        for (Node pane : root.lookupAll(".side-tabs")) {
            if (pane instanceof TabPane tabs) {
                for (Node more : tabs.lookupAll(".tab-down-button")) {
                    if (shown(more)) {
                        findings.add("tagliato: " + where + " › linguette del pannello laterale");
                    }
                }
            }
        }
    }

    /** I nomi delle sezioni delle preferenze stanno in un elenco: le celle qui sopra non si guardano. */
    private void cutSections(Parent root, String where) {
        for (Node cell : root.lookupAll(".prefs-sections .list-cell")) {
            if (cell instanceof Labeled l && l.isTextTruncated()) {
                findings.add("tagliato: " + where + " › sezione «" + l.getText() + "»");
            }
        }
    }

    /** Il testo suggerito di una casella vuota non ha i puntini: se è troppo lungo si ferma al bordo. */
    private void prompts(Node n, String where) {
        if (!n.isVisible() || n instanceof Cell<?>) {
            return;
        }
        // Un percorso proposto è un dato della macchina, non un testo da tradurre.
        if (n instanceof TextField f && f.getPromptText() != null && !f.getPromptText().isBlank()
                && !new java.io.File(f.getPromptText()).isAbsolute()
                && (f.getText() == null || f.getText().isEmpty()) && f.getWidth() > 0) {
            texts++;
            Text prompt = new Text(f.getPromptText());
            prompt.setFont(f.getFont());
            double room = f.getWidth() - f.snappedLeftInset() - f.snappedRightInset();
            if (prompt.getLayoutBounds().getWidth() > room + 1) {
                findings.add("tagliato: " + where + " › suggerimento «" + f.getPromptText() + "» ("
                        + Math.round(room) + " px)");
            }
        }
        if (n instanceof Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                prompts(c, where);
            }
        }
    }

    /** Un testo troncato apposta mostra quello intero nel suggerimento. */
    private static boolean wanted(Labeled l) {
        return l.getTooltip() != null && l.getText() != null && l.getTooltip().getText() != null
                && l.getTooltip().getText().contains(l.getText().replace("…", "").strip());
    }

    private static void collect(Node n, List<Labeled> out) {
        if (!n.isVisible() || n instanceof Cell<?>) {
            return;
        }
        if (n instanceof Labeled l && l.getText() != null && !l.getText().isBlank()) {
            out.add(l);
        }
        if (n instanceof Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                collect(c, out);
            }
        }
    }

    private boolean ended;

    private void end() {
        if (ended) {
            return;
        }
        ended = true;
        for (String f : findings) {
            System.out.println("LINGUA " + f);
        }
        System.out.println("SMOKE lingue: lingua=" + language + " finestre=" + windows + " testi=" + texts
                + " problemi=" + findings);
        UiSmoke.finishSmoke(app, window, findings.isEmpty());
    }

    /** Un passo dopo un'attesa; un errore diventa un problema e la prova arriva comunque in fondo. */
    private void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> {
            try {
                r.run();
            } catch (RuntimeException ex) {
                findings.add("errore: " + ex);
                end();
            }
        });
        p.play();
    }
}
