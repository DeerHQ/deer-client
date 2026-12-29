package deer.client.app.grid;

import deer.client.app.I18n;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Il confronto di due righe, o di due risultati con le stesse colonne,
 * fianco a fianco. I valori si confrontano secondo {@link GridValues#same}.
 * Nei risultati le righe si accoppiano per le colonne chiave scelte dall'utente.
 */
public final class RowComparison {
    private RowComparison() {}

    /**
     * Una coppia di righe: a sinistra, a destra o entrambe.
     *
     * @param left la riga di sinistra, o {@code null} se c'è solo a destra
     * @param right la riga di destra, o {@code null} se c'è solo a sinistra
     * @param differing le colonne (di sinistra) i cui valori sono diversi
     */
    public record Pair(List<Object> left, List<Object> right, Set<Integer> differing) {
        /** Vero se la coppia ha entrambe le righe e nessuna differenza. */
        public boolean same() {
            return left != null && right != null && differing.isEmpty();
        }

        /** Lo stato da mostrare. */
        public Status status() {
            return left == null ? Status.ONLY_RIGHT : right == null ? Status.ONLY_LEFT
                    : differing.isEmpty() ? Status.SAME : Status.DIFFERENT;
        }
    }

    /** Lo stato di una coppia. */
    public enum Status { SAME, DIFFERENT, ONLY_LEFT, ONLY_RIGHT }

    /**
     * Il confronto di due risultati.
     *
     * @param columns le colonne di sinistra confrontate
     * @param rightIndex per ogni colonna di {@code columns}, la posizione a destra
     * @param pairs le coppie: prima quelle accoppiate, poi solo a sinistra, poi solo a destra
     */
    public record Result(List<String> columns, List<Integer> rightIndex, List<Pair> pairs) {
        /** Quante coppie hanno lo stato dato. */
        public long count(Status status) {
            return pairs.stream().filter(p -> p.status() == status).count();
        }
    }

    /** Le colonne diverse tra due righe con le stesse colonne. */
    public static Set<Integer> differing(List<?> left, List<?> right) {
        Set<Integer> out = new TreeSet<>();
        for (int i = 0; i < Math.max(left.size(), right.size()); i++) {
            Object a = i < left.size() ? left.get(i) : null;
            Object b = i < right.size() ? right.get(i) : null;
            if (!GridValues.same(a, b)) {
                out.add(i);
            }
        }
        return out;
    }

    /** Vero se i due risultati hanno le stesse colonne, per nome e senza badare al caso o all'ordine. */
    public static boolean sameColumns(List<String> left, List<String> right) {
        return lower(left).equals(lower(right));
    }

    private static List<String> lower(List<String> names) {
        return names.stream().map(n -> n.toLowerCase(Locale.ROOT)).sorted().toList();
    }

    /**
     * Confronta due risultati. Le colonne si accoppiano per nome e, a parità
     * di nome, in ordine di occorrenza. Le righe si accoppiano per i valori
     * delle colonne {@code keys} o, senza chiavi, per posizione.
     *
     * @throws IllegalArgumentException se una chiave è assente o ambigua
     */
    public static Result compare(List<String> leftColumns, List<? extends List<Object>> leftRows,
            List<String> rightColumns, List<? extends List<Object>> rightRows, List<String> keys) {
        List<Integer> rightIndex = alignColumns(leftColumns, rightColumns);
        List<Integer> leftKeys = new ArrayList<>();
        List<Integer> rightKeys = new ArrayList<>();
        for (String k : keys) {
            int l = keyIndex(leftColumns, k);
            if (l < 0 || rightIndex.get(l) < 0) {
                throw new IllegalArgumentException(I18n.t("grid.compare.missingKey", k));
            }
            leftKeys.add(l);
            rightKeys.add(rightIndex.get(l));
        }
        List<Pair> pairs = new ArrayList<>();
        if (keys.isEmpty()) {
            int n = Math.max(leftRows.size(), rightRows.size());
            for (int i = 0; i < n; i++) {
                pairs.add(pair(i < leftRows.size() ? leftRows.get(i) : null,
                        i < rightRows.size() ? rightRows.get(i) : null, rightIndex));
            }
            return new Result(List.copyOf(leftColumns), List.copyOf(rightIndex), sorted(pairs));
        }
        Map<List<Object>, List<List<Object>>> right = new LinkedHashMap<>();
        for (List<Object> r : rightRows) {
            right.computeIfAbsent(key(r, rightKeys), k -> new ArrayList<>()).add(r);
        }
        Map<List<Object>, Integer> used = new HashMap<>();
        for (List<Object> l : leftRows) {
            List<Object> k = key(l, leftKeys);
            List<List<Object>> candidates = right.getOrDefault(k, List.of());
            int u = used.getOrDefault(k, 0);
            if (u < candidates.size()) {
                used.put(k, u + 1);
                pairs.add(pair(l, candidates.get(u), rightIndex));
            } else {
                pairs.add(pair(l, null, rightIndex));
            }
        }
        for (var e : right.entrySet()) {
            int u = used.getOrDefault(e.getKey(), 0);
            for (int i = u; i < e.getValue().size(); i++) {
                pairs.add(pair(null, e.getValue().get(i), rightIndex));
            }
        }
        return new Result(List.copyOf(leftColumns), List.copyOf(rightIndex), sorted(pairs));
    }

    private static List<Pair> sorted(List<Pair> pairs) {
        List<Pair> out = new ArrayList<>();
        pairs.stream().filter(p -> p.left() != null && p.right() != null).forEach(out::add);
        pairs.stream().filter(p -> p.right() == null).forEach(out::add);
        pairs.stream().filter(p -> p.left() == null).forEach(out::add);
        return List.copyOf(out);
    }

    private static Pair pair(List<Object> left, List<Object> right, List<Integer> rightIndex) {
        Set<Integer> diff = new TreeSet<>();
        if (left != null && right != null) {
            for (int i = 0; i < rightIndex.size(); i++) {
                int r = rightIndex.get(i);
                Object a = i < left.size() ? left.get(i) : null;
                Object b = r >= 0 && r < right.size() ? right.get(r) : null;
                if (r < 0 || !GridValues.same(a, b)) {
                    diff.add(i);
                }
            }
        }
        return new Pair(left, right, Set.copyOf(diff));
    }

    private static List<Object> key(List<Object> row, List<Integer> indexes) {
        List<Object> out = new ArrayList<>(indexes.size());
        for (int i : indexes) {
            Object v = i < row.size() ? row.get(i) : null;
            var binary = GridValues.binaryIdentity(v);
            if (binary != null) {
                out.add(binary);
                continue;
            }
            java.math.BigDecimal n = v instanceof Number ? GridValues.number(v) : null;
            out.add(v == null ? "\u0000NULL" : n != null ? n.stripTrailingZeros().toPlainString() : GridValues.text(v));
        }
        return out;
    }

    /** Riserva prima le corrispondenze esatte, anche se le altre colonne cambiano maiuscole. */
    private static List<Integer> alignColumns(List<String> left, List<String> right) {
        boolean[] used = new boolean[right.size()];
        List<Integer> indexes = new ArrayList<>(left.size());
        for (String name : left) {
            indexes.add(takeColumn(right, used, name, true));
        }
        for (int i = 0; i < left.size(); i++) {
            if (indexes.get(i) < 0) {
                indexes.set(i, takeColumn(right, used, left.get(i), false));
            }
        }
        return indexes;
    }

    private static int takeColumn(List<String> names, boolean[] used, String name, boolean exact) {
        for (int i = 0; i < names.size(); i++) {
            String candidate = names.get(i);
            if (!used[i] && (exact ? name.equals(candidate) : name.equalsIgnoreCase(candidate))) {
                used[i] = true;
                return i;
            }
        }
        return -1;
    }

    private static int keyIndex(List<String> names, String name) {
        boolean exact = names.contains(name);
        int index = -1;
        for (int i = 0; i < names.size(); i++) {
            String candidate = names.get(i);
            if (exact ? name.equals(candidate) : name.equalsIgnoreCase(candidate)) {
                if (index >= 0) {
                    throw new IllegalArgumentException(I18n.t("grid.compare.ambiguousKey", name));
                }
                index = i;
            }
        }
        return index;
    }
}
