package deer.client.analysis.anonymize;

import deer.client.analysis.keys.VirtualKey;
import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.ForeignKeyDef;
import deer.client.db.ReferenceDef;
import deer.client.db.TableInfo;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Le tabelle che il sottoinsieme tocca e le chiavi esterne tra loro, lette
 * dal catalogo prima di leggere le righe. Dalla tabella di partenza si
 * seguono le chiavi esterne verso le tabelle puntate (sempre: senza le righe
 * puntate la copia non sarebbe coerente) e, se lo chiede {@link SubsetSpec},
 * verso le tabelle figlie fino alla profondità data; anche le tabelle figlie
 * portano con sé le loro tabelle puntate.
 */
public final class SubsetPlan {
    /** Profondità di una tabella raggiunta solo come tabella puntata. */
    public static final int PARENT_ONLY = -1;

    /**
     * Una chiave esterna tra due tabelle del sottoinsieme.
     *
     * @param child la tabella che punta
     * @param parent la tabella puntata
     * @param key la chiave, con le colonne di {@code child} e le colonne puntate di {@code parent}
     */
    public record Edge(TableId child, TableId parent, ForeignKeyDef key) {
        /** Vero se è una chiave virtuale, dichiarata solo nel client. */
        public boolean virtual() {
            return VirtualKey.isVirtual(key.name());
        }
    }

    private final SubsetSpec spec;
    private final Map<TableId, TableInfo> tables;
    private final Map<TableId, Integer> depth;
    private final List<Edge> edges;

    private SubsetPlan(SubsetSpec spec, Map<TableId, TableInfo> tables, Map<TableId, Integer> depth,
            List<Edge> edges) {
        this.spec = spec;
        this.tables = Collections.unmodifiableMap(tables);
        this.depth = Map.copyOf(depth);
        this.edges = List.copyOf(edges);
    }

    /**
     * Legge dal catalogo le tabelle e le chiavi che servono.
     *
     * @param keys il catalogo, con le chiavi virtuali
     * @param spec che cosa prendere
     */
    public static SubsetPlan build(KeySource keys, SubsetSpec spec) throws DatabaseException {
        Map<TableId, TableInfo> tables = new LinkedHashMap<>();
        Map<TableId, Integer> depth = new HashMap<>();
        Deque<TableId> queue = new ArrayDeque<>();
        depth.put(spec.start(), 0);
        queue.add(spec.start());
        while (!queue.isEmpty()) {
            TableId t = queue.poll();
            TableInfo info = tables.get(t);
            if (info == null) {
                info = keys.table(t);
                if (info.columns().isEmpty()) {
                    throw new ExplainedDatabaseException(
                            Explanation.of(AnonymizeProblem.NO_READABLE_COLUMNS, t.qualifiedName()));
                }
                tables.put(t, info);
            }
            int d = depth.get(t);
            for (ForeignKeyDef fk : info.foreignKeys()) {
                TableId parent = parentOf(t, fk);
                if (!depth.containsKey(parent)) {
                    depth.put(parent, PARENT_ONLY);
                    queue.add(parent);
                }
            }
            if (spec.children() && d >= 0 && d < spec.childDepth()) {
                for (ReferenceDef ref : keys.references(t)) {
                    TableId child = TableId.of(t.node().otherTable(ref.schema(), ref.table()));
                    Integer known = depth.get(child);
                    if (known == null || known == PARENT_ONLY || known > d + 1) {
                        depth.put(child, d + 1);
                        queue.add(child);
                    }
                }
            }
        }
        List<Edge> edges = new ArrayList<>();
        Set<Edge> seen = new LinkedHashSet<>();
        for (var e : tables.entrySet()) {
            for (ForeignKeyDef fk : e.getValue().foreignKeys()) {
                TableId parent = parentOf(e.getKey(), fk);
                if (tables.containsKey(parent) && !fk.columns().isEmpty()
                        && fk.columns().size() == fk.refColumns().size()) {
                    Edge edge = new Edge(e.getKey(), parent, fk);
                    if (seen.add(edge)) {
                        edges.add(edge);
                    }
                }
            }
        }
        return new SubsetPlan(spec, tables, depth, edges);
    }

    /** La tabella puntata da una chiave esterna di {@code child}. */
    static TableId parentOf(TableId child, ForeignKeyDef fk) {
        return TableId.of(fk.target(child.node()));
    }

    public SubsetSpec spec() {
        return spec;
    }

    /** Le tabelle, nell'ordine in cui sono state trovate. */
    public Map<TableId, TableInfo> tables() {
        return tables;
    }

    /** La profondità di figlia di una tabella: 0 la partenza, {@link #PARENT_ONLY} se solo puntata. */
    public int depth(TableId t) {
        return depth.getOrDefault(t, PARENT_ONLY);
    }

    public List<Edge> edges() {
        return edges;
    }

    /** Le chiavi esterne che partono dalla tabella. */
    public List<Edge> parentsOf(TableId t) {
        return edges.stream().filter(e -> e.child().equals(t)).toList();
    }

    /** Le chiavi esterne che puntano alla tabella. */
    public List<Edge> childrenOf(TableId t) {
        return edges.stream().filter(e -> e.parent().equals(t)).toList();
    }

    /**
     * Le tabelle con le tabelle puntate prima di quelle che le puntano, così
     * una destinazione con i vincoli accetta le righe. Le tabelle di un
     * ciclo, che un ordine così non ha, vengono in fondo.
     */
    public List<TableId> insertOrder() {
        Map<TableId, Set<TableId>> needs = new LinkedHashMap<>();
        for (TableId t : tables.keySet()) {
            needs.put(t, new LinkedHashSet<>());
        }
        for (Edge e : edges) {
            if (!e.child().equals(e.parent())) {
                needs.get(e.child()).add(e.parent());
            }
        }
        List<TableId> out = new ArrayList<>();
        boolean progress = true;
        while (progress && out.size() < tables.size()) {
            progress = false;
            for (var e : needs.entrySet()) {
                if (!out.contains(e.getKey()) && out.containsAll(e.getValue())) {
                    out.add(e.getKey());
                    progress = true;
                }
            }
        }
        for (TableId t : tables.keySet()) {
            if (!out.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }
}
