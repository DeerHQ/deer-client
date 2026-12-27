package deer.client.db.nosql;

import deer.client.db.DatabaseException;
import java.util.List;

/**
 * Un archivio chiave-valore. Le chiavi si elencano solo a pagine
 * ({@link #scan}), mai tutte insieme. Le scritture passano da {@link #apply}
 * e {@link #execute}, che una connessione in sola lettura rifiuta con
 * {@link NoSqlReadOnlyException}.
 */
public interface KeyValueStore extends NoSqlConnection {

    KeyValueDialect dialect();

    /** Quante chiavi ha il database scelto. */
    long size() throws DatabaseException;

    /**
     * Una pagina della scansione delle chiavi che corrispondono al modello.
     *
     * @param pattern il modello, con {@code *} e {@code ?}
     * @param cursor il cursore della pagina prima, vuoto per cominciare
     * @param batch quante chiavi chiedere al server per pagina (un suggerimento)
     */
    ScanPage scan(String pattern, String cursor, int batch) throws DatabaseException;

    KeyInfo describe(String key) throws DatabaseException;

    /** Il valore, fino a {@code limit} elementi. */
    KeyValue read(String key, int limit) throws DatabaseException;

    /** Esegue una modifica già mostrata e confermata. */
    void apply(KeyEdit edit) throws DatabaseException;

    /**
     * Esegue un comando della console, già classificato e confermato. Un
     * comando che non legge soltanto, su una connessione in sola lettura,
     * lancia {@link NoSqlReadOnlyException}.
     */
    ConsoleReply execute(List<String> command) throws DatabaseException;
}
