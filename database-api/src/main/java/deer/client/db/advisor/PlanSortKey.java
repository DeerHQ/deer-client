package deer.client.db.advisor;

/**
 * Una chiave di un ordinamento del piano.
 *
 * @param alias l'alias (o il nome) della tabella, vuoto se il piano non lo dice
 * @param column la colonna, vuota se si ordina per un'espressione
 * @param descending vero se l'ordine è decrescente
 */
public record PlanSortKey(String alias, String column, boolean descending) {
    /** Normalizza i testi mancanti. */
    public PlanSortKey {
        alias = alias == null ? "" : alias;
        column = column == null ? "" : column;
    }
}
