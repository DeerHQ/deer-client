package deer.client.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Un'istruzione parametrizzata: il testo con i segnaposto {@code ?} e i
 * valori, nell'ordine. I valori non finiscono mai nel testo dell'istruzione.
 *
 * @param sql istruzione con segnaposto
 * @param params valori; possono essere {@code null} o {@link Typed}
 */
public record BoundStatement(String sql, List<Object> params) {

    /** Copia i parametri, che possono contenere {@code null}. */
    public BoundStatement {
        params = Collections.unmodifiableList(new ArrayList<>(params));
    }

    /**
     * Un valore con il tipo della colonna di destinazione, quando il driver
     * ne ha bisogno: per un {@code NULL} e per una stringa diretta a una
     * colonna di tipo {@link java.sql.Types#OTHER}, come {@code uuid} o
     * {@code jsonb} in PostgreSQL.
     *
     * @param value il valore, anche {@code null}
     * @param jdbcType tipo {@link java.sql.Types} della colonna
     * @param typeName nome del tipo nel database
     */
    public record Typed(Object value, int jdbcType, String typeName) {}
}
