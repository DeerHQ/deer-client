package deer.client.app.grid;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Il raggruppamento delle righe caricate, come un {@code GROUP BY} fatto in
 * memoria: per ogni combinazione di valori delle colonne scelte, quante
 * righe ci sono e la somma delle colonne numeriche.
 */
public final class Grouping {
    private Grouping() {}

    /**
     * Un gruppo.
     *
     * @param key i valori delle colonne di raggruppamento, nell'ordine scelto
     * @param count le righe del gruppo
     * @param sums la somma di ogni colonna sommata, nell'ordine dato; {@code null}
     *     se nel gruppo quella colonna non ha nessun numero
     */
    public record Group(List<Object> key, int count, List<BigDecimal> sums) {
        /** Copia le liste, che possono contenere {@code null}. */
        public Group {
            key = Collections.unmodifiableList(new ArrayList<>(key));
            sums = Collections.unmodifiableList(new ArrayList<>(sums));
        }
    }

    /**
     * Raggruppa le righe.
     *
     * @param rows le righe
     * @param by le posizioni delle colonne di raggruppamento
     * @param sum le posizioni delle colonne da sommare
     * @return i gruppi ordinati per chiave ({@code NULL} in fondo)
     */
    public static List<Group> group(List<List<Object>> rows, List<Integer> by, List<Integer> sum) {
        Accumulator all = new Accumulator(by, sum);
        all.add(rows);
        return all.groups();
    }

    /**
     * Un raggruppamento che cresce: le righe si aggiungono a tratti, e i
     * gruppi sono in ogni momento quelli che {@link #group} darebbe per tutte
     * le righe aggiunte fin lì, nello stesso ordine. Serve quando le righe
     * arrivano a pagine: aggiungere una pagina costa in proporzione alle sue
     * righe e ai gruppi, non alle righe già contate.
     */
    public static final class Accumulator {
        private static final java.util.Comparator<Acc> BY_KEY = (x, y) -> {
            for (int i = 0; i < x.key.size(); i++) {
                int c = GridValues.compare(x.key.get(i), y.key.get(i));
                if (c != 0) {
                    return c;
                }
            }
            return 0;
        };

        private final List<Integer> by;
        private final List<Integer> sum;
        private final Map<List<String>, Acc> groups = new HashMap<>();
        /** I gruppi per chiave; tra chiavi uguali per l'ordinamento, per ordine di arrivo. */
        private final List<Acc> ordered = new ArrayList<>();
        private int rows;

        /**
         * @param by le posizioni delle colonne di raggruppamento
         * @param sum le posizioni delle colonne da sommare
         */
        public Accumulator(List<Integer> by, List<Integer> sum) {
            this.by = List.copyOf(by);
            this.sum = List.copyOf(sum);
        }

        /** Aggiunge righe ai gruppi. */
        public void add(List<? extends List<Object>> more) {
            int known = ordered.size();
            for (List<Object> row : more) {
                List<Object> key = new ArrayList<>(by.size());
                List<String> id = new ArrayList<>(by.size());
                for (int c : by) {
                    Object v = c < row.size() ? row.get(c) : null;
                    key.add(v);
                    // null e la stringa «null» devono restare gruppi diversi.
                    id.add(v == null ? null : identity(v));
                }
                Acc acc = groups.get(id);
                if (acc == null) {
                    acc = new Acc(key, sum.size());
                    groups.put(id, acc);
                    ordered.add(acc);
                }
                acc.count++;
                acc.group = null;
                for (int i = 0; i < sum.size(); i++) {
                    int c = sum.get(i);
                    Object v = c < row.size() ? row.get(c) : null;
                    BigDecimal n = v instanceof Number || v instanceof String ? GridValues.number(v) : null;
                    if (n != null) {
                        acc.sums.set(i, acc.sums.get(i) == null ? n : acc.sums.get(i).add(n));
                    }
                }
            }
            rows += more.size();
            if (ordered.size() > known) {
                // I gruppi nuovi sono in fondo, in ordine di arrivo: un ordinamento stabile li mette al loro
                // posto dopo quelli uguali già visti, come ordinando tutto in una volta.
                ordered.sort(BY_KEY);
            }
        }

        /** I gruppi ordinati per chiave ({@code NULL} in fondo). */
        public List<Group> groups() {
            List<Group> out = new ArrayList<>(ordered.size());
            for (Acc a : ordered) {
                if (a.group == null) {
                    a.group = new Group(a.key, a.count, a.sums);
                }
                out.add(a.group);
            }
            return out;
        }

        /** Quante righe sono state aggiunte. */
        public int rows() {
            return rows;
        }
    }

    /** Il testo che identifica un valore nel gruppo: i numeri uguali danno lo stesso testo. */
    private static String identity(Object v) {
        BigDecimal n = v instanceof Number ? GridValues.number(v) : null;
        return n != null ? "n:" + n.stripTrailingZeros().toPlainString() : "t:" + GridValues.text(v);
    }

    private static final class Acc {
        final List<Object> key;
        final List<BigDecimal> sums;
        int count;
        /** Il gruppo già costruito, finché nessuna riga lo cambia. */
        Group group;

        Acc(List<Object> key, int sums) {
            this.key = key;
            this.sums = new ArrayList<>(Collections.nCopies(sums, (BigDecimal) null));
        }
    }

    /**
     * La parte del totale in percentuale, con due decimali; {@code null} se
     * la parte non c'è o il totale è zero.
     */
    public static BigDecimal percent(BigDecimal part, BigDecimal total) {
        if (part == null || total == null || total.signum() == 0) {
            return null;
        }
        return part.multiply(BigDecimal.valueOf(100)).divide(total, 2, java.math.RoundingMode.HALF_UP);
    }

    /** La somma di tutti i gruppi per la colonna sommata {@code index}; {@code null} se nessun gruppo ha numeri. */
    public static BigDecimal total(List<Group> groups, int index) {
        BigDecimal t = null;
        for (Group g : groups) {
            BigDecimal v = g.sums().get(index);
            if (v != null) {
                t = t == null ? v : t.add(v);
            }
        }
        return t;
    }
}
