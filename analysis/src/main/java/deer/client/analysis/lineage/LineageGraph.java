package deer.client.analysis.lineage;

import deer.client.sql.ColumnLineage.Use;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Il grafo del lineage di uno schema: le colonne e gli archi «questa
 * alimenta quella», ognuno con l'oggetto o lo script che lo dice. Da una
 * colonna si risale alle origini ({@link #upstream}) o si scende agli usi
 * ({@link #downstream}). Immutabile.
 */
public final class LineageGraph {
    /** Un grafo senza archi. */
    public static final LineageGraph EMPTY = new LineageGraph(List.of(), List.of(), 0);

    /**
     * Un arco.
     *
     * @param from la colonna d'origine
     * @param to la colonna alimentata, o l'oggetto intero
     * @param use se dà il valore o decide le righe
     * @param via la vista, la procedura o lo script in cui è scritto
     * @param viaType il tipo di {@code via}: {@code VIEW}, {@code PROCEDURE}…, o {@code SQL} per uno script
     * @param line la riga nel testo di {@code via}, da 1
     */
    public record Link(ColumnKey from, ColumnKey to, Use use, String via, String viaType, int line) {}

    /**
     * Una colonna raggiunta partendo da un'altra.
     *
     * @param column la colonna, o l'oggetto intero
     * @param depth a quanti archi dalla partenza, da 1
     * @param filter vero se ci si arriva solo come condizione: decide le righe, non dà il valore
     */
    public record Step(ColumnKey column, int depth, boolean filter) {}

    /**
     * Ciò che sta a monte o a valle di una colonna.
     *
     * @param root la colonna di partenza
     * @param up vero a monte (le origini), falso a valle (gli usi)
     * @param steps le colonne raggiunte, dalle più vicine
     * @param links gli archi percorsi
     */
    public record Trace(ColumnKey root, boolean up, List<Step> steps, List<Link> links) {
        /** Copia le liste. */
        public Trace {
            steps = List.copyOf(steps);
            links = List.copyOf(links);
        }

        /**
         * Le colonne da cui non si va oltre: a monte le origini vere, a valle gli ultimi usi.
         *
         * @return le colonne raggiunte per valore che non hanno altri archi nella stessa direzione
         */
        public List<ColumnKey> ends() {
            Set<ColumnKey> inner = new LinkedHashSet<>();
            for (Link l : links) {
                if (l.use() == Use.VALUE) {
                    inner.add(up ? l.to() : l.from());
                }
            }
            return steps.stream().filter(s -> !s.filter()).map(Step::column).filter(c -> !inner.contains(c)).toList();
        }

        /**
         * L'arco con cui si arriva a una colonna raggiunta.
         *
         * @return il primo arco che la tocca dal lato della partenza, se c'è
         */
        public java.util.Optional<Link> linkTo(ColumnKey column) {
            return links.stream().filter(l -> (up ? l.from() : l.to()).equals(column)).findFirst();
        }
    }

    private final List<Link> links;
    private final Map<ColumnKey, List<Link>> incoming = new LinkedHashMap<>();
    private final Map<ColumnKey, List<Link>> outgoing = new LinkedHashMap<>();
    private final List<ColumnKey> columns;
    private final int unreadable;

    /**
     * Costruisce il grafo.
     *
     * @param links gli archi
     * @param known le colonne del catalogo, anche senza archi, per la scelta
     * @param unreadable quanti testi non si sono letti senza errori di sintassi
     */
    public LineageGraph(List<Link> links, List<ColumnKey> known, int unreadable) {
        this.links = List.copyOf(links);
        this.unreadable = unreadable;
        Set<ColumnKey> all = new LinkedHashSet<>(known);
        for (Link l : this.links) {
            incoming.computeIfAbsent(l.to(), k -> new ArrayList<>()).add(l);
            outgoing.computeIfAbsent(l.from(), k -> new ArrayList<>()).add(l);
            all.add(l.from());
            all.add(l.to());
        }
        this.columns = all.stream().filter(c -> !c.wholeObject())
                .sorted(Comparator.comparing(ColumnKey::label, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    /**
     * Tutti gli archi.
     *
     * @return gli archi, nell'ordine in cui sono stati letti
     */
    public List<Link> links() {
        return links;
    }

    /**
     * Le colonne che si possono scegliere: quelle del catalogo e quelle nominate da un arco.
     *
     * @return le colonne in ordine di nome, senza gli oggetti interi
     */
    public List<ColumnKey> columns() {
        return columns;
    }

    /**
     * I testi letti con errori di sintassi: lì il lineage può essere incompleto.
     *
     * @return quanti
     */
    public int unreadable() {
        return unreadable;
    }

    /**
     * Cerca una colonna senza badare alle maiuscole; lo schema vuoto vale per quello in cui si lavora.
     *
     * @return la colonna come il grafo la scrive, se la conosce
     */
    public Optional<ColumnKey> find(String schema, String object, String column) {
        ColumnKey wanted = new ColumnKey(schema, object, column);
        Optional<ColumnKey> exact = columns.stream().filter(wanted::equals).findFirst();
        if (exact.isPresent() || wanted.schema().isEmpty()) {
            return exact;
        }
        ColumnKey local = new ColumnKey("", object, column);
        return columns.stream().filter(local::equals).findFirst();
    }

    /**
     * Da dove viene la colonna: le colonne che le danno il valore, fino alle
     * tabelle, e per ogni oggetto attraversato le colonne che ne decidono le righe.
     */
    public Trace upstream(ColumnKey column) {
        return trace(column, true);
    }

    /**
     * Che cosa usa la colonna: le colonne a cui dà il valore, fin dove
     * arriva, e gli oggetti e gli script che la leggono o la usano come condizione.
     */
    public Trace downstream(ColumnKey column) {
        return trace(column, false);
    }

    private Trace trace(ColumnKey root, boolean up) {
        Map<ColumnKey, Step> steps = new LinkedHashMap<>();
        Set<Link> used = new LinkedHashSet<>();
        Deque<Step> queue = new ArrayDeque<>();
        queue.add(new Step(root, 0, false));
        Set<ColumnKey> expanded = new LinkedHashSet<>();
        while (!queue.isEmpty()) {
            Step at = queue.poll();
            if (!expanded.add(at.column())) {
                continue;
            }
            List<Link> next = new ArrayList<>((up ? incoming : outgoing).getOrDefault(at.column(), List.of()));
            if (up && !at.column().wholeObject()) {
                // Le condizioni dell'oggetto valgono per ogni sua colonna.
                ColumnKey whole = new ColumnKey(at.column().schema(), at.column().object(), "");
                next.addAll(incoming.getOrDefault(whole, List.of()));
            }
            for (Link l : next) {
                ColumnKey other = up ? l.from() : l.to();
                if (other.equals(root)) {
                    continue;
                }
                used.add(l);
                boolean filter = l.use() == Use.FILTER;
                Step old = steps.get(other);
                if (old == null || old.filter() && !filter) {
                    Step step = new Step(other, old == null ? at.depth() + 1 : old.depth(), filter);
                    steps.put(other, step);
                    // Una condizione si mostra e basta: da lì non si prosegue.
                    if (!filter && !other.wholeObject()) {
                        queue.add(step);
                    }
                }
            }
        }
        List<Step> ordered = steps.values().stream().sorted(Comparator.comparingInt(Step::depth)
                .thenComparing(s -> s.column().label(), String.CASE_INSENSITIVE_ORDER)).toList();
        return new Trace(root, up, ordered, List.copyOf(used));
    }
}
