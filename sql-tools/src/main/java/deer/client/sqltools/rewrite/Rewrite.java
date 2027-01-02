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
        NOT_IN_TO_NOT_EXISTS,
        /** {@code IN (SELECT …)}, condizione intera del {@code WHERE}, diventa {@code EXISTS}. */
        IN_TO_EXISTS,
        /** {@code IN (SELECT …)} diventa un {@code JOIN} sui valori distinti della sottoquery. */
        IN_TO_JOIN,
        /** {@code EXISTS} legato da un'uguaglianza diventa {@code IN}. */
        EXISTS_TO_IN,
        /** {@code a OR b} diventa due rami in {@code UNION ALL}, senza righe ripetute. */
        OR_TO_UNION_ALL,
        SCALAR_TO_JOIN;

        /** Vero se il risultato è lo stesso con qualunque dato, {@code NULL} e doppioni compresi. */
        public boolean certain() {
            return this != NOT_IN_TO_NOT_EXISTS;
        }
    }

    /** La query con questa riscrittura applicata. */
    public String apply(String sql) {
        return sql.substring(0, start) + replacement + sql.substring(end);
    }
}
