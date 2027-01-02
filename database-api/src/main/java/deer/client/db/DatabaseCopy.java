package deer.client.db;

import deer.client.db.admin.AdminStatement;
import deer.client.db.jobs.ServerJob;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * Quello che serve, oltre agli oggetti e ai dati, per rifare un database su un altro server. Le istruzioni si
 * mostrano tutte prima di eseguirle. Nessuna porta una password in chiaro: si copia l'impronta dove il server
 * la dà, altrimenti resta un commento con un segnaposto, da completare a mano.
 */
public interface DatabaseCopy {

    /** Ciò che si scrive al posto di una password che il server non dà. */
    String PLACEHOLDER = "<password>";

    /** Il catalogo con cui qualificare le tabelle di destinazione; {@code null} se non serve. */
    default String targetCatalog(String database) {
        return null;
    }

    /** Crea, se mancano, il database e gli schemi, e sceglie il database. */
    default List<String> prepare(String database, List<String> schemas) {
        return List.of();
    }

    /** Gli accessi del server di chi usa il database, letti dall'origine. */
    List<AdminStatement> accounts(Connection connection, String database, List<String> schemas) throws SQLException;

    /** Utenti, ruoli e appartenenze del database, letti dall'origine. */
    List<AdminStatement> users(Connection connection, String database, List<String> schemas) throws SQLException;

    /** Vero se il job lavora sul database o sugli schemi copiati. */
    default boolean concerns(ServerJob job, String script, String database, List<String> schemas) {
        return false;
    }
}
