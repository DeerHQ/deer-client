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
import javafx.scene.AccessibleAttribute;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.TraversalDirection;
import javafx.scene.control.Cell;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextInputControl;
import javafx.stage.PopupWindow;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «a11y» di {@link UiSmoke}: il controllo automatico
 * dell'accessibilità sull'interfaccia vera. Apre la finestra principale con
 * un editor e i suoi risultati, l'editor di una tabella, il diagramma ER, le
 * altre schede, poi la finestra della connessione, le preferenze e le
 * finestre degli strumenti. In ognuna percorre tutta la scena e segnala:
 *
 * <ul>
 * <li>ogni controllo che prende il fuoco dalla tastiera e non ha un nome per
 * il lettore di schermo: né un testo, né un testo accessibile, né
 * un'etichetta che lo indica;</li>
 * <li>ogni controllo visibile e attivo a cui il tasto Tab non arriva;</li>
 * <li>le zone della finestra principale che F6 non raggiunge;</li>
 * <li>ogni testo che non stacca dal suo sfondo quanto chiede WCAG 2.1 AA,
 * misurato sui colori veri della scena, anche nelle righe scelte
 * ({@link ContrastAudit});</li>
 * <li>ogni menu contestuale e ogni azione al clic su un nodo che la tastiera
 * non raggiunge;</li>
 * <li>ogni finestra secondaria che Esc non chiude;</li>
 * <li>ogni area di codice modificabile fuori dalla finestra principale, dove
 * Tab rientrerebbe il testo e F6 non c'è.</li>
 * </ul>
 *
 * Stampa inoltre, senza farne un errore, i passi di Tab che tornano
 * indietro nella stessa colonna e il pulsante predefinito di ogni finestra.
 *
 * Non sostituisce una prova con un lettore di schermo vero: dice che i nomi
 * ci sono, non che si ascoltano bene. Si lancia con
 * {@code ./gradlew :app-desktop:uiSmoke -PsmokeArgs="a11y"} per il tema
 * chiaro e con {@code -PsmokeArgs="a11y dark"} per quello scuro.
 */
final class A11ySmoke {
    private static final String SQL = "SELECT id, cliente_id, importo, creato FROM ordini ORDER BY id";

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String theme;
    private final String base;
    private final Set<String> findings = new LinkedHashSet<>();
    private final Set<Node> checked = new HashSet<>();
    private final ContrastAudit contrast = new ContrastAudit();
    private final Set<String> order = new LinkedHashSet<>();
    private int windows;
    private int escaped;

    A11ySmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String theme, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.theme = theme;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        MainWindow.applyTheme(stage.getScene(), theme);
        deer.client.app.ui.Theme.install(theme);
        MetaNode ordini = new MetaNode(MetaKind.TABLE, "ordini", null, null, null, null, "", false);
        window.openEditor(profile, SQL, true);
        later(2.5, () -> {
            menu("editor.replace");
            window.openObject(profile, ordini, deer.client.app.objects.ObjectEditorTab.Page.DATA);
        });
        later(5.0, () -> window.openErDiagram(profile, null, null));
        later(7.3, this::erKeyboard);
        later(7.5, () -> {
            menu("menu.queryLog");
            menu("menu.compareSchemas");
            window.newTable(profile, null, null);
            menu("menu.scripts");
        });
        later(9.0, () -> {
            // Si torna all'editor con i risultati: è la scena che si fotografa.
            selectFirstEditor();
            // I pannelli accanto alla griglia: valore, riga, testo, calcoli, metadati, gruppi.
            for (Node n : stage.getScene().getRoot().lookupAll(".results-bar .toggle-button")) {
                if (n instanceof javafx.scene.control.ToggleButton t && shown(t) && !t.isSelected()) {
                    t.fire();
                }
            }
        });
        later(10.0, () -> {
            audit(stage);
            regions();
            UiSmoke.snapshot(stage, base + "-a11y-" + theme + ".png");
            dialogs();
        });
    }

    private void dialogs() {
        step(windows(app, window, profile, this::menu), 0);
    }

    /**
     * Le finestre secondarie che le prove aprono una dopo l'altra: le prime
     * due sono la connessione e le preferenze. Le usa anche {@link LingueSmoke}.
     */
    static List<Runnable> windows(AppContext app, MainWindow window, ConnectionProfile profile,
            java.util.function.Consumer<String> menu) {
        return List.of(
                () -> window.editConnection(profile),
                () -> PreferencesDialog.show(app),
                () -> menu.accept("menu.history"),
                () -> menu.accept("menu.shortcuts"),
                () -> menu.accept("menu.palette"),
                () -> menu.accept("menu.pending"),
                () -> menu.accept("menu.tips"),
                () -> menu.accept("menu.search"),
                () -> menu.accept("menu.templates"),
                () -> menu.accept("menu.tasks"),
                () -> menu.accept("menu.about"),
                () -> menu.accept("menu.sessions"),
                () -> menu.accept("ai.menu"),
                () -> deer.client.app.tools.TransactionDialog.show(app, profile),
                () -> deer.client.app.tools.DriverManagerDialog.show(app),
                () -> deer.client.app.tools.DataTransferDialog.show(app, profile),
                () -> deer.client.app.tools.MultiExportDialog.show(app, profile),
                () -> deer.client.app.tools.ScriptRunDialog.show(app, profile),
                () -> deer.client.app.tools.BackupDialog.show(app, profile, false),
                () -> deer.client.app.tools.LockMonitorDialog.show(app, profile),
                () -> deer.client.app.tools.ServerDashboard.show(app, profile),
                () -> deer.client.app.tools.ServerHealthWindow.show(app, profile),
                () -> deer.client.app.tools.DataSearchDialog.show(app, profile, null, null),
                () -> deer.client.app.tools.SavedTasksDialog.show(app),
                () -> deer.client.app.tools.PluginManagerDialog.show(app),
                () -> deer.client.app.tools.UpdateDialog.show(app),
                () -> deer.client.app.anonymize.AnonymizeDialog.show(app, profile, new MetaNode(MetaKind.TABLE,
                        "ordini", null, null, null, null, "", false)),
                () -> menu.accept("menu.simulationSettings"),
                () -> deer.client.app.intro.IntroWindow.show(null, true));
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
                    if (s.getIcons().isEmpty()) {
                        findings.add("finestra " + i + " senza l'icona di Deer Client: " + s.getTitle());
                    }
                    audit(s);
                    if (i < 2) {
                        UiSmoke.snapshot(s, base + "-a11y-" + theme + "-" + (i == 0 ? "conn" : "prefs") + ".png");
                    }
                    escape(s);
                }
            }
            step(opens, i + 1);
        });
    }

    private void end() {
        findings.addAll(contrast.findings());
        for (String o : order) {
            System.out.println("A11Y-ORDINE " + o);
        }
        for (String f : findings) {
            System.out.println("A11Y " + f);
        }
        System.out.println(String.format(java.util.Locale.ROOT,
                "SMOKE a11y: contrasto: testi misurati=%d non misurabili=%d minimo=%.2f sotto soglia=%d",
                contrast.measured(), contrast.skipped(), contrast.min(), contrast.findings().size()));
        System.out.println("SMOKE a11y: finestre chiuse con Esc=" + escaped + " su " + (windows - 1)
                + ", passi di Tab all'indietro=" + order.size());
        System.out.println("SMOKE a11y: tema=" + theme + " finestre=" + windows + " controlli=" + checked.size()
                + " problemi=" + findings);
        UiSmoke.finishSmoke(app, window, findings.isEmpty());
    }

    /** Esegue la voce di menu con questo testo: è il modo in cui la apre chi usa la tastiera. */
    private void menu(String key) {
        MenuItem item = menuItem(window, key);
        if (item == null) {
            findings.add("voce di menu non trovata: " + key);
        } else {
            item.fire();
        }
    }

    /** La voce dei menu della finestra principale con il testo di questa chiave, o null. */
    static MenuItem menuItem(MainWindow window, String key) {
        return find(window.menus(), I18n.t(key));
    }

    private static MenuItem find(List<? extends MenuItem> items, String text) {
        for (MenuItem item : items) {
            if (item instanceof Menu m) {
                MenuItem found = find(m.getItems(), text);
                if (found != null) {
                    return found;
                }
            } else if (text.equals(item.getText())) {
                return item;
            }
        }
        return null;
    }

    private void selectFirstEditor() {
        for (Node n : stage.getScene().getRoot().lookupAll(".editor-tabs")) {
            if (n instanceof TabPane tp && !tp.getTabs().isEmpty()) {
                tp.getSelectionModel().select(0);
            }
        }
        for (Node n : stage.getScene().getRoot().lookupAll(".side-tabs")) {
            if (n instanceof TabPane tp && !tp.getTabs().isEmpty()) {
                tp.getSelectionModel().select(0);
            }
        }
    }

    // ------------------------------------------------------------- controllo

    /** Controlla una finestra: i nomi in tutta la scena, il giro di Tab in ogni scheda. */
    private void audit(Stage s) {
        windows++;
        String where = s == stage ? "finestra principale" : "«" + s.getTitle() + "»";
        Parent root = s.getScene().getRoot();
        settle(root);
        names(root, where);
        if (s != stage) {
            buttons(s, where);
        }
        Node owner = s.getScene().getFocusOwner();
        tabStates(s.getScene(), root, where, new HashSet<>());
        if (owner != null && owner.getScene() == s.getScene()) {
            owner.requestFocus();
        }
    }

    private static void settle(Parent root) {
        root.applyCss();
        root.layout();
    }

    /** Il giro di Tab nello stato attuale, poi in ogni scheda dei pannelli a schede e sezione delle preferenze. */
    private void tabStates(Scene scene, Parent root, String where, Set<Node> done) {
        settle(root);
        names(root, where);
        mouseOnly(root, where);
        contrast.measure(root, stripTab(where));
        selectedRows(scene, root, where);
        reach(scene, where);
        List<TabPane> panes = new ArrayList<>();
        collect(root, n -> n instanceof TabPane tp && shown(n) && tp.getTabs().size() > 1 && !done.contains(tp),
                panes);
        for (TabPane tp : panes) {
            if (!done.add(tp) || !shown(tp)) {
                continue;
            }
            Tab selected = tp.getSelectionModel().getSelectedItem();
            for (Tab t : List.copyOf(tp.getTabs())) {
                if (t == selected || t.isDisable()) {
                    continue;
                }
                tp.getSelectionModel().select(t);
                tabStates(scene, root, where + " › " + t.getText(), new HashSet<>(done));
            }
            tp.getSelectionModel().select(selected);
            settle(root);
        }
        // Le sezioni delle preferenze sono un elenco: il giro si fa anche in ognuna.
        if (root.lookup(".prefs-sections") != null && root.lookup(".prefs-sections").getParent()
                instanceof PreferencesSections sections && !done.contains(sections)) {
            PreferencesSections.Section selected = sections.selected();
            Set<Node> visited = new HashSet<>(done);
            visited.add(sections);
            for (PreferencesSections.Section s : sections.listed()) {
                if (s != selected) {
                    sections.select(s);
                    tabStates(scene, root, where + " › " + s.title(), new HashSet<>(visited));
                }
            }
            sections.select(selected);
            settle(root);
        }
    }

    /** Ogni controllo che prende il fuoco deve avere un nome. */
    private void names(Parent root, String where) {
        List<Node> focusable = new ArrayList<>();
        collect(root, n -> n.isFocusTraversable() && !internal(n), focusable);
        for (Node n : focusable) {
            checked.add(n);
            if (name(n).isEmpty()) {
                findings.add("senza nome: " + stripTab(where) + " › " + describe(n));
            }
        }
    }

    /** Il nome di una scheda cambia a ogni giro: nei problemi dei nomi basta la finestra. */
    private static String stripTab(String where) {
        int i = where.indexOf(" › ");
        return i < 0 ? where : where.substring(0, i);
    }

    /** Il nome che un lettore di schermo trova: testo accessibile, etichetta che indica il controllo, testo. */
    private static String name(Node n) {
        String text = n.getAccessibleText();
        if (text != null && !text.isBlank()) {
            return text;
        }
        if (n.queryAccessibleAttribute(AccessibleAttribute.LABELED_BY) instanceof Labeled by && by.getText() != null
                && !by.getText().isBlank()) {
            return by.getText();
        }
        if (n instanceof Labeled l && !(n instanceof Cell<?>) && l.getText() != null
                && !l.getText().isBlank()) {
            return l.getText();
        }
        return "";
    }

    /** Parte dal primo controllo e preme Tab finché il giro si chiude: chi resta fuori non è raggiungibile. */
    private void reach(Scene scene, String where) {
        List<Node> candidates = new ArrayList<>();
        collect(scene.getRoot(), n -> n.isFocusTraversable() && !internal(n) && shown(n) && !n.isDisabled()
                && n.getBoundsInLocal().getWidth() > 0 && n.getBoundsInLocal().getHeight() > 0
                && n.localToScene(n.getBoundsInLocal()).getWidth() > 0, candidates);
        if (candidates.isEmpty()) {
            return;
        }
        Set<Node> visited = new HashSet<>();
        if (scene.getFocusOwner() == null || !shown(scene.getFocusOwner())) {
            candidates.getFirst().requestFocus();
        }
        int limit = candidates.size() * 4 + 40;
        for (int i = 0; i < limit && !visited.containsAll(candidates); i++) {
            Node owner = scene.getFocusOwner();
            if (owner == null) {
                break;
            }
            visited.add(owner);
            owner.requestFocusTraversal(TraversalDirection.NEXT);
            backwards(owner, scene.getFocusOwner(), where);
        }
        for (Node n : candidates) {
            if (!visited.contains(n) && !groupVisited(n, visited)) {
                findings.add("non raggiungibile con Tab: " + where + " › " + describe(n));
            }
        }
    }

    /**
     * Un passo di Tab che torna indietro: il controllo successivo sta tutto
     * sopra quello di prima, nella stessa colonna. Il ritorno dall'ultimo al
     * primo è uno solo per giro e si riconosce a vista; il resto è un ordine
     * diverso da quello di lettura. È un'informazione, non un errore.
     */
    private void backwards(Node from, Node to, String where) {
        if (to == null || to == from) {
            return;
        }
        javafx.geometry.Bounds a = from.localToScene(from.getBoundsInLocal());
        javafx.geometry.Bounds b = to.localToScene(to.getBoundsInLocal());
        if (a != null && b != null && b.getMaxY() <= a.getMinY() && b.getMinX() < a.getMaxX()
                && a.getMinX() < b.getMaxX()) {
            order.add(stripTab(where) + ": " + type(from) + " → " + type(to));
        }
    }

    /**
     * Le righe scelte: in ogni tabella, albero ed elenco si sceglie la prima
     * riga, se nessuna lo è, e si misura il contrasto del controllo con il
     * fuoco e senza, perché il colore della selezione cambia.
     */
    private void selectedRows(Scene scene, Parent root, String where) {
        List<Control> views = new ArrayList<>();
        collect(root, n -> shown(n) && !n.isDisabled() && (n instanceof javafx.scene.control.TableView<?>
                || n instanceof javafx.scene.control.TreeView<?> || n instanceof javafx.scene.control.ListView<?>
                || n instanceof javafx.scene.control.TreeTableView<?>), views);
        Node owner = scene.getFocusOwner();
        for (Control view : views) {
            if (!rowsChecked.add(view)) {
                continue;
            }
            switch (view) {
                case javafx.scene.control.TableView<?> t when !t.getItems().isEmpty()
                        && t.getSelectionModel().isEmpty() -> t.getSelectionModel().select(0);
                case javafx.scene.control.TreeView<?> t when t.getExpandedItemCount() > 0
                        && t.getSelectionModel().isEmpty() -> t.getSelectionModel().select(0);
                case javafx.scene.control.ListView<?> l when !l.getItems().isEmpty()
                        && l.getSelectionModel().isEmpty() -> l.getSelectionModel().select(0);
                case javafx.scene.control.TreeTableView<?> t when t.getExpandedItemCount() > 0
                        && t.getSelectionModel().isEmpty() -> t.getSelectionModel().select(0);
                default -> {
                }
            }
            settle(root);
            contrast.measure(view, stripTab(where) + " › riga scelta");
            if (view.isFocusTraversable()) {
                view.requestFocus();
                settle(root);
                contrast.measure(view, stripTab(where) + " › riga scelta, con il fuoco");
            }
        }
        if (owner != null && owner.getScene() == scene) {
            owner.requestFocus();
        }
        settle(root);
    }

    private final Set<Node> rowsChecked = new HashSet<>();

    /**
     * Un menu contestuale, o un'azione al clic, su un nodo che non prende il
     * fuoco e non sta dentro un controllo che lo prende: la tastiera non ci
     * arriva. L'indicatore delle attività nella barra di stato è escluso: fa
     * ciò che fa il pulsante «Attività» della barra degli strumenti. Anche
     * il menu contestuale della barra degli strumenti è escluso: la sua sola
     * voce, «Personalizza la barra», sta anche nel menu principale.
     */
    private void mouseOnly(Parent root, String where) {
        List<Node> nodes = new ArrayList<>();
        collect(root, n -> shown(n) && !n.isDisabled() && (n instanceof Control c && c.getContextMenu() != null
                || n.getOnContextMenuRequested() != null || n.getOnMouseClicked() != null), nodes);
        for (Node n : nodes) {
            boolean reachable = false;
            for (Node p = n; p != null && !reachable; p = p.getParent()) {
                reachable = p.isFocusTraversable();
            }
            if (!reachable && !n.getStyleClass().contains("tasks-status") && !n.getStyleClass().contains("main-toolbar")) {
                findings.add("solo con il mouse: " + stripTab(where) + " › " + describe(n));
            }
        }
        // Un'area di codice modificabile usa Tab per il rientro: fuori dalla finestra principale manca F6 per uscirne.
        if (root.getScene() != stage.getScene()) {
            List<Node> areas = new ArrayList<>();
            collect(root, n -> n instanceof org.fxmisc.richtext.GenericStyledArea<?, ?, ?> area && area.isEditable()
                    && shown(n) && n.isFocusTraversable(), areas);
            for (Node n : areas) {
                findings.add("Tab non esce dall'area di codice: " + stripTab(where) + " › " + describe(n));
            }
        }
    }

    /** Stampa il pulsante predefinito e quello di annullamento della finestra. */
    private void buttons(Stage s, String where) {
        List<javafx.scene.control.Button> all = new ArrayList<>();
        collect(s.getScene().getRoot(), n -> n instanceof javafx.scene.control.Button, all);
        String def = all.stream().filter(javafx.scene.control.Button::isDefaultButton)
                .map(javafx.scene.control.Button::getText).findFirst().orElse("—");
        String cancel = all.stream().filter(javafx.scene.control.Button::isCancelButton)
                .map(javafx.scene.control.Button::getText).findFirst().orElse("—");
        System.out.println("SMOKE a11y: " + where + " predefinito=" + def + " annulla=" + cancel);
    }

    /** Preme Esc dove sta il fuoco: la finestra deve chiudersi. */
    private void escape(Stage s) {
        // Il caso più difficile: il fuoco in un elenco, una tabella, un albero o un'area di testo,
        // che consumano Esc. Se la finestra non ne ha, dove il fuoco sta già.
        List<Node> eaters = new ArrayList<>();
        collect(s.getScene().getRoot(), n -> n.isFocusTraversable() && shown(n) && !n.isDisabled()
                && (n instanceof javafx.scene.control.ListView<?> || n instanceof javafx.scene.control.TableView<?>
                        || n instanceof javafx.scene.control.TreeView<?>
                        || n instanceof javafx.scene.control.TextArea), eaters);
        if (!eaters.isEmpty()) {
            eaters.getFirst().requestFocus();
        }
        Node target = s.getScene().getFocusOwner() != null ? s.getScene().getFocusOwner() : s.getScene().getRoot();
        press(target, javafx.scene.input.KeyCode.ESCAPE);
        if (s.isShowing()) {
            findings.add("Esc non chiude «" + s.getTitle() + "»");
            s.close();
        } else {
            escaped++;
        }
    }

    /** Il campo dentro una casella numerica o una combo: per la tastiera e per il lettore è il controllo che lo contiene. */
    private static boolean internal(Node n) {
        return n.getParent() instanceof javafx.scene.control.Spinner<?> || n.getParent() instanceof ComboBoxBase<?>;
    }

    /** In un gruppo di pulsanti a scelta unica Tab arriva a quello scelto; agli altri si passa con le frecce. */
    private static boolean groupVisited(Node n, Set<Node> visited) {
        return n instanceof javafx.scene.control.Toggle t && t.getToggleGroup() != null
                && t.getToggleGroup().getToggles().stream().anyMatch(visited::contains);
    }

    /** Nel diagramma ER le frecce scelgono una tabella, e il testo per il lettore di schermo la nomina. */
    private void erKeyboard() {
        Node er = stage.getScene().getRoot().lookup(".er-diagram");
        if (er == null) {
            findings.add("diagramma ER non trovato");
            return;
        }
        String empty = er.getAccessibleText();
        press(er, javafx.scene.input.KeyCode.HOME);
        String first = er.getAccessibleText();
        press(er, javafx.scene.input.KeyCode.RIGHT);
        press(er, javafx.scene.input.KeyCode.DOWN);
        String moved = er.getAccessibleText();
        press(er, javafx.scene.input.KeyCode.ESCAPE);
        String cleared = er.getAccessibleText();
        if (first == null || first.equals(empty)) {
            findings.add("diagramma ER: Home non sceglie una tabella");
        }
        if (moved == null || moved.equals(first)) {
            findings.add("diagramma ER: le frecce non cambiano la tabella scelta");
        }
        if (cleared == null || !cleared.equals(empty)) {
            findings.add("diagramma ER: Esc non toglie la selezione");
        }
        System.out.println("SMOKE a11y: diagramma ER=[" + empty + " | " + first + " | " + moved + "]");
    }

    private static void press(Node node, javafx.scene.input.KeyCode code) {
        node.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", code, false,
                false, false, false));
    }

    /** F6 deve passare per navigator, editor, risultati e barra di stato, e tornare al punto di partenza. */
    private void regions() {
        Scene scene = stage.getScene();
        List<String> seen = new ArrayList<>();
        Node first = null;
        for (int i = 0; i < 12; i++) {
            Node n = window.cycleRegion(1);
            if (n == null || n == first) {
                break;
            }
            if (first == null) {
                first = n;
            }
            if (scene.getFocusOwner() != n) {
                findings.add("F6 non mette il fuoco su " + describe(n));
            }
            seen.add(regionOf(n));
        }
        System.out.println("SMOKE a11y: zone di F6=" + seen);
        for (String wanted : List.of("navigator", "editor", "results", "status-bar")) {
            if (!seen.contains(wanted)) {
                findings.add("F6 non raggiunge la zona " + wanted);
            }
        }
    }

    private static String regionOf(Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            for (String c : List.of("status-bar", "results", "results-tabs", "sql-editor", "side-tabs", "main-toolbar")) {
                if (n.getStyleClass().contains(c)) {
                    return switch (c) {
                        case "sql-editor" -> "editor";
                        case "side-tabs" -> "navigator";
                        case "results-tabs" -> "results";
                        default -> c;
                    };
                }
            }
        }
        return describe(node);
    }

    private static boolean shown(Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (!n.isVisible()) {
                return false;
            }
        }
        return node.getScene() != null;
    }

    private static <T extends Node> void collect(Node node, java.util.function.Predicate<Node> keep, List<T> out) {
        if (keep.test(node)) {
            @SuppressWarnings("unchecked")
            T t = (T) node;
            out.add(t);
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                collect(child, keep, out);
            }
        }
    }

    /** Il controllo e dove sta: tipo, classi CSS, testo di esempio o suggerimento, e gli antenati che dicono qualcosa. */
    private static String describe(Node n) {
        StringBuilder out = new StringBuilder(type(n));
        String hint = switch (n) {
            case TextInputControl t -> t.getPromptText();
            case ComboBoxBase<?> c -> c.getPromptText();
            default -> null;
        };
        if ((hint == null || hint.isBlank()) && n instanceof Control c && c.getTooltip() != null) {
            hint = c.getTooltip().getText();
        }
        if (hint != null && !hint.isBlank()) {
            out.append("{").append(hint).append("}");
        }
        int levels = 0;
        for (Node p = n.getParent(); p != null && levels < 4; p = p.getParent()) {
            if (!p.getStyleClass().isEmpty() || p.getId() != null) {
                out.append(" ‹ ").append(type(p));
                levels++;
            }
        }
        return out.toString();
    }

    private static String type(Node n) {
        Class<?> c = n.getClass();
        while (c.getSimpleName().isEmpty()) {
            c = c.getSuperclass();
        }
        StringBuilder out = new StringBuilder(c.getSimpleName());
        if (n.getId() != null) {
            out.append('#').append(n.getId());
        }
        n.getStyleClass().stream().limit(3).forEach(s -> out.append('.').append(s));
        return out.toString();
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}
