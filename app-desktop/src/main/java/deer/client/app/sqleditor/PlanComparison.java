package deer.client.app.sqleditor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Due piani di esecuzione affiancati, nodo per nodo: il piano fissato e
 * quello nuovo. I figli di ogni nodo si appaiano per operazione e, ciò che
 * resta, per posizione; per ogni coppia si calcola la differenza di costo.
 * Le righe sull'intero piano, come {@code Execution Time}, stanno in fondo e
 * si appaiano per nome: cambiano a ogni esecuzione e non sono operazioni.
 */
public final class PlanComparison {
    private static final Pattern NUMBER = Pattern.compile(
            "([0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)(?:([KMG])\\b)?");
    private static final Pattern CPU_PERCENT = Pattern.compile("(?<=[0-9KMG])\\s*\\(\\s*[0-9]+\\s*\\)\\s*$");

    private PlanComparison() {}

    /** Che cosa è cambiato in un nodo. */
    public enum Change {
        /** Stessa operazione, stesso costo (o costo non confrontabile). */
        SAME,
        /** Il costo è salito. */
        HIGHER,
        /** Il costo è sceso. */
        LOWER,
        /** L'operazione è diversa. */
        DIFFERENT,
        /** Il nodo c'è solo nel piano nuovo. */
        ADDED,
        /** Il nodo c'era solo nel piano fissato. */
        REMOVED
    }

    /**
     * Una riga del confronto.
     *
     * @param depth la profondità nell'albero, da 0
     * @param left il nodo del piano fissato, o {@code null}
     * @param right il nodo del piano nuovo, o {@code null}
     * @param delta il costo nuovo meno quello fissato, vuoto se uno dei due non ha un costo
     * @param change che cosa è cambiato
     */
    public record Row(int depth, PlanTree.Node left, PlanTree.Node right, Optional<Double> delta, Change change) {}

    /**
     * Il costo di un nodo come numero: l'ultimo numero del testo, che per
     * {@code 0.00..35.50} è il costo totale. La percentuale di CPU tra parentesi
     * che segue il costo, come in {@code 12K  (1)}, non conta; {@code K}, {@code M}
     * e {@code G} dopo il numero valgono mille, un milione e un miliardo.
     *
     * @param cost il costo come lo mostra il piano
     * @return il numero, vuoto se non c'è
     */
    public static Optional<Double> cost(String cost) {
        if (cost == null || cost.isBlank()) {
            return Optional.empty();
        }
        Matcher m = NUMBER.matcher(CPU_PERCENT.matcher(cost).replaceFirst(""));
        String last = null;
        String unit = null;
        while (m.find()) {
            last = m.group(1);
            unit = m.group(2);
        }
        try {
            return last == null ? Optional.empty() : Optional.of(Double.parseDouble(last) * (unit == null ? 1
                    : switch (unit) {
                        case "K" -> 1e3;
                        case "M" -> 1e6;
                        default -> 1e9;
                    }));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /**
     * Confronta due piani.
     *
     * @param pinned le radici del piano fissato
     * @param current le radici del piano nuovo
     * @return le righe, in ordine d'albero: prima i percorsi del piano fissato, poi quelli nuovi
     */
    public static List<Row> compare(List<PlanTree.Node> pinned, List<PlanTree.Node> current) {
        List<Row> rows = new ArrayList<>();
        align(operations(pinned), operations(current), 0, rows);
        Map<String, PlanTree.Node> after = notes(current);
        notes(pinned).forEach((label, n) -> rows.add(new Row(0, n, after.remove(label), Optional.empty(),
                Change.SAME)));
        after.values().forEach(n -> rows.add(new Row(0, null, n, Optional.empty(), Change.SAME)));
        return rows;
    }

    /** Le radici che sono operazioni: tutte, se il piano non ha costi. */
    private static List<PlanTree.Node> operations(List<PlanTree.Node> roots) {
        return roots.stream().filter(n -> !note(n, roots)).toList();
    }

    /** Le righe sull'intero piano, per nome: ciò che sta prima dei due punti. */
    private static Map<String, PlanTree.Node> notes(List<PlanTree.Node> roots) {
        Map<String, PlanTree.Node> out = new LinkedHashMap<>();
        for (PlanTree.Node n : roots) {
            if (note(n, roots)) {
                out.putIfAbsent(n.operation().substring(0, n.operation().indexOf(':')), n);
            }
        }
        return out;
    }

    /** Vero per una radice «nome: valore» senza costo né figli, in un piano le cui operazioni hanno un costo. */
    private static boolean note(PlanTree.Node n, List<PlanTree.Node> roots) {
        return n.cost().isEmpty() && n.actualRows().isEmpty() && n.children().isEmpty()
                && n.operation().indexOf(':') > 0 && roots.stream().anyMatch(r -> !r.cost().isEmpty());
    }

    private static Row row(int depth, PlanTree.Node l, PlanTree.Node r) {
        if (l == null) {
            return new Row(depth, null, r, Optional.empty(), Change.ADDED);
        }
        if (r == null) {
            return new Row(depth, l, null, Optional.empty(), Change.REMOVED);
        }
        Optional<Double> a = cost(l.cost());
        Optional<Double> b = cost(r.cost());
        Optional<Double> delta = a.isPresent() && b.isPresent() ? Optional.of(b.get() - a.get()) : Optional.empty();
        if (!name(l).equals(name(r))) {
            return new Row(depth, l, r, delta, Change.DIFFERENT);
        }
        if (delta.isEmpty() || Math.abs(delta.get()) < 1e-9) {
            return new Row(depth, l, r, delta, Change.SAME);
        }
        return new Row(depth, l, r, delta, delta.get() > 0 ? Change.HIGHER : Change.LOWER);
    }

    /** Il tipo dell'operazione, senza i dettagli che cambiano a ogni esecuzione. */
    private static String name(PlanTree.Node n) {
        String op = n.operation().strip();
        int paren = op.indexOf('(');
        return (paren > 0 ? op.substring(0, paren) : op).strip();
    }

    /**
     * Appaia i figli di due nodi: prima le operazioni con lo stesso nome, nello stesso ordine (la più lunga
     * sequenza comune), poi per posizione ciò che resta fra una coppia e l'altra. Così un passo aggiunto non
     * fa risultare diversi tutti quelli che lo seguono.
     */
    private static void align(List<PlanTree.Node> a, List<PlanTree.Node> b, int depth, List<Row> out) {
        int[][] common = new int[a.size() + 1][b.size() + 1];
        for (int i = a.size() - 1; i >= 0; i--) {
            for (int j = b.size() - 1; j >= 0; j--) {
                common[i][j] = name(a.get(i)).equals(name(b.get(j))) ? common[i + 1][j + 1] + 1
                        : Math.max(common[i + 1][j], common[i][j + 1]);
            }
        }
        int fromA = 0;
        int fromB = 0;
        int i = 0;
        int j = 0;
        while (i < a.size() && j < b.size()) {
            if (name(a.get(i)).equals(name(b.get(j)))) {
                gap(a.subList(fromA, i), b.subList(fromB, j), depth, out);
                pair(a.get(i), b.get(j), depth, out);
                fromA = ++i;
                fromB = ++j;
            } else if (common[i + 1][j] >= common[i][j + 1]) {
                i++;
            } else {
                j++;
            }
        }
        gap(a.subList(fromA, a.size()), b.subList(fromB, b.size()), depth, out);
    }

    private static void gap(List<PlanTree.Node> a, List<PlanTree.Node> b, int depth, List<Row> out) {
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
            pair(i < a.size() ? a.get(i) : null, i < b.size() ? b.get(i) : null, depth, out);
        }
    }

    private static void pair(PlanTree.Node l, PlanTree.Node r, int depth, List<Row> out) {
        out.add(row(depth, l, r));
        align(l == null ? List.of() : l.children(), r == null ? List.of() : r.children(), depth + 1, out);
    }
}
