package deer.client.app.shell;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.scene.input.KeyCombination;

/** Schemi di tasti pronti per chi arriva da un altro client, con ritorno ai tasti di prima. */
final class KeySchemes {
    enum Scheme {
        ORACLE(Map.of("menu.runScript", "F5", "menu.refreshData", "Shortcut+F5", "editor.explain", "F10",
                "editor.format", "Ctrl+F7", "menu.history", "F8")),
        TSQL(Map.of("menu.run", "F5", "menu.refreshData", "Shortcut+F5", "editor.explain", "Shortcut+L",
                "sqleditor.goToLine", "Shortcut+G", "editor.explainAnalyze", "Shortcut+M",
                "sqleditor.toggleResults", "Shortcut+R", "menu.newScript", "Shortcut+N"));

        private final Map<String, String> keys;

        Scheme(Map<String, String> keys) {
            this.keys = keys;
        }
    }

    /** I tasti nuovi e i comandi che perderebbero il loro, da mostrare prima di applicare. */
    record Plan(Map<String, KeyCombination> changes, List<Keymap.Conflict> conflicts) {}

    /** Le scelte di prima dello schema, finché l'app resta aperta. */
    private static Map<String, String> previous;

    private KeySchemes() {}

    static Plan plan(Scheme scheme) {
        Map<String, KeyCombination> changes = new LinkedHashMap<>();
        scheme.keys.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .filter(e -> Keymap.command(e.getKey()) != null)
                .forEach(e -> changes.put(e.getKey(), KeyCombination.keyCombination(e.getValue())));
        List<Keymap.Conflict> conflicts = changes.entrySet().stream()
                .flatMap(e -> Keymap.conflicts(e.getKey(), e.getValue()).stream())
                .filter(c -> !changes.containsKey(c.id())).distinct().toList();
        return new Plan(changes, conflicts);
    }

    static void apply(Plan plan) {
        if (previous == null) {
            previous = Map.copyOf(Keymap.overrides());
        }
        Map<String, String> next = new LinkedHashMap<>(Keymap.overrides());
        plan.conflicts().forEach(c -> next.put(c.id(), ""));
        plan.changes().forEach((id, key) -> next.put(id, key.getName()));
        Keymap.load(next);
    }

    static boolean canRestore() {
        return previous != null;
    }

    static void restore() {
        if (previous != null) {
            Keymap.load(previous);
            previous = null;
        }
    }
}
