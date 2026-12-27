package deer.client.db.advisor;

/**
 * Una condizione di un passo del piano, ridotta a ciò che serve per proporre
 * un indice: su quale colonna e di che tipo.
 *
 * @param alias l'alias (o il nome) della tabella della colonna, vuoto se il piano non lo dice
 * @param column la colonna, vuota se la condizione non è su una colonna sola
 *     (un'espressione, una funzione, un {@code OR})
 * @param kind il tipo di confronto
 */
public record PlanPredicate(String alias, String column, Kind kind) {

    /** I tipi di confronto. */
    public enum Kind {
        /** Uguaglianza con un valore o con la colonna di un'altra tabella: la colonna va all'inizio dell'indice. */
        EQUALITY,
        /** Un intervallo ({@code <}, {@code >}, {@code BETWEEN}): la colonna va dopo quelle di uguaglianza. */
        RANGE,
        /** Qualcosa che un indice semplice sulle colonne non aiuta. */
        OTHER
    }

    /** Normalizza i testi mancanti. */
    public PlanPredicate {
        alias = alias == null ? "" : alias;
        column = column == null ? "" : column;
    }

    /** Una condizione che un indice sulle colonne non aiuta. */
    public static PlanPredicate other() {
        return new PlanPredicate("", "", Kind.OTHER);
    }
}
