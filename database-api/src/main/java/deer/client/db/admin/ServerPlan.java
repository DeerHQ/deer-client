package deer.client.db.admin;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Un piano che il server conosce per una query, con lo stato e le misure. I
 * valori sono i testi del server: si mostrano e si annotano, non si calcolano.
 *
 * @param queryId l'identificatore della query nel server
 * @param planId l'identificatore del piano
 * @param forced vero se il server è vincolato a questo piano
 * @param origin chi l'ha fissato, con le parole del server
 * @param lastRun ultima esecuzione, {@code aaaa-mm-gg hh:mm:ss.sss}, o vuoto
 * @param executions esecuzioni misurate
 * @param durationMs durata media in millisecondi
 * @param cpuMs CPU media in millisecondi
 * @param reads letture logiche medie
 * @param failure perché il server non riesce ad applicarlo, o vuoto
 * @param query il testo della query
 */
public record ServerPlan(String queryId, String planId, boolean forced, String origin, String lastRun,
        String executions, String durationMs, String cpuMs, String reads, String failure, String query) {

    /** Una riga delle query di {@link PlanStore}, nell'ordine dei componenti. */
    public static ServerPlan of(List<String> row) {
        return new ServerPlan(at(row, 0), at(row, 1), "1".equals(at(row, 2)), at(row, 3), at(row, 4), at(row, 5),
                at(row, 6), at(row, 7), at(row, 8), at(row, 9), at(row, 10));
    }

    /** Il piano eseguito per ultimo fra quelli di una query: quello che il server usa davvero. */
    public static Optional<ServerPlan> lastExecuted(List<ServerPlan> plans, String queryId) {
        return plans.stream().filter(p -> p.queryId.equals(queryId) && !p.lastRun.isEmpty())
                .max(Comparator.comparing(ServerPlan::lastRun));
    }

    private static String at(List<String> row, int index) {
        return index < row.size() && row.get(index) != null ? row.get(index) : "";
    }
}
