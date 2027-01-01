package deer.client.analysis.growth;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Quando finirà lo spazio di un contenitore: una retta sui punti della storia,
 * con il margine dato dall'errore della pendenza (due errori standard).
 *
 * @param outcome se la previsione c'è, e se no perché
 * @param days giorni al pieno, -1 se non si sanno
 * @param earliest il caso peggiore, -1 se non si sa
 * @param latest il caso migliore, -1 se può non riempirsi mai
 */
public record SpaceForecast(Outcome outcome, long days, long earliest, long latest) {
    /** Le fotografie minime. */
    public static final int MIN_POINTS = 7;
    /** I giorni minimi fra la prima e l'ultima. */
    public static final int MIN_DAYS = 7;

    /** Che cosa si può dire. */
    public enum Outcome {
        /** Storia troppo corta. */
        TOO_LITTLE,
        /** Il contenitore può crescere senza limite dichiarato. */
        UNLIMITED,
        /** Lo spazio occupato non cresce. */
        NOT_GROWING,
        /** La previsione c'è. */
        ESTIMATE
    }

    /**
     * @param history i byte occupati nel tempo, in ordine
     * @param capacity i byte fin dove può arrivare, -1 se senza limite
     */
    public static SpaceForecast of(List<GrowthStore.Point> history, long capacity) {
        List<GrowthStore.Point> points = history.stream().filter(p -> p.bytes() >= 0).toList();
        int n = points.size();
        if (n < MIN_POINTS || Duration.between(points.getFirst().at(), points.getLast().at()).toDays() < MIN_DAYS) {
            return none(Outcome.TOO_LITTLE);
        }
        if (capacity < 0) {
            return none(Outcome.UNLIMITED);
        }
        Instant start = points.getFirst().at();
        double mx = 0;
        double my = 0;
        for (GrowthStore.Point p : points) {
            mx += day(start, p) / n;
            my += (double) p.bytes() / n;
        }
        double sxx = 0;
        double sxy = 0;
        for (GrowthStore.Point p : points) {
            sxx += (day(start, p) - mx) * (day(start, p) - mx);
            sxy += (day(start, p) - mx) * (p.bytes() - my);
        }
        double slope = sxy / sxx;
        if (slope <= 0) {
            return none(Outcome.NOT_GROWING);
        }
        double residual = 0;
        for (GrowthStore.Point p : points) {
            double r = p.bytes() - my - slope * (day(start, p) - mx);
            residual += r * r;
        }
        double margin = 2 * Math.sqrt(residual / (n - 2) / sxx);
        double left = Math.max(0, capacity - points.getLast().bytes());
        return new SpaceForecast(Outcome.ESTIMATE, Math.round(left / slope), (long) (left / (slope + margin)),
                slope > margin ? (long) Math.ceil(left / (slope - margin)) : -1);
    }

    private static double day(Instant start, GrowthStore.Point p) {
        return Duration.between(start, p.at()).toSeconds() / 86_400.0;
    }

    private static SpaceForecast none(Outcome outcome) {
        return new SpaceForecast(outcome, -1, -1, -1);
    }
}
