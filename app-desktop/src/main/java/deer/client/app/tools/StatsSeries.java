package deer.client.app.tools;

/**
 * Trasforma le letture della query delle statistiche (un valore istantaneo e
 * due contatori cumulativi) nei punti della dashboard: le sessioni così come
 * sono, transazioni e letture al secondo come differenza tra due letture.
 */
final class StatsSeries {
    /** Un punto: sessioni, transazioni al secondo, letture al secondo; NaN dove non si sa ancora. */
    record Point(double sessions, double transactionsPerSecond, double readsPerSecond) {}

    private double lastTx = Double.NaN;
    private double lastReads = Double.NaN;
    private long lastNanos;

    /**
     * Una lettura.
     *
     * @param sessions sessioni attive
     * @param transactions transazioni dall'avvio del server
     * @param reads letture dall'avvio del server
     * @param nanos l'istante della lettura, da {@link System#nanoTime()}
     */
    Point add(double sessions, double transactions, double reads, long nanos) {
        double seconds = (nanos - lastNanos) / 1e9;
        double tx = rate(transactions, lastTx, seconds);
        double rd = rate(reads, lastReads, seconds);
        lastTx = transactions;
        lastReads = reads;
        lastNanos = nanos;
        return new Point(sessions, tx, rd);
    }

    private static double rate(double now, double before, double seconds) {
        if (Double.isNaN(before) || Double.isNaN(now) || seconds <= 0) {
            return Double.NaN;
        }
        // Un contatore che torna indietro (server riavviato) ricomincia da capo.
        return now < before ? Double.NaN : (now - before) / seconds;
    }

    /** Un valore numerico letto come testo; NaN se manca o non è un numero. */
    static double number(String text) {
        if (text == null || text.isBlank()) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(text.strip());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
