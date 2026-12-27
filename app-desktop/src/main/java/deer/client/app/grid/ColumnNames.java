package deer.client.app.grid;

import deer.client.db.ColumnInfo;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Le colonne di un risultato quando due hanno lo stesso nome, come in un
 * {@code JOIN} che legge due {@code id}: una colonna si indica con la sua
 * posizione, il nome serve solo a mostrarla.
 */
final class ColumnNames {
    private ColumnNames() {}

    /** I nomi da mostrare: il secondo {@code id} è {@code id (2)}. */
    static List<String> shown(List<ColumnInfo> columns) {
        Map<String, Integer> seen = new HashMap<>();
        List<String> out = new ArrayList<>(columns.size());
        for (ColumnInfo c : columns) {
            int n = seen.merge(c.label(), 1, Integer::sum);
            out.add(n == 1 ? c.label() : c.label() + " (" + n + ")");
        }
        return out;
    }

    /**
     * Le posizioni in {@code after} delle colonne scelte in {@code before}: la
     * seconda {@code id} resta la seconda {@code id}. Chi non c'è più si
     * toglie; l'ordine della scelta resta.
     */
    static Set<Integer> follow(Collection<Integer> chosen, List<ColumnInfo> before, List<ColumnInfo> after) {
        List<String> old = shown(before);
        List<String> now = shown(after);
        Set<Integer> out = new LinkedHashSet<>();
        for (int i : chosen) {
            int at = now.indexOf(old.get(i));
            if (at >= 0) {
                out.add(at);
            }
        }
        return out;
    }
}
