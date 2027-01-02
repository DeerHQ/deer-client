package deer.client.db.admin;

import java.util.List;

/**
 * Un piano di manutenzione: i passi nell'ordine scelto, le soglie, il limite
 * di tempo e gli oggetti da lasciare fuori.
 *
 * @param steps i passi, nell'ordine
 * @param thresholds quando un indice si tocca
 * @param stalePercent percento di righe modificate oltre cui una statistica è vecchia
 * @param staleDays giorni oltre cui una statistica con modifiche è vecchia
 * @param minutes limite di tempo, 0 per nessuno
 * @param excluded modelli {@code schema.tabella}, con {@code %} come in LIKE
 * @param historyDays giorni di storia di backup e job da tenere
 */
public record MaintenancePlan(List<Step> steps, UpkeepAdvice.Thresholds thresholds, int stalePercent,
        int staleDays, int minutes, List<String> excluded, int historyDays) {
    /** Che cosa può fare un piano. */
    public enum Step { BACKUP, INDEXES, STATISTICS, CHECK, HISTORY }

    /** Copia le liste e toglie i modelli vuoti. */
    public MaintenancePlan {
        steps = List.copyOf(steps);
        excluded = excluded == null ? List.of()
                : excluded.stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
        minutes = Math.max(0, minutes);
        historyDays = Math.max(1, historyDays);
    }
}
