package deer.client.app.navigator;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import javafx.scene.control.TreeItem;

/**
 * Che cosa era aperto e scelto sotto un nodo del navigator, prima che i suoi
 * figli si rileggano. Le voci si riconoscono per tipo, nome, catalogo,
 * schema e tabella. Per i trigger della cartella dello schema il dettaglio
 * indica la tabella di appartenenza. Guarda solo dentro i nodi aperti.
 */
final class OpenNodes {
    private record Key(MetaKind kind, String name, String catalog, String schema, String table, MetaKind folderOf) {}

    private final Map<Key, OpenNodes> open = new HashMap<>();
    /** I nodi scelti, con i loro dettagli: distinguono le funzioni con lo stesso nome. */
    private final Map<Key, Set<String>> selected = new HashMap<>();

    private OpenNodes() {}

    /**
     * @param selected le voci scelte nell'albero
     * @param pending ciò che si deve ancora riaprire sotto una voce che si sta rileggendo, o {@code null}
     */
    static OpenNodes of(TreeItem<NavValue> item, Set<TreeItem<NavValue>> selected,
            Function<TreeItem<NavValue>, OpenNodes> pending) {
        OpenNodes waiting = pending.apply(item);
        if (waiting != null) {
            return waiting;
        }
        OpenNodes out = new OpenNodes();
        for (TreeItem<NavValue> child : item.getChildren()) {
            boolean chosen = selected.contains(child);
            if ((chosen || child.isExpanded()) && child.getValue() instanceof NavValue.Meta m) {
                Key key = key(m.node());
                if (chosen) {
                    out.selected.computeIfAbsent(key, k -> new HashSet<>()).add(m.node().detail());
                }
                if (child.isExpanded()) {
                    out.open.put(key, of(child, selected, pending));
                }
            }
        }
        return out;
    }

    /** Vero se sotto il nodo c'era qualcosa di scelto. */
    boolean hasSelection() {
        return !selected.isEmpty() || open.values().stream().anyMatch(OpenNodes::hasSelection);
    }

    /** L'utente ha scelto altro: qui sotto resta solo che cosa riaprire. */
    void forgetSelection() {
        selected.clear();
        open.values().forEach(OpenNodes::forgetSelection);
    }

    /** Le voci nuove che erano aperte, nell'ordine dell'albero, con ciò che era aperto sotto di loro. */
    Map<TreeItem<NavValue>, OpenNodes> openIn(List<TreeItem<NavValue>> children) {
        Map<TreeItem<NavValue>, OpenNodes> out = new LinkedHashMap<>();
        if (!open.isEmpty()) {
            for (TreeItem<NavValue> child : children) {
                OpenNodes below = child.getValue() instanceof NavValue.Meta m ? open.get(key(m.node())) : null;
                if (below != null) {
                    out.put(child, below);
                }
            }
        }
        return out;
    }

    /**
     * Le voci nuove che erano scelte. Con più voci dello stesso nome valgono
     * quelle con lo stesso dettaglio.
     */
    List<TreeItem<NavValue>> selectedIn(List<TreeItem<NavValue>> children) {
        if (selected.isEmpty()) {
            return List.of();
        }
        Map<Key, List<TreeItem<NavValue>>> found = new LinkedHashMap<>();
        for (TreeItem<NavValue> child : children) {
            if (child.getValue() instanceof NavValue.Meta m) {
                Key key = key(m.node());
                if (selected.containsKey(key)) {
                    found.computeIfAbsent(key, k -> new ArrayList<>(1)).add(child);
                }
            }
        }
        List<TreeItem<NavValue>> out = new ArrayList<>();
        found.forEach((key, items) -> {
            if (items.size() > 1) {
                items.removeIf(i -> !selected.get(key).contains(((NavValue.Meta) i.getValue()).node().detail()));
            }
            out.addAll(items);
        });
        return out;
    }

    private static Key key(MetaNode n) {
        String table = n.table() != null ? n.table() : n.triggerTable();
        return new Key(n.kind(), n.name(), n.catalog(), n.schema(), table, n.folderOf());
    }
}
