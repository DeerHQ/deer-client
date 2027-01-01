package deer.client.db.advisor;

/**
 * Un avviso che il motore scrive accanto a un passo del piano.
 *
 * @param kind il tipo di avviso
 * @param detail ciò che lo sostiene, come lo scrive il motore
 */
public record PlanWarning(Kind kind, String detail) {
    /** I tipi di avviso. */
    public enum Kind {
        /** Una conversione di tipo che pesa sulla stima o impedisce di usare un indice. */
        IMPLICIT_CONVERSION,
        /** Colonne senza statistiche. */
        MISSING_STATISTICS,
        /** Un confronto (join o raggruppamento) finito su disco. */
        SPILL
    }

    /** Normalizza il testo mancante. */
    public PlanWarning {
        detail = detail == null ? "" : detail;
    }
}
