package deer.client.db.admin;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * Avvio e arresto dell'istanza. Servono una connessione amministrativa tutta loro: quella
 * preliminare è l'unica che un'istanza spenta accetta.
 */
public interface InstancePower {

    /** Come si arresta. */
    enum Mode {
        /** Aspetta che le transazioni aperte finiscano. */
        TRANSACTIONAL,
        /** Annulla le transazioni e chiude le sessioni. */
        IMMEDIATE
    }

    /** Le proprietà del driver per collegarsi a un'istanza spenta. */
    Map<String, String> preliminaryProperties();

    /** Le sessioni e le transazioni che l'arresto interrompe: una riga per sessione. */
    String affectedSql();

    /** Ciò che l'avvio esegue, da mostrare prima. */
    List<String> startupSteps();

    /** Ciò che l'arresto esegue, da mostrare prima. */
    List<String> shutdownSteps(Mode mode);

    /** Avvia l'istanza sulla connessione preliminare. */
    void startup(Connection preliminary) throws SQLException;

    /** Monta e apre il database, su una connessione amministrativa nuova. */
    void open(Connection connection) throws SQLException;

    /** Chiude, smonta e arresta, su una connessione amministrativa. */
    void shutdown(Connection connection, Mode mode) throws SQLException;
}
