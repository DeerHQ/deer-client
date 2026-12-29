package deer.client.analysis.dashboard;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * La storia dei valori di una tessera nel tempo, per le linee: gli ultimi
 * punti, e per i contatori cumulativi la differenza al secondo tra due letture.
 */
public final class TileHistory {
    /** Un punto. */
    public record Point(Instant at, double value) {}

    private final int capacity;
    private final boolean rate;
    private final Deque<Point> points = new ArrayDeque<>();
    private double lastRaw = Double.NaN;
    private Instant lastAt;

    /**
     * @param capacity punti tenuti
     * @param rate vero se i valori sono contatori cumulativi da trasformare in valori al secondo
     */
    public TileHistory(int capacity, boolean rate) {
        this.capacity = Math.max(2, capacity);
        this.rate = rate;
    }

    /**
     * Aggiunge una lettura.
     *
     * @return il valore da mostrare (al secondo per i contatori); NaN se non si sa ancora
     */
    public synchronized double add(Instant at, double raw) {
        double value = raw;
        if (rate) {
            double seconds = lastAt == null ? 0 : (at.toEpochMilli() - lastAt.toEpochMilli()) / 1000.0;
            value = Double.isNaN(lastRaw) || Double.isNaN(raw) || seconds <= 0 || raw < lastRaw ? Double.NaN
                    : (raw - lastRaw) / seconds;
            lastRaw = raw;
            lastAt = at;
        }
        if (!Double.isNaN(value)) {
            points.addLast(new Point(at, value));
            while (points.size() > capacity) {
                points.removeFirst();
            }
        }
        return value;
    }

    /** I punti tenuti, dal più vecchio. */
    public synchronized List<Point> points() {
        return List.copyOf(points);
    }

    /** Un numero letto come testo; NaN se manca o non è un numero. */
    public static double number(String text) {
        if (text == null || text.isBlank()) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(text.strip());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /**
     * Un numero letto come testo, con tutte le sue cifre: un intero a 64 bit in un {@code double} non ci sta.
     *
     * @return {@code null} se manca, non è un numero o non è finito
     */
    public static BigDecimal exact(String text) {
        double d = number(text);
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            return null;
        }
        try {
            return d == 0 ? BigDecimal.ZERO : new BigDecimal(text.strip());
        } catch (NumberFormatException e) {
            return BigDecimal.valueOf(d);
        }
    }
}
