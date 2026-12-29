package deer.client.db;

import java.sql.SQLException;
import java.util.List;

/**
 * Le righe di una tabella scritte con il comando di caricamento del motore
 * invece che con {@code INSERT} ({@link DatabasePlugin#bulkInsert}). Il
 * risultato è quello dell'{@code INSERT}: stessi valori, stessi vincoli,
 * dentro la transazione aperta sulla connessione.
 *
 * <p>Finché non si chiama {@link #finish()} o {@link #close()} la connessione
 * non può fare altro. I metodi si chiamano dal thread della sessione, tranne
 * {@link #cancel()}.
 */
public interface BulkInsert extends AutoCloseable {

    /**
     * Scrive una riga. I valori sono quelli che andrebbero a un
     * {@link java.sql.PreparedStatement}, uno per colonna.
     *
     * @return falso se un valore non si può scrivere così con la certezza di
     *     ottenere ciò che scriverebbe l'{@code INSERT}: la riga non è stata
     *     scritta, e chi chiama la inserisce dopo {@link #finish()}
     */
    boolean row(List<Object> values) throws SQLException;

    /**
     * Finisce il caricamento: gli errori del server che mancavano escono qui.
     *
     * @return le righe che il server dice di aver inserito, che possono essere meno di quelle inviate; -1 se non
     *     lo dice
     */
    long finish() throws SQLException;

    /** Chiede al server di fermarsi. Si chiama da qualunque thread; il caricamento esce con un errore. */
    void cancel() throws SQLException;

    /** Dopo {@link #finish()} non fa nulla; prima, abbandona il caricamento. La transazione resta da annullare. */
    @Override
    void close();
}
