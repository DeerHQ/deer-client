package deer.client.analysis.history;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Che cosa manca e che cosa cambia nella storia delle query. */
public final class HistoryAnalysis {
    private HistoryAnalysis() {}

    /** Un intervallo raccolto, con il suo totale. */
    public record Point(Instant from, Instant to, double value) {}

    /** Un tratto di tempo senza dati: non è un periodo tranquillo. */
    public record Gap(Instant from, Instant to) {}

    /** Il piano usato di più in un intervallo, quando è diverso da quello di prima. */
    public record PlanChange(Instant at, long from, long to) {}

    /** Le esecuzioni di un piano in un intervallo. */
    public record Use(Instant at, long plan, long executions) {}

    /**
     * I tratti senza intervalli raccolti dentro il periodo, anche all'inizio e
     * alla fine. I punti sono in ordine di inizio.
     */
    public static List<Gap> gaps(List<Point> points, Instant from, Instant to) {
        List<Gap> out = new ArrayList<>();
        Instant covered = from;
        for (Point p : points) {
            if (p.from().isAfter(covered)) {
                out.add(new Gap(covered, p.from()));
            }
            if (p.to().isAfter(covered)) {
                covered = p.to();
            }
        }
        if (to.isAfter(covered)) {
            out.add(new Gap(covered, to));
        }
        return out;
    }

    /** I punti divisi in tratti contigui: il grafico li disegna staccati. */
    public static List<List<Point>> segments(List<Point> points) {
        List<List<Point>> out = new ArrayList<>();
        Instant end = null;
        for (Point p : points) {
            if (end == null || p.from().isAfter(end)) {
                out.add(new ArrayList<>());
            }
            out.getLast().add(p);
            end = p.to();
        }
        return out;
    }

    /** Vero se l'intervallo non è ancora chiuso: i suoi numeri sono incompleti. */
    public static boolean incomplete(Point point, Instant now) {
        return point.to().isAfter(now);
    }

    /** I momenti in cui cambia il piano più usato. Le righe sono in ordine di tempo. */
    public static List<PlanChange> planChanges(List<Use> uses) {
        List<PlanChange> out = new ArrayList<>();
        Long previous = null;
        for (int i = 0; i < uses.size();) {
            Use best = uses.get(i);
            int j = i + 1;
            for (; j < uses.size() && uses.get(j).at().equals(best.at()); j++) {
                if (uses.get(j).executions() > best.executions()) {
                    best = uses.get(j);
                }
            }
            if (previous != null && previous != best.plan()) {
                out.add(new PlanChange(best.at(), previous, best.plan()));
            }
            previous = best.plan();
            i = j;
        }
        return out;
    }
}
