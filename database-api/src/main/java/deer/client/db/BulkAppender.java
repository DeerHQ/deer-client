package deer.client.db;

import java.sql.SQLException;
import java.util.List;

/**
 * Scrive righe in blocco in una tabella di un {@link DataFileEngine}, senza
 * istruzioni SQL. Le righe scritte diventano visibili a {@link #close()}.
 */
public interface BulkAppender extends AutoCloseable {

    /**
     * Aggiunge una riga.
     *
     * @param values un valore per colonna, nell'ordine della tabella; {@code null} è NULL.
     *     Numeri, booleani, date e ore di {@code java.time} e {@code java.sql} si
     *     convertono nel tipo della colonna; un testo si legge secondo il tipo della colonna
     * @throws SQLException se un valore non si converte o la scrittura non riesce
     * @throws IllegalArgumentException se i valori non sono tanti quante le colonne
     */
    void row(List<Object> values) throws SQLException;

    /**
     * Le righe aggiunte fin qui.
     *
     * @return il numero di righe
     */
    long rows();

    /** Scrive le righe rimaste e chiude. */
    @Override
    void close() throws SQLException;
}
