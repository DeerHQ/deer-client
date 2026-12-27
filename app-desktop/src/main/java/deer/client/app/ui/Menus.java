package deer.client.app.ui;

import java.util.List;
import java.util.function.Predicate;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;

/** Ritocchi ai menu composti a pezzi. */
public final class Menus {
    private Menus() {}

    /**
     * Toglie i separatori in testa, in coda e di fila, anche nei sottomenu: chi
     * compone un menu può aggiungerli senza sapere quali voci ci saranno.
     */
    public static void tidySeparators(List<MenuItem> items) {
        for (MenuItem item : items) {
            if (item instanceof Menu menu) {
                tidySeparators(menu.getItems());
            }
        }
        tidy(items, SeparatorMenuItem.class::isInstance);
    }

    static <T> void tidy(List<T> items, Predicate<? super T> separator) {
        for (int i = items.size() - 1; i >= 0; i--) {
            if (separator.test(items.get(i)) && (i == items.size() - 1 || separator.test(items.get(i + 1)))) {
                items.remove(i);
            }
        }
        if (!items.isEmpty() && separator.test(items.getFirst())) {
            items.removeFirst();
        }
    }
}
