package deer.client.app.sqleditor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Le misure di un'istruzione eseguita più volte: minimo, mediana, 95°
 * percentile, massimo e un istogramma dei tempi.
 *
 * @param samples i tempi in millisecondi, nell'ordine in cui sono stati misurati
 * @param min il tempo più breve
 * @param median la mediana
 * @param p95 il 95° percentile (metodo nearest-rank)
 * @param max il tempo più lungo
 * @param mean la media
 * @param bins l'istogramma
 */
public record TimingStats(List<Double> samples, double min, double median, double p95, double max, double mean,
        List<Bin> bins) {

    /** Copia le liste. */
    public TimingStats {
        samples = List.copyOf(samples);
        bins = List.copyOf(bins);
    }

    /**
     * Una barra dell'istogramma: i tempi in {@code [from, to)}, l'ultima chiusa a destra.
     *
     * @param from l'inizio, in millisecondi
     * @param to la fine, in millisecondi
     * @param count quanti tempi cadono qui
     */
    public record Bin(double from, double to, int count) {}

    /**
     * Le misure di una serie di tempi.
     *
     * @param millis i tempi in millisecondi; almeno uno
     * @param binCount le barre dell'istogramma; con tutti i tempi uguali è una sola
     * @return le misure
     * @throws IllegalArgumentException se non ci sono tempi
     */
    public static TimingStats of(List<Double> millis, int binCount) {
        if (millis.isEmpty()) {
            throw new IllegalArgumentException("Nessun tempo misurato");
        }
        double[] sorted = millis.stream().mapToDouble(Double::doubleValue).toArray();
        Arrays.sort(sorted);
        int n = sorted.length;
        double median = n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0;
        double p95 = sorted[Math.max(0, (int) Math.ceil(0.95 * n) - 1)];
        double mean = Arrays.stream(sorted).average().orElse(0);
        double min = sorted[0];
        double max = sorted[n - 1];
        List<Bin> bins = new ArrayList<>();
        int count = Math.max(1, binCount);
        if (max == min) {
            bins.add(new Bin(min, max, n));
        } else {
            double width = (max - min) / count;
            int[] counts = new int[count];
            for (double v : sorted) {
                int i = (int) ((v - min) / width);
                counts[Math.min(i, count - 1)]++;
            }
            for (int i = 0; i < count; i++) {
                bins.add(new Bin(min + i * width, i == count - 1 ? max : min + (i + 1) * width, counts[i]));
            }
        }
        return new TimingStats(millis, min, median, p95, max, mean, bins);
    }
}
