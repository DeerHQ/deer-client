package deer.client.analysis.monitor;

/** Da un totale che cresce al valore al secondo; mai negativo, anche dopo un riavvio. */
public final class CounterRate {
    private double previous = Double.NaN;
    private long at;

    /** Il valore al secondo, o {@code NaN} alla prima lettura e dopo un riavvio. */
    public double add(double total, long nanos) {
        double rate = Double.NaN;
        if (!Double.isNaN(previous) && total >= previous && nanos > at) {
            rate = (total - previous) / ((nanos - at) / 1e9);
        }
        previous = total;
        at = nanos;
        return rate;
    }
}
