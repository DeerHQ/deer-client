package deer.client.driver.redis;

import deer.client.db.DatabaseException;
import java.util.List;

/**
 * Un comando Redis e la sua risposta, senza sapere come viaggia: in
 * produzione con Jedis ({@link JedisTransport}), nei test con un server
 * finto in memoria. Le risposte sono {@link String} (testo UTF-8),
 * {@link Long}, {@link List} o {@code null}.
 */
interface RedisTransport extends AutoCloseable {

    /**
     * Esegue il comando.
     *
     * @throws ReplyError se il server risponde con un errore
     * @throws DatabaseException se la connessione non va
     */
    Object call(List<String> command) throws DatabaseException;

    /** Conserva i byte originali del GET per riconoscere valori non testuali. */
    default Object get(String key) throws DatabaseException {
        return call(List.of("GET", key));
    }

    @Override
    void close();

    /** Il server ha risposto con un errore: la connessione resta buona. */
    final class ReplyError extends DatabaseException {
        private static final long serialVersionUID = 1L;

        ReplyError(String message) {
            super(message);
        }
    }
}
