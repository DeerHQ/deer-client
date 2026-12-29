package deer.client.app.ui;

import deer.client.app.shell.Keymap.FixedShortcut;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import javafx.collections.ListChangeListener;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.AccessibleAttribute;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Accordion;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToolBar;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Pane;
import javafx.stage.PopupWindow;
import javafx.stage.Window;

/**
 * L'accessibilità in un posto solo: i nomi che un lettore di schermo legge
 * (VoiceOver, Narrator, Orca), il tasto del menu contestuale e il giro tra le
 * zone della finestra con F6.
 *
 * <p>Un controllo ha un nome se ha un testo visibile, un testo accessibile
 * ({@link Node#setAccessibleText}) o un'etichetta che lo indica
 * ({@link Label#setLabelFor}). {@link #form(Node)} lega le etichette dei
 * moduli ai controlli che hanno accanto: una griglia «etichetta, campo» non
 * deve ripetere il testo. {@link #install()} lo fa da sé per ogni finestra
 * che si apre e per ciò che vi entra dopo; i nomi che nessuna etichetta dà
 * (tabelle, alberi, aree di testo, pannelli a schede) si scrivono con
 * {@link #name(Node, String)}.
 */
public final class A11y {
    private static boolean installed;

    private A11y() {}

    /** Dà al controllo il nome letto dal lettore di schermo. */
    public static <T extends Node> T name(T node, String text) {
        node.setAccessibleText(text);
        return node;
    }

    /** Dà al controllo il nome e una frase d'aiuto, letta dopo il nome. */
    public static <T extends Node> T name(T node, String text, String help) {
        node.setAccessibleText(text);
        node.setAccessibleHelp(help);
        return node;
    }

    /** L'etichetta diventa il nome del controllo. */
    public static <T extends Node> T labelled(Label label, T node) {
        label.setLabelFor(node);
        return node;
    }

    /**
     * Presenta un nodo disegnato a mano (un diagramma, un grafico) al lettore
     * di schermo: ruolo, descrizione del ruolo e nome.
     */
    public static <T extends Node> T describe(T node, AccessibleRole role, String roleDescription, String text) {
        node.setAccessibleRole(role);
        node.setAccessibleRoleDescription(roleDescription);
        node.setAccessibleText(text);
        return node;
    }

    /**
     * In una cella con una casella di spunta, la casella prende il nome dato:
     * senza, il lettore di schermo direbbe solo «casella di spunta».
     */
    public static <C extends Labeled> C checkCell(C cell, Supplier<String> name) {
        Runnable update = () -> {
            if (cell.getGraphic() instanceof javafx.scene.control.CheckBox box) {
                String text = name.get();
                box.setAccessibleText(text == null || text.isBlank() ? null : text);
            }
        };
        cell.graphicProperty().addListener(o -> update.run());
        cell.textProperty().addListener(o -> update.run());
        update.run();
        return cell;
    }

    /**
     * Una cella disegnata con icone ed etichette, senza testo proprio, prende
     * come nome i testi delle sue etichette: senza, il lettore di schermo
     * passerebbe sulle righe in silenzio. Il nome segue il contenuto.
     */
    public static <C extends javafx.scene.control.Cell<?>> C readGraphic(C cell) {
        boolean[] pending = {false};
        Runnable update = () -> {
            pending[0] = false;
            boolean ownText = cell.getText() != null && !cell.getText().isBlank();
            cell.setAccessibleText(ownText || cell.getGraphic() == null ? null : texts(cell.getGraphic()));
        };
        javafx.beans.InvalidationListener changed = o -> {
            if (!pending[0]) {
                pending[0] = true;
                // Dopo updateItem: lì le etichette hanno già il testo nuovo.
                javafx.application.Platform.runLater(update);
            }
        };
        cell.itemProperty().addListener(changed);
        cell.graphicProperty().addListener(changed);
        cell.textProperty().addListener(changed);
        return cell;
    }

    /** I testi delle etichette sotto un nodo, nell'ordine in cui si vedono, separati da virgole. */
    static String texts(Node node) {
        List<String> out = new ArrayList<>();
        texts(node, out);
        return out.isEmpty() ? null : String.join(", ", out);
    }

    private static void texts(Node node, List<String> out) {
        if (!node.isVisible()) {
            return;
        }
        if (node instanceof Labeled l) {
            String text = l.getText() != null && !l.getText().isBlank() ? l.getText().strip() : l.getAccessibleText();
            if (text != null && !text.isBlank()) {
                out.add(text.strip());
            }
            return;
        }
        if (node instanceof javafx.scene.text.Text t) {
            if (t.getText() != null && !t.getText().isBlank()) {
                out.add(t.getText().strip());
            }
            return;
        }
        if (node instanceof Pane p) {
            for (Node child : p.getChildren()) {
                texts(child, out);
            }
        }
    }

    /** Il nome che il lettore di schermo legge per questo nodo; vuoto se non ne ha. */
    public static String nameOf(Node node) {
        String text = node.getAccessibleText();
        if (text != null && !text.isBlank()) {
            return text.strip();
        }
        if (node.queryAccessibleAttribute(AccessibleAttribute.LABELED_BY) instanceof Labeled by
                && by.getText() != null && !by.getText().isBlank()) {
            return by.getText().strip();
        }
        if (node instanceof Labeled l && !(node instanceof javafx.scene.control.Cell<?>)
                && l.getText() != null && !l.getText().isBlank()) {
            return l.getText().strip();
        }
        return "";
    }

    /** Vero se il nodo prende il fuoco dalla tastiera e non ha un nome. */
    public static boolean needsName(Node node) {
        return node.isFocusTraversable() && !(node instanceof Label) && nameOf(node).isEmpty();
    }

    /**
     * Dà un nome ai controlli di un modulo che non ne hanno, guardando ciò
     * che si vede: l'etichetta nella stessa riga di una griglia, l'etichetta
     * che precede il controllo nel suo contenitore, poi il testo di esempio
     * del campo e infine il suggerimento.
     */
    public static void form(Node root) {
        if (root == null) {
            return;
        }
        List<Node> all = new ArrayList<>();
        collect(root, all, java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
        for (Node n : all) {
            if (n instanceof GridPane grid) {
                bindGrid(grid);
            }
        }
        for (Node n : all) {
            if (n instanceof Pane pane && !(n instanceof GridPane)) {
                bindSiblings(pane.getChildren());
            } else if (n instanceof ToolBar bar) {
                bindSiblings(bar.getItems());
            }
        }
        for (Node n : all) {
            if (needsName(n)) {
                fallback(n);
            }
        }
    }

    /** Il sottoalbero logico: anche il contenuto di schede e pannelli che non hanno ancora una skin. */
    private static void collect(Node node, List<Node> out, java.util.Set<Node> seen) {
        if (!seen.add(node)) {
            return;
        }
        out.add(node);
        switch (node) {
            case TabPane tabs -> {
                for (Tab t : tabs.getTabs()) {
                    if (t.getContent() != null) {
                        collect(t.getContent(), out, seen);
                    }
                }
            }
            case ScrollPane scroll when scroll.getContent() != null -> collect(scroll.getContent(), out, seen);
            case SplitPane split -> split.getItems().forEach(i -> collect(i, out, seen));
            case TitledPane titled when titled.getContent() != null -> collect(titled.getContent(), out, seen);
            case Accordion accordion -> accordion.getPanes().forEach(p -> collect(p, out, seen));
            case ToolBar bar -> bar.getItems().forEach(i -> collect(i, out, seen));
            case Control _ -> {
                // Le celle e le parti interne di un controllo non sono campi di un modulo;
                // lo stesso vale, più sotto, per ciò che sta dentro un nodo che prende il fuoco.
            }
            case Parent p when !p.isFocusTraversable() -> {
                for (Node child : List.copyOf(p.getChildrenUnmodifiable())) {
                    collect(child, out, seen);
                }
            }
            default -> {
            }
        }
    }

    private static void bindGrid(GridPane grid) {
        for (Node child : grid.getChildren()) {
            if (!(child instanceof Label label) || !free(label)) {
                continue;
            }
            int row = index(GridPane.getRowIndex(label));
            int column = index(GridPane.getColumnIndex(label));
            Node next = null;
            int nextColumn = Integer.MAX_VALUE;
            for (Node other : grid.getChildren()) {
                int c = index(GridPane.getColumnIndex(other));
                if (other != label && index(GridPane.getRowIndex(other)) == row && c > column && c < nextColumn) {
                    next = other;
                    nextColumn = c;
                }
            }
            Node target = next == null ? null : firstUnnamed(next);
            if (target != null) {
                label.setLabelFor(target);
            }
        }
    }

    private static void bindSiblings(List<Node> children) {
        for (int i = 0; i + 1 < children.size(); i++) {
            if (children.get(i) instanceof Label label && free(label)) {
                Node target = firstUnnamed(children.get(i + 1));
                if (target != null) {
                    label.setLabelFor(target);
                }
            }
        }
    }

    private static boolean free(Label label) {
        return label.getLabelFor() == null && label.getText() != null && !label.getText().isBlank();
    }

    private static int index(Integer value) {
        return value == null ? 0 : value;
    }

    /** Il nodo stesso se gli manca un nome, o il primo che ne manca dentro un contenitore semplice. */
    private static Node firstUnnamed(Node node) {
        if (node instanceof Label) {
            return null;
        }
        if (needsName(node)) {
            return node;
        }
        if (node instanceof Pane pane) {
            for (Node child : pane.getChildren()) {
                if (child instanceof Label) {
                    return null;
                }
                if (needsName(child)) {
                    return child;
                }
            }
        }
        return null;
    }

    private static void fallback(Node node) {
        String prompt = switch (node) {
            case TextInputControl t -> t.getPromptText();
            case ComboBoxBase<?> c -> c.getPromptText();
            default -> null;
        };
        if (prompt != null && !prompt.isBlank()) {
            node.setAccessibleText(prompt);
        } else if (node instanceof Control c && c.getTooltip() != null && c.getTooltip().getText() != null
                && !c.getTooltip().getText().isBlank()) {
            node.setAccessibleText(c.getTooltip().getText());
        } else {
            // L'unico campo di una finestra che chiede un valore: il suo nome è l'intestazione.
            for (Node p = node.getParent(); p != null; p = p.getParent()) {
                if (p instanceof javafx.scene.control.DialogPane pane) {
                    String header = pane.getHeaderText();
                    if (header != null && !header.isBlank()) {
                        node.setAccessibleText(header);
                    }
                    break;
                }
            }
        }
    }

    /**
     * Da qui in poi ogni finestra che si apre passa da {@link #form(Node)},
     * e ci ripassa quando il suo contenuto cambia.
     * Va chiamato sul thread dell'interfaccia.
     */
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
        for (Window w : List.copyOf(Window.getWindows())) {
            watch(w);
        }
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) {
                for (Window w : change.getAddedSubList()) {
                    watch(w);
                }
            }
        });
    }

    private static void watch(Window window) {
        if (window instanceof PopupWindow || window.getProperties().putIfAbsent(A11y.class, Boolean.TRUE) != null) {
            return;
        }
        if (window.getScene() != null) {
            watch(window.getScene());
        }
        if (window instanceof javafx.stage.Stage stage && stage.getOwner() != null) {
            escapeCloses(stage);
        }
        window.sceneProperty().addListener((o, a, scene) -> {
            if (scene != null) {
                watch(scene);
            }
        });
        window.showingProperty().addListener((o, a, showing) -> {
            if (showing && window.getScene() != null) {
                form(window.getScene().getRoot());
            }
        });
    }

    /**
     * Esc chiude una finestra secondaria, come il suo pulsante di chiusura:
     * chi ascolta la richiesta di chiusura può ancora rifiutarla. Le finestre
     * di dialogo lo fanno già da sé con il loro pulsante Annulla: qui si
     * aggiunge solo il caso in cui il fuoco sta in un controllo che si
     * mangia Esc. Un controllo che usa Esc per sé (un elenco aperto, una
     * cella in modifica) lo consuma prima.
     */
    private static void escapeCloses(javafx.stage.Stage stage) {
        Scene scene = stage.getScene();
        if (scene == null) {
            return;
        }
        boolean dialog = scene.getRoot() instanceof javafx.scene.control.DialogPane;
        Runnable close = () -> {
            javafx.stage.WindowEvent request = new javafx.stage.WindowEvent(stage,
                    javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST);
            if (stage.getOnCloseRequest() != null) {
                stage.getOnCloseRequest().handle(request);
            }
            if (!request.isConsumed()) {
                stage.close();
            }
        };
        // Elenchi, tabelle, alberi e aree di testo consumano Esc anche quando non lo usano:
        // con il fuoco lì la finestra non si chiuderebbe. Qui Esc viene preso prima di loro.
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() != KeyCode.ESCAPE || e.isShiftDown() || e.isControlDown() || e.isAltDown()
                    || e.isMetaDown() || !stage.isShowing() || !swallowsEscape(scene.getFocusOwner())) {
                return;
            }
            if (dialog) {
                javafx.scene.control.Button cancel = cancelButton(scene.getRoot());
                if (cancel == null || cancel.isDisabled()) {
                    return;
                }
                cancel.fire();
            } else {
                close.run();
            }
            e.consume();
        });
        if (!dialog) {
            scene.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
                if (e.getCode() == KeyCode.ESCAPE && !e.isConsumed() && stage.isShowing()) {
                    close.run();
                    e.consume();
                }
            });
        }
    }

    /**
     * Vero se il fuoco sta in un controllo che consuma Esc senza che gli
     * serva: un elenco, una tabella o un albero dove nessuna cella è in
     * modifica, o un'area di testo.
     */
    static boolean swallowsEscape(Node focusOwner) {
        for (Node n = focusOwner; n != null; n = n.getParent()) {
            switch (n) {
                case javafx.scene.control.ListView<?> l -> {
                    return l.getEditingIndex() < 0;
                }
                case javafx.scene.control.TableView<?> t -> {
                    return t.getEditingCell() == null;
                }
                case javafx.scene.control.TreeView<?> t -> {
                    return t.getEditingItem() == null;
                }
                case javafx.scene.control.TreeTableView<?> t -> {
                    return t.getEditingCell() == null;
                }
                case javafx.scene.control.TextArea _ -> {
                    return true;
                }
                default -> {
                }
            }
        }
        return false;
    }

    private static javafx.scene.control.Button cancelButton(Node root) {
        for (Node n : root.lookupAll(".button")) {
            if (n instanceof javafx.scene.control.Button b && b.isCancelButton() && shown(b)) {
                return b;
            }
        }
        return null;
    }

    private static void watch(Scene scene) {
        form(scene.getRoot());
        if (scene.getProperties().putIfAbsent(A11y.class, Boolean.TRUE) != null) {
            return;
        }
        // Schede, pagine e pannelli entrano nella scena anche dopo: a ogni aggiornamento
        // della scena, ma non più di due volte al secondo, le etichette si legano di nuovo.
        long[] last = {System.nanoTime()};
        scene.addPostLayoutPulseListener(() -> {
            long now = System.nanoTime();
            if (now - last[0] > 400_000_000L && scene.getRoot() != null) {
                last[0] = now;
                form(scene.getRoot());
            }
        });
    }

    /** Vero dove il menu dalla tastiera si apre leggendo i tasti, non con l'evento del sistema. */
    private static final boolean MENU_FROM_KEYS = menuFromKeys(System.getProperty("os.name", ""));

    /** macOS non ha i due tasti; su Linux JavaFX non manda la richiesta di menu. */
    static boolean menuFromKeys(String os) {
        String name = os.toLowerCase(java.util.Locale.ROOT);
        return name.contains("mac") || name.contains("linux");
    }

    /** Apre il menu con {@code open} a Maiusc+F10 e al tasto Menu. */
    private static void onMenuKey(Node node, java.util.function.BooleanSupplier open) {
        node.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (isContextMenuKey(e) && open.getAsBoolean()) {
                e.consume();
            }
        });
        // Se il sistema manda anche la richiesta di menu, il menu è già aperto.
        node.addEventFilter(javafx.scene.input.ContextMenuEvent.CONTEXT_MENU_REQUESTED, e -> {
            if (e.isKeyboardTrigger()) {
                e.consume();
            }
        });
    }

    /**
     * Il menu contestuale di un controllo si apre anche dalla tastiera, con
     * Maiusc+F10 e con il tasto Menu, accanto alla riga o alla cella scelta.
     * Su Windows lo fa già il sistema.
     */
    public static <T extends Control> T contextMenuKey(T control) {
        if (MENU_FROM_KEYS) {
            onMenuKey(control, () -> {
                ContextMenu menu = control.getContextMenu();
                if (menu == null) {
                    return false;
                }
                Point2D at = anchor(control);
                menu.show(control, at.getX(), at.getY());
                return true;
            });
        }
        return control;
    }

    /**
     * Come {@link #contextMenuKey(Control)}, per chi costruisce e apre il
     * menu da sé: {@code show} riceve il punto dello schermo dove aprirlo.
     * Vale su tutti i sistemi: su Windows risponde alla richiesta di menu che
     * il sistema manda dalla tastiera.
     */
    public static void contextMenuKey(Node node, java.util.function.Consumer<Point2D> show) {
        if (MENU_FROM_KEYS) {
            onMenuKey(node, () -> {
                show.accept(anchor(node));
                return true;
            });
        } else {
            node.addEventHandler(javafx.scene.input.ContextMenuEvent.CONTEXT_MENU_REQUESTED, e -> {
                if (e.isKeyboardTrigger()) {
                    show.accept(anchor(node));
                    e.consume();
                }
            });
        }
    }

    /**
     * Dove aprire un menu chiesto dalla tastiera, in coordinate dello
     * schermo: sotto la cella scelta di una tabella, di un albero o di un
     * elenco, altrimenti vicino all'angolo del nodo.
     */
    public static Point2D anchor(Node node) {
        javafx.scene.control.Cell<?> best = null;
        if (node instanceof Parent parent) {
            for (Node n : parent.lookupAll(".cell")) {
                if (n instanceof javafx.scene.control.Cell<?> cell && !cell.isEmpty() && shown(cell)
                        && (cell.isSelected() || cell.isFocused())) {
                    boolean inner = cell instanceof javafx.scene.control.TableCell<?, ?>
                            || cell instanceof javafx.scene.control.TreeTableCell<?, ?>;
                    if (best == null || inner && cell.isFocused()) {
                        best = cell;
                    }
                }
            }
        }
        Node target = best == null ? node : best;
        Bounds b = target.localToScreen(target.getBoundsInLocal());
        if (b == null) {
            return new Point2D(0, 0);
        }
        return best == null
                ? new Point2D(b.getMinX() + Math.min(b.getWidth() / 2, 60), b.getMinY() + Math.min(b.getHeight() / 2, 40))
                : new Point2D(b.getMinX() + Math.min(b.getWidth() / 2, 24), b.getMaxY());
    }

    /** Invio sul nodo esegue l'azione: l'equivalente da tastiera del doppio clic. */
    public static <T extends Node> T onEnter(T node, Runnable action) {
        node.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && !e.isShortcutDown() && !e.isAltDown() && !e.isShiftDown()) {
                action.run();
                e.consume();
            }
        });
        return node;
    }

    /** Vero per Maiusc+F10 e per il tasto Menu. */
    public static boolean isContextMenuKey(KeyEvent e) {
        return e.getCode() == KeyCode.CONTEXT_MENU
                || e.getCode() == KeyCode.F10 && e.isShiftDown() && !e.isControlDown() && !e.isAltDown()
                        && !e.isMetaDown();
    }

    /**
     * Una zona della finestra nel giro di F6.
     *
     * @param zone il nodo che contiene tutta la zona, o null se ora non c'è
     * @param focus dove mettere il fuoco entrando nella zona, o null se non c'è nulla che lo prenda
     */
    public record Region(Supplier<Node> zone, Supplier<Node> focus) {}

    /**
     * F6 porta il fuoco alla zona successiva della finestra e Maiusc+F6 alla
     * precedente, in giro. Una zona nascosta, o senza nulla che possa
     * prendere il fuoco, si salta.
     */
    public static void regionCycle(Scene scene, List<Region> regions) {
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (!FixedShortcut.NEXT_REGION.key().match(e) && !FixedShortcut.PREVIOUS_REGION.key().match(e)) {
                return;
            }
            e.consume();
            cycle(scene, regions, e.isShiftDown() ? -1 : 1);
        });
    }

    /**
     * Sposta il fuoco di una zona, avanti o indietro.
     *
     * @return il nodo che ha preso il fuoco, o null se nessuna zona può prenderlo
     */
    public static Node cycle(Scene scene, List<Region> regions, int step) {
        List<Node> zones = new ArrayList<>();
        List<Node> targets = new ArrayList<>();
        for (Region region : regions) {
            Node zone = region.zone().get();
            if (zone == null || zone.getScene() != scene || !shown(zone) || zone.isDisabled()) {
                continue;
            }
            Node target = region.focus().get();
            if (target != null && target.getScene() == scene && shown(target) && !target.isDisabled()) {
                zones.add(zone);
                targets.add(target);
            }
        }
        if (targets.isEmpty()) {
            return null;
        }
        int current = -1;
        for (Node n = scene.getFocusOwner(); n != null && current < 0; n = n.getParent()) {
            current = zones.indexOf(n);
        }
        int next = current < 0 ? (step > 0 ? 0 : targets.size() - 1) : Math.floorMod(current + step, targets.size());
        targets.get(next).requestFocus();
        return targets.get(next);
    }

    /** Il primo nodo che prende il fuoco dalla tastiera sotto {@code root}, visibile e attivo; null se manca. */
    public static Node firstFocusable(Node root) {
        if (root == null || !root.isVisible() || root.isDisabled()) {
            return null;
        }
        if (root.isFocusTraversable()) {
            return root;
        }
        if (root instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                Node found = firstFocusable(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Dove mettere il fuoco entrando in un pannello: il suo albero, la sua
     * tabella o il suo elenco se ne ha uno, altrimenti il primo controllo.
     */
    public static Node mainFocusable(Node root) {
        if (root == null) {
            return null;
        }
        for (String selector : List.of(".tree-view", ".table-view", ".tree-table-view", ".list-view")) {
            for (Node n : root.lookupAll(selector)) {
                if (n.isFocusTraversable() && shown(n) && !n.isDisabled()) {
                    return n;
                }
            }
        }
        return firstFocusable(root);
    }

    /**
     * Dà a ogni menu della barra una lettera da premere con Alt: la prima
     * lettera del nome che nessun menu precedente usa.
     */
    public static void mnemonics(List<javafx.scene.control.Menu> menus) {
        java.util.Set<Character> used = new java.util.HashSet<>();
        for (javafx.scene.control.Menu menu : menus) {
            String text = menu.getText();
            if (text == null || text.contains("_")) {
                continue;
            }
            for (int i = 0; i < text.length(); i++) {
                char c = Character.toLowerCase(text.charAt(i));
                if (Character.isLetter(c) && c < 128 && used.add(c)) {
                    menu.setText(text.substring(0, i) + "_" + text.substring(i));
                    break;
                }
            }
        }
    }

    /** Il testo di un menu senza il segno della lettera da premere con Alt. */
    public static String plain(String menuText) {
        return menuText == null ? "" : menuText.replaceFirst("_([^_])", "$1");
    }

    /** Vero se il nodo e tutti i suoi antenati sono visibili. */
    public static boolean shown(Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (!n.isVisible()) {
                return false;
            }
        }
        return node.getScene() != null;
    }
}
