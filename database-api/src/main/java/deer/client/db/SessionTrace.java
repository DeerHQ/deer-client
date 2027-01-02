package deer.client.db;

import deer.client.db.admin.AdminStatement;
import java.util.List;

/**
 * La traccia di una sessione e le istruzioni che esegue man mano. L'identificatore è quello di
 * {@link ServerActivity#sessionsSql()}; chi scrive SQL non lo esegue.
 */
public interface SessionTrace {

    /** Accende la traccia; {@code binds} registra anche i valori, che possono essere dati personali. */
    List<AdminStatement> start(String sessionId, boolean waits, boolean binds);

    List<AdminStatement> stop(String sessionId);

    /** Gli identificatori, nella prima colonna, delle sessioni con la traccia accesa. */
    String tracedSql();

    /** Il nome del file di traccia della sessione, nella prima colonna. */
    String fileSql(String sessionId);

    /** Le righe del file, dove il server le offre in una vista. */
    String contentSql(String file);

    /** Istruzione precedente e in corso: inizio, chiave dell'esecuzione, testo. */
    String followSql(String sessionId);

    /** I permessi da mostrare se una lettura fallisce. */
    String permissions();
}
