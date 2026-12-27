package deer.client.sqltools.rewrite;

/**
 * Una riscrittura proposta per un pezzo di una query.
 *
 * @param kind il tipo di riscrittura
 * @param start il primo carattere del pezzo da sostituire
 * @param end la posizione dopo l'ultimo carattere del pezzo
 * @param replacement il testo proposto al suo posto
 */
public record Rewrite(Kind kind, int start, int end, String replacement) {

    /** I tipi di riscrittura. */
    public enum Kind {
        /**
         * {@code x NOT IN (SELECT y …)} diventa {@code NOT EXISTS (SELECT 1 … WHERE y = x)}.
         * I due dicono la stessa cosa solo se né {@code x} né {@code y} sono
         * mai {@code NULL}: con un {@code NULL} tra le {@code y},
         * {@code NOT IN} non restituisce nessuna riga.
         */
        NOT_IN_TO_NOT_EXISTS
    }

    /** La query con questa riscrittura applicata. */
    public String apply(String sql) {
        return sql.substring(0, start) + replacement + sql.substring(end);
    }
}
