package deer.client.db.events;

import deer.client.core.Explanation;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * Le sessioni di eventi di un motore: registrano sul server ciò che arriva da
 * tutte le applicazioni. Chi legge riceve dati; le istruzioni che modificano
 * sono solo testo, che l'applicazione mostra e fa confermare prima di eseguire.
 */
public interface EventSessions {
    /** Il prefisso delle sessioni create dall'applicazione: così si riconoscono se restano accese. */
    String OWN_PREFIX = "deer_client_";

    /** I modelli dell'avvio rapido. */
    enum Template { SLOW_QUERIES, ERRORS, BLOCKING, ONE_SESSION }

    /**
     * La forma adatta a questo server, per i servizi che hanno le sessioni di eventi per database e
     * non per server; chi la riceve la usa per tutto, anche per le istruzioni.
     */
    default EventSessions forServer(Connection connection) throws SQLException {
        return this;
    }

    /** Perché qui non si può registrare (permessi, edizione), o vuoto. */
    Optional<Explanation> problem(Connection connection) throws SQLException;

    List<SessionInfo> sessions(Connection connection) throws SQLException;

    /** Gli eventi che il server offre, come {@code pacchetto.nome}. */
    List<String> availableEvents(Connection connection) throws SQLException;

    /** I campi che si possono aggiungere a ogni evento, come {@code pacchetto.nome}. */
    List<String> availableActions(Connection connection) throws SQLException;

    SessionSpec definition(Connection connection, String name) throws SQLException;

    /**
     * La definizione di un modello.
     *
     * @param sessionId la sessione da seguire, per {@link Template#ONE_SESSION}
     * @param minMillis la durata minima, per {@link Template#SLOW_QUERIES}
     */
    SessionSpec template(Template template, String name, int sessionId, long minMillis, Limits limits);

    /** La destinazione in memoria o su file, con i limiti dati. */
    TargetSpec target(boolean file, String sessionName, Limits limits);

    /** Il filtro di un evento dai campi del modulo; vuoto se non si filtra. */
    String predicate(String sessionId, String minMillis, String database, String other);

    String createSql(SessionSpec spec);

    String startSql(String name);

    String stopSql(String name);

    String dropSql(String name);

    /** Vero se l'evento pesa sul server: lo si dice prima di avviare. */
    boolean heavy(String event);

    /** Ciò che la destinazione di una sessione ha raccolto, al più {@code max} eventi (gli ultimi). */
    Capture read(Connection connection, String name, int max) throws SQLException;

    /** Un file di eventi che sta sul server, letto dal server. */
    Capture readFile(Connection connection, String path, int max) throws SQLException;
}
