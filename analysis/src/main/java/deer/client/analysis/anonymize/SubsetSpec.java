package deer.client.analysis.anonymize;

/**
 * Quale sottoinsieme prendere: le righe di una tabella di partenza che
 * rispettano un filtro, le righe che puntano (sempre) e, se si vuole, le
 * righe figlie che puntano a loro, fino a una profondità e con un limite per
 * relazione.
 *
 * @param start la tabella di partenza
 * @param filter la condizione SQL dopo {@code WHERE}, vuota per tutte le righe
 * @param startLimit il massimo di righe della tabella di partenza, 0 per tutte
 * @param children vero per prendere anche le righe figlie
 * @param childDepth quanti livelli di figlie, almeno 1 con {@code children}
 * @param childLimit il massimo di righe figlie per relazione, 0 senza limite
 * @param maxRows il massimo di righe in tutto: oltre, la copia si ferma con un errore
 */
public record SubsetSpec(TableId start, String filter, int startLimit, boolean children, int childDepth,
        int childLimit, int maxRows) {
    /** Il tetto predefinito di righe in tutto. */
    public static final int DEFAULT_MAX_ROWS = 200_000;

    /** Normalizza il filtro e i limiti. */
    public SubsetSpec {
        if (start == null) {
            throw new IllegalArgumentException("Manca la tabella di partenza");
        }
        filter = filter == null ? "" : filter.strip();
        startLimit = Math.max(0, startLimit);
        childDepth = children ? Math.max(1, childDepth) : 0;
        childLimit = Math.max(0, childLimit);
        maxRows = maxRows <= 0 ? DEFAULT_MAX_ROWS : maxRows;
    }
}
