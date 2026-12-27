package deer.client.db.nosql;

import deer.client.db.DatabaseException;

/** Una connessione aperta a un motore non SQL. Si usa da un thread alla volta, mai da quello dell'interfaccia. */
public interface NoSqlConnection extends AutoCloseable {

    /** La versione del server, per l'intestazione dello spazio di lavoro. */
    String serverVersion() throws DatabaseException;

    /** Vero se la connessione rifiuta le scritture (profilo o policy in sola lettura). */
    boolean readOnly();

    @Override
    void close();
}
