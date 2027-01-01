package deer.client.db;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Le tabelle nell'ordine delle chiavi esterne: i padri prima dei figli. Le tabelle che si riferiscono in cerchio
 * restano nell'ordine dato, e sono elencate in {@code cycles}.
 *
 * @param order tutte le tabelle, ciascuna una volta
 * @param cycles le tabelle dei cerchi, e quelle che dipendono solo da loro
 * @param selfReferences le tabelle con una chiave esterna verso se stesse
 */
public record TableOrder(List<TableInfo> order, List<TableInfo> cycles, List<TableInfo> selfReferences) {

    /** Ordina le tabelle; i riferimenti a tabelle che non sono nell'elenco non contano. */
    public static TableOrder of(List<TableInfo> tables) {
        List<Set<Integer>> parents = new ArrayList<>();
        List<TableInfo> self = new ArrayList<>();
        for (int i = 0; i < tables.size(); i++) {
            Set<Integer> mine = new LinkedHashSet<>();
            for (ForeignKeyDef fk : tables.get(i).foreignKeys()) {
                int p = parent(tables, fk);
                if (p == i) {
                    self.add(tables.get(i));
                } else if (p >= 0) {
                    mine.add(p);
                }
            }
            parents.add(mine);
        }
        List<Integer> done = new ArrayList<>();
        boolean more = true;
        while (more) {
            more = false;
            for (int i = 0; i < tables.size(); i++) {
                if (!done.contains(i) && done.containsAll(parents.get(i))) {
                    done.add(i);
                    more = true;
                }
            }
        }
        List<TableInfo> order = new ArrayList<>(done.stream().map(tables::get).toList());
        List<TableInfo> cycles = new ArrayList<>();
        for (int i = 0; i < tables.size(); i++) {
            if (!done.contains(i)) {
                cycles.add(tables.get(i));
            }
        }
        order.addAll(cycles);
        return new TableOrder(List.copyOf(order), List.copyOf(cycles), self.stream().distinct().toList());
    }

    /** La posizione della tabella puntata dalla chiave, o -1: con lo stesso nome conta anche lo schema. */
    public static int parent(List<TableInfo> tables, ForeignKeyDef fk) {
        String wanted = fk.refTable().toLowerCase(Locale.ROOT);
        int found = -1;
        for (int i = 0; i < tables.size(); i++) {
            var node = tables.get(i).table();
            if (node.name().toLowerCase(Locale.ROOT).equals(wanted)) {
                if (fk.refSchema() != null && fk.refSchema().equalsIgnoreCase(node.schema())) {
                    return i;
                }
                found = i;
            }
        }
        return found;
    }
}
