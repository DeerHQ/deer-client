package deer.client.app.shell;

import deer.client.app.ui.A11y;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.input.KeyCombination;

/**
 * Le scorciatoie da tastiera raccolte dai menu: ogni voce con un
 * acceleratore, con il percorso del menu che la contiene. Servono alla
 * finestra delle scorciatoie e ai test che cercano doppioni.
 */
public final class ShortcutList {
    private ShortcutList() {}

    /**
     * Una scorciatoia.
     *
     * @param menu il percorso del menu, per esempio «File › File recenti»
     * @param command il testo della voce
     * @param key la combinazione di tasti, o {@code null} se il comando non ne ha una
     */
    public record Entry(String menu, String command, KeyCombination key) {}

    /** Le voci con acceleratore di questi menu e dei loro sottomenu, nell'ordine dei menu. */
    public static List<Entry> collect(List<Menu> menus) {
        List<Entry> out = new ArrayList<>();
        for (Menu m : menus) {
            walk(m, A11y.plain(m.getText()), out);
        }
        return out;
    }

    private static void walk(Menu menu, String path, List<Entry> out) {
        for (MenuItem item : menu.getItems()) {
            if (item instanceof Menu sub) {
                walk(sub, path + " › " + sub.getText(), out);
            } else if (item.getAccelerator() != null) {
                out.add(new Entry(path, item.getText(), item.getAccelerator()));
            }
        }
    }

    /**
     * Le combinazioni usate da più di una voce, con le voci che le usano.
     * Due voci con lo stesso testo e la stessa combinazione non sono un doppione.
     */
    public static Map<KeyCombination, List<Entry>> duplicates(List<Entry> entries) {
        Map<KeyCombination, List<Entry>> byKey = new LinkedHashMap<>();
        for (Entry e : entries) {
            byKey.computeIfAbsent(e.key(), k -> new ArrayList<>()).add(e);
        }
        Map<KeyCombination, List<Entry>> out = new LinkedHashMap<>();
        byKey.forEach((k, list) -> {
            if (list.stream().map(Entry::command).distinct().count() > 1) {
                out.put(k, list);
            }
        });
        return out;
    }

    /**
     * Vero se la voce corrisponde alla ricerca: ogni parola deve comparire
     * nel menu, nel comando o nel testo della combinazione.
     *
     * @param display come si scrive la combinazione (di solito {@code KeyText.of})
     */
    public static boolean matches(Entry e, String query, Function<KeyCombination, String> display) {
        if (query == null || query.isBlank()) {
            return true;
        }
        // Un comando senza tasto si trova per nome e menu.
        String key = e.key() == null ? "" : display.apply(e.key()) + " " + e.key().getName();
        String hay = (e.menu() + " " + e.command() + " " + key).toLowerCase(Locale.ROOT);
        for (String word : query.toLowerCase(Locale.ROOT).strip().split("\\s+")) {
            if (!hay.contains(word)) {
                return false;
            }
        }
        return true;
    }
}
