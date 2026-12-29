package deer.client.app.ui;

import java.util.List;
import javafx.collections.ListChangeListener;
import javafx.scene.Node;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.ListView;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyEvent;
import javafx.stage.Window;

/**
 * Con un menu contestuale aperto su un albero, una tabella o un elenco, Inizio, Fine, Pag su e Pag giù non
 * arrivano a ciò che c'è dietro. JavaFX passa al controllo i tasti che il menu non usa: la selezione
 * cambiava, e il menu restava quello della riga di prima.
 */
public final class MenuKeys {
    /** Nelle proprietà di un menu: il menu è già seguito. */
    private static final Object WATCHED = new Object();
    private static boolean installed;

    private MenuKeys() {}

    /** Da qui in poi vale per ogni menu. Va chiamato sul thread dell'interfaccia; la seconda volta non fa niente. */
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
        List.copyOf(Window.getWindows()).forEach(MenuKeys::watch);
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) {
                change.getAddedSubList().forEach(MenuKeys::watch);
            }
        });
    }

    private static void watch(Window window) {
        if (!(window instanceof ContextMenu menu) || menu.getProperties().putIfAbsent(WATCHED, Boolean.TRUE) != null) {
            return;
        }
        // Per ultimo, dopo le voci: un campo di testo dentro il menu tiene i suoi tasti.
        menu.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            boolean moves = switch (e.getCode()) {
                case HOME, END, PAGE_UP, PAGE_DOWN -> true;
                default -> false;
            };
            if (moves && overRows(menu.getOwnerNode())) {
                e.consume();
            }
        });
    }

    private static boolean overRows(Node owner) {
        for (Node n = owner; n != null; n = n.getParent()) {
            if (n instanceof TreeView || n instanceof TableView || n instanceof ListView || n instanceof TreeTableView) {
                return true;
            }
        }
        return false;
    }
}
