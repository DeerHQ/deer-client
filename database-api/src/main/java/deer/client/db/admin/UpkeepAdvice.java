package deer.client.db.admin;

/** La proposta per un indice o una statistica, con il motivo. Accetta anche «non fare nulla». */
public final class UpkeepAdvice {
    private UpkeepAdvice() {}

    /** Che cosa fare. */
    public enum Action { LEAVE, REORGANIZE, REBUILD }

    /** Perché. */
    public enum Reason { DISABLED, SMALL, UNREAD, LOW, MODERATE, HIGH }

    /**
     * Le soglie, modificabili.
     *
     * @param minPages sotto queste pagine l'indice si lascia stare
     * @param minReads sotto queste letture l'indice si lascia stare
     * @param reorganizeAt frammentazione da cui riorganizzare
     * @param rebuildAt frammentazione da cui ricostruire
     */
    public record Thresholds(long minPages, long minReads, double reorganizeAt, double rebuildAt) {
        /** Le soglie di partenza. */
        public static final Thresholds DEFAULT = new Thresholds(1000, 1, 5, 30);
    }

    /** La proposta e il suo motivo. */
    public record Advice(Action action, Reason reason) {}

    public static Advice advise(Upkeep.IndexHealth index, Thresholds t) {
        if (index.disabled()) {
            return new Advice(Action.LEAVE, Reason.DISABLED);
        }
        if (index.pages() < t.minPages()) {
            return new Advice(Action.LEAVE, Reason.SMALL);
        }
        if (index.reads() < t.minReads()) {
            return new Advice(Action.LEAVE, Reason.UNREAD);
        }
        if (index.fragmentation() >= t.rebuildAt()) {
            return new Advice(Action.REBUILD, Reason.HIGH);
        }
        // Un heap si può solo ricostruire.
        if (index.fragmentation() >= t.reorganizeAt() && !index.heap()) {
            return new Advice(Action.REORGANIZE, Reason.MODERATE);
        }
        return new Advice(Action.LEAVE, Reason.LOW);
    }

    /** Vero se la statistica è vecchia: molte righe modificate, o modifiche e troppo tempo. */
    public static boolean stale(Upkeep.Statistic s, int percent, int days) {
        if (s.modifications() <= 0) {
            return false;
        }
        return s.ageDays() < 0 || s.ageDays() >= days || s.modifications() * 100 >= Math.max(1, s.rows()) * percent;
    }
}
