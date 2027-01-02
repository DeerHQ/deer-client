package deer.client.db.advisor;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * La prova di un indice vero, che però solo la sessione che lo prova può usare
 * (ADR 0047). Il plugin scrive le istruzioni; chi le esegue, e le toglie in ogni
 * caso, è il motore dell'applicazione.
 */
public interface InvisibleIndexes {

    /** Il prefisso del nome di ogni indice di prova. */
    String PREFIX = "DC_PROVA_";

    /**
     * Le istruzioni di una prova.
     *
     * @param index il nome dell'indice, nuovo a ogni preparazione
     * @param online vero se la creazione non ferma le scritture sulla tabella
     * @param bytes lo spazio stimato, {@code -1} se non si sa
     * @param setup da eseguire sulla connessione della prova prima di tutto
     * @param create crea l'indice, invisibile
     * @param use fa usare gli indici invisibili alla sola connessione della prova
     * @param drop toglie l'indice
     */
    record Trial(String index, boolean online, long bytes, String setup, String create, String use, String drop) {}

    /** Un indice di prova rimasto nel database, con l'istruzione che lo toglie. */
    record Leftover(String owner, String index, String drop) {}

    /**
     * Prepara la prova senza creare niente e senza lasciare una transazione aperta.
     *
     * @param createIndexSql l'istruzione dell'indice proposto
     * @throws SQLException se l'istruzione non è di un indice che si possa provare
     */
    Trial prepare(Connection connection, String createIndexSql) throws SQLException;

    /** Gli indici di prova dell'utente collegato rimasti nel database. */
    List<Leftover> leftovers(Connection connection) throws SQLException;

    /** Vero se l'errore di {@link Trial#drop()} dice che l'indice non c'è. */
    boolean isMissingIndex(SQLException e);
}
