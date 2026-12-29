package deer.client.app.grid;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Il profilo di una colonna: quante righe, quanti {@code NULL}, quanti
 * valori distinti, minimo, massimo, media (solo per i numeri), i valori più
 * frequenti e un istogramma. Si calcola sulle righe caricate
 * ({@link #local}) o si compone dalle risposte del server
 * ({@link #fromServer}).
 *
 * @param rows le righe
 * @param nulls i {@code NULL}
 * @param distinct i valori distinti, senza contare {@code NULL}
 * @param min il valore più piccolo, {@code null} se non ce ne sono
 * @param max il valore più grande
 * @param average la media, {@code null} se la colonna non è numerica
 * @param top i valori più frequenti, dal più frequente
 * @param histogram le classi dell'istogramma; vuoto se i valori non sono né numeri né date
 * @param temporal vero se l'istogramma è nel tempo (le classi sono millisecondi dall'epoca)
 */
public record ColumnProfile(long rows, long nulls, long distinct, Object min, Object max, BigDecimal average,
        List<ValueCount> top, List<Bin> histogram, boolean temporal) {
    /** I valori più frequenti mostrati. */
    public static final int TOP = 10;
    /** Le classi dell'istogramma. */
    public static final int BINS = 10;

    /** Un valore e quante volte compare. */
    public record ValueCount(Object value, long count) {}

    /** Una classe dell'istogramma: {@code [from, to)}, l'ultima chiusa a destra. */
    public record Bin(double from, double to, long count) {}

    /** Vero se la colonna ha una media: i valori non nulli sono numeri. */
    public boolean numeric() {
        return average != null;
    }

    /** Il profilo dei valori dati, quelli di una colonna delle righe caricate. */
    public static ColumnProfile local(List<Object> values) {
        long nulls = 0;
        Map<String, Object> firstValue = new HashMap<>();
        Map<String, Long> counts = new HashMap<>();
        Object min = null;
        Object max = null;
        BigDecimal sum = BigDecimal.ZERO;
        long numbers = 0;
        long nonNull = 0;
        long dates = 0;
        for (Object v : values) {
            if (v == null) {
                nulls++;
                continue;
            }
            nonNull++;
            String id = AnalysisValues.identity(v);
            firstValue.putIfAbsent(id, v);
            counts.merge(id, 1L, Long::sum);
            if (min == null || compareExtrema(v, min) < 0) {
                min = v;
            }
            if (max == null || compareExtrema(v, max) > 0) {
                max = v;
            }
            BigDecimal n = v instanceof Boolean ? null : GridValues.number(v);
            if (n != null) {
                numbers++;
                sum = sum.add(n);
            } else if (AnalysisValues.epochMillis(v) != null) {
                dates++;
            }
        }
        boolean numeric = nonNull > 0 && numbers == nonNull;
        boolean temporal = !numeric && nonNull > 0 && dates == nonNull;
        BigDecimal average = numeric ? Accumulator.average(sum, numbers) : null;
        List<ValueCount> top = new ArrayList<>();
        counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(e -> firstValue.get(e.getKey()), GridValues.ORDER))
                .limit(TOP)
                .forEach(e -> top.add(new ValueCount(firstValue.get(e.getKey()), e.getValue())));
        List<Bin> histogram = List.of();
        if (numeric || temporal) {
            double[] xs = new double[(int) nonNull];
            int k = 0;
            for (Object v : values) {
                if (v != null) {
                    xs[k++] = numeric ? AnalysisValues.number(v) : AnalysisValues.epochMillis(v);
                }
            }
            histogram = bins(xs);
        }
        return new ColumnProfile(values.size(), nulls, counts.size(), min, max, average, List.copyOf(top), histogram,
                temporal);
    }

    /** Per i testi, l'ordine dei punti di codice coincide con l'ordine binario UTF-8. */
    private static int compareExtrema(Object a, Object b) {
        if (!(a instanceof String left) || !(b instanceof String right)) {
            return GridValues.compare(a, b);
        }
        int length = Math.min(left.length(), right.length());
        for (int offset = 0; offset < length;) {
            int x = left.codePointAt(offset);
            int y = right.codePointAt(offset);
            if (x != y) {
                return Integer.compare(x, y);
            }
            offset += Character.charCount(x);
        }
        return Integer.compare(left.length(), right.length());
    }

    /** {@link #BINS} classi di uguale larghezza tra il minimo e il massimo. */
    static List<Bin> bins(double[] xs) {
        if (xs.length == 0) {
            return List.of();
        }
        double lo = Double.POSITIVE_INFINITY;
        double hi = Double.NEGATIVE_INFINITY;
        for (double x : xs) {
            lo = Math.min(lo, x);
            hi = Math.max(hi, x);
        }
        if (lo == hi) {
            return List.of(new Bin(lo, hi, xs.length));
        }
        double width = (hi - lo) / BINS;
        long[] counts = new long[BINS];
        for (double x : xs) {
            counts[bucket(x, lo, width)]++;
        }
        List<Bin> out = new ArrayList<>();
        for (int i = 0; i < BINS; i++) {
            out.add(new Bin(lo + i * width, i == BINS - 1 ? hi : lo + (i + 1) * width, counts[i]));
        }
        return List.copyOf(out);
    }

    /** La classe di {@code x}: il massimo cade nell'ultima. */
    static int bucket(double x, double lo, double width) {
        int b = (int) Math.floor((x - lo) / width);
        return Math.max(0, Math.min(BINS - 1, b));
    }

    /** La larghezza delle classi da chiedere al server, o 0 se minimo e massimo coincidono. */
    public static double serverWidth(double min, double max) {
        return max > min ? (max - min) / BINS : 0;
    }

    /**
     * Il profilo dalle risposte del server.
     *
     * @param stats la riga di {@code columnProfileQuery}: righe, valori, distinti, minimo, massimo e
     *     (se numerica) media
     * @param topRows le righe di {@code topValuesQuery}: valore e conteggio
     * @param histogramRows le righe di {@code histogramQuery} (classe e conteggio), o {@code null} se non
     *     chiesto
     */
    public static ColumnProfile fromServer(List<Object> stats, List<List<Object>> topRows,
            List<List<Object>> histogramRows) {
        long rows = longOf(stats.get(0));
        long values = longOf(stats.get(1));
        long distinct = longOf(stats.get(2));
        Object min = stats.get(3);
        Object max = stats.get(4);
        BigDecimal avg = stats.size() > 5 && stats.get(5) != null ? GridValues.number(stats.get(5)) : null;
        List<ValueCount> top = new ArrayList<>();
        for (List<Object> r : topRows) {
            top.add(new ValueCount(r.get(0), longOf(r.get(1))));
        }
        top.sort(Comparator.comparingLong(ValueCount::count).reversed());
        List<Bin> histogram = histogramRows == null ? List.of() : serverBins(histogramRows, min, max);
        return new ColumnProfile(rows, rows - values, distinct, min, max, avg, List.copyOf(top), histogram, false);
    }

    /** Le classi dalle righe del server; le classi oltre l'ultima (il massimo) vanno nell'ultima. */
    static List<Bin> serverBins(List<List<Object>> rows, Object min, Object max) {
        Double lo = AnalysisValues.number(min);
        Double hi = AnalysisValues.number(max);
        if (lo == null || hi == null) {
            return List.of();
        }
        if (hi.equals(lo)) {
            long n = 0;
            for (List<Object> r : rows) {
                n += longOf(r.get(1));
            }
            return List.of(new Bin(lo, hi, n));
        }
        double width = serverWidth(lo, hi);
        long[] counts = new long[BINS];
        for (List<Object> r : rows) {
            Double k = AnalysisValues.number(r.get(0));
            if (k != null) {
                counts[Math.max(0, Math.min(BINS - 1, (int) Math.floor(k)))] += longOf(r.get(1));
            }
        }
        List<Bin> out = new ArrayList<>();
        for (int i = 0; i < BINS; i++) {
            out.add(new Bin(lo + i * width, i == BINS - 1 ? hi : lo + (i + 1) * width, counts[i]));
        }
        return List.copyOf(out);
    }

    private static long longOf(Object v) {
        Double d = AnalysisValues.number(v);
        return d == null ? 0 : Math.round(d);
    }
}
