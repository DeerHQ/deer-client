package deer.client.engine;

import deer.client.db.ColumnInfo;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il confronto tra il risultato di un'istanza e quello del riferimento,
 * senza colonne chiave: conta le righe uguali, comunque siano ordinate, perché
 * senza un {@code ORDER BY} due server possono restituirle in ordine diverso.
 * Dice «uguale» solo di ciò che ha letto tutto; per sapere quali righe cambiano
 * c'è {@link DataCompare}, che chiede la chiave.
 *
 * @param verdict l'esito
 * @param common le colonne confrontate, come le chiama il riferimento
 * @param onlyReferenceColumns colonne che ha solo il riferimento, non confrontate
 * @param onlyInstanceColumns colonne che ha solo l'istanza, non confrontate
 * @param equal righe uguali tra quelle lette
 * @param onlyReference righe lette solo nel riferimento
 * @param onlyInstance righe lette solo nell'istanza
 */
public record InstanceComparison(Verdict verdict, List<String> common, List<String> onlyReferenceColumns,
        List<String> onlyInstanceColumns, long equal, long onlyReference, long onlyInstance) {

    /** Che cosa si può dire dei due risultati. */
    public enum Verdict {
        /** Letti per intero, stesse righe nelle colonne in comune. */
        EQUAL,
        /** Uguale ciò che si è letto, ma non si è letto tutto: altre righe, o valori lunghi letti in parte. */
        EQUAL_AS_READ,
        /** Le righe sono diverse. */
        DIFFERENT,
        /** Le righe lette non coincidono, ma ce ne sono altre: potrebbe cambiare solo l'ordine. */
        UNDECIDED,
        /** Nessuna colonna in comune: non c'è niente da confrontare. */
        NO_COMMON_COLUMNS
    }

    /** Copia le liste. */
    public InstanceComparison {
        common = List.copyOf(common);
        onlyReferenceColumns = List.copyOf(onlyReferenceColumns);
        onlyInstanceColumns = List.copyOf(onlyInstanceColumns);
    }

    /** Vero se una delle parti ha colonne che l'altra non ha. */
    public boolean skippedColumns() {
        return !onlyReferenceColumns.isEmpty() || !onlyInstanceColumns.isEmpty();
    }

    /** Una data con l'ora come la scrive {@link ServerTemporal#withOffset}: la parte locale e lo scostamento. */
    private static final Pattern ZONED = Pattern.compile(
            "(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d+)[+-]\\d{2}:\\d{2}");

    /** Confronta un'istanza con il riferimento. */
    public static InstanceComparison of(InstanceQuery.Rows reference, InstanceQuery.Rows instance) {
        List<String> left = reference.columns().stream().map(ColumnInfo::label).toList();
        List<String> right = instance.columns().stream().map(ColumnInfo::label).toList();
        int[] pair = pair(left, right);
        List<Integer> leftAt = new ArrayList<>();
        List<Integer> rightAt = new ArrayList<>();
        List<String> onlyLeft = new ArrayList<>();
        boolean[] taken = new boolean[right.size()];
        for (int i = 0; i < left.size(); i++) {
            int j = pair[i];
            if (j < 0) {
                onlyLeft.add(left.get(i));
            } else {
                taken[j] = true;
                leftAt.add(i);
                rightAt.add(j);
            }
        }
        List<String> onlyRight = new ArrayList<>();
        for (int j = 0; j < taken.length; j++) {
            if (!taken[j]) {
                onlyRight.add(right.get(j));
            }
        }
        List<String> common = leftAt.stream().map(left::get).toList();
        if (common.isEmpty()) {
            return new InstanceComparison(Verdict.NO_COMMON_COLUMNS, common, onlyLeft, onlyRight, 0, 0, 0);
        }
        boolean[] local = new boolean[common.size()];
        for (int c = 0; c < local.length; c++) {
            local[c] = zoned(reference.rows(), leftAt.get(c)) != zoned(instance.rows(), rightAt.get(c));
        }
        Map<List<Object>, long[]> counts = new HashMap<>();
        for (List<Object> row : reference.rows()) {
            counts.computeIfAbsent(canonical(row, leftAt, local), k -> new long[1])[0]++;
        }
        long equal = 0;
        long onlyInstance = 0;
        boolean previews = false;
        for (List<Object> row : instance.rows()) {
            long[] n = counts.get(canonical(row, rightAt, local));
            if (n != null && n[0] > 0) {
                n[0]--;
                equal++;
                previews = previews || rightAt.stream().anyMatch(i -> ValueFormatter.isPreview(row.get(i)));
            } else {
                onlyInstance++;
            }
        }
        long onlyReference = reference.rows().size() - equal;
        return new InstanceComparison(verdict(reference, instance, onlyReference == 0 && onlyInstance == 0, previews),
                common, onlyLeft, onlyRight, equal, onlyReference, onlyInstance);
    }

    /** Vero se le righe lette sono uguali anche nell'ordine, nelle colonne in comune. */
    static boolean sameOrder(InstanceQuery.Rows reference, InstanceQuery.Rows instance) {
        int[] pair = pair(reference.columns().stream().map(ColumnInfo::label).toList(),
                instance.columns().stream().map(ColumnInfo::label).toList());
        List<Integer> left = new ArrayList<>();
        List<Integer> right = new ArrayList<>();
        for (int i = 0; i < pair.length; i++) {
            if (pair[i] >= 0) {
                left.add(i);
                right.add(pair[i]);
            }
        }
        boolean[] local = new boolean[left.size()];
        for (int c = 0; c < local.length; c++) {
            local[c] = zoned(reference.rows(), left.get(c)) != zoned(instance.rows(), right.get(c));
        }
        if (reference.rows().size() != instance.rows().size()) {
            return false;
        }
        for (int r = 0; r < reference.rows().size(); r++) {
            if (!canonical(reference.rows().get(r), left, local).equals(canonical(instance.rows().get(r), right,
                    local))) {
                return false;
            }
        }
        return true;
    }

    /**
     * La colonna di {@code right} per ognuna di {@code left}, o -1. Prima i nomi identici, poi quelli che
     * cambiano solo nelle maiuscole: con {@code "m"} e {@code "M"} insieme non si scambiano. Due
     * colonne con lo stesso nome, come in una join, si accoppiano nell'ordine.
     */
    private static int[] pair(List<String> left, List<String> right) {
        int[] pair = new int[left.size()];
        Arrays.fill(pair, -1);
        boolean[] taken = new boolean[right.size()];
        for (boolean exact : new boolean[] {true, false}) {
            for (int i = 0; i < pair.length; i++) {
                for (int j = 0; j < taken.length && pair[i] < 0; j++) {
                    if (!taken[j] && (exact ? right.get(j).equals(left.get(i))
                            : right.get(j).equalsIgnoreCase(left.get(i)))) {
                        taken[j] = true;
                        pair[i] = j;
                    }
                }
            }
        }
        return pair;
    }

    private static Verdict verdict(InstanceQuery.Rows reference, InstanceQuery.Rows instance, boolean same,
            boolean previews) {
        if (reference.more() != instance.more()) {
            // Una finisce entro il limite e l'altra no: non hanno lo stesso numero di righe.
            return Verdict.DIFFERENT;
        }
        boolean more = reference.more();
        if (same) {
            return more || previews ? Verdict.EQUAL_AS_READ : Verdict.EQUAL;
        }
        return more ? Verdict.UNDECIDED : Verdict.DIFFERENT;
    }

    /** Vero se la colonna ha date e ore con lo scostamento, come un {@code timestamptz} di PostgreSQL. */
    private static boolean zoned(List<List<Object>> rows, int column) {
        return rows.stream().anyMatch(row -> row.get(column) instanceof String s && ZONED.matcher(s).matches());
    }

    /**
     * I valori in una forma che è uguale quando lo sono per {@link DataCompare}: {@code 1.50} come {@code 1.5}.
     *
     * @param local le colonne in cui solo un'istanza dice lo scostamento, come {@code timestamptz} di PostgreSQL e
     *     {@code TIMESTAMP} di MySQL: si confronta l'ora del computer, che hanno tutte e due
     */
    private static List<Object> canonical(List<Object> row, List<Integer> positions, boolean[] local) {
        List<Object> out = new ArrayList<>(positions.size());
        for (int i = 0; i < local.length; i++) {
            Object v = row.get(positions.get(i));
            if (local[i] && v instanceof String s) {
                Matcher m = ZONED.matcher(s);
                v = m.matches() ? m.group(1) : s;
            }
            out.add(canonical(v));
        }
        return out;
    }

    private static Object canonical(Object v) {
        return switch (v) {
            case null -> null;
            case ValueFormatter.Binary b -> new Bytes(b.length(), java.nio.ByteBuffer.wrap(b.head()));
            default -> {
                BigDecimal n = DataCompare.number(v);
                yield n == null ? DataCompare.text(v) : n.signum() == 0 ? BigDecimal.ZERO : n.stripTrailingZeros();
            }
        };
    }

    /** Un binario: la lunghezza e i byte letti. */
    private record Bytes(long length, java.nio.ByteBuffer head) {}
}
