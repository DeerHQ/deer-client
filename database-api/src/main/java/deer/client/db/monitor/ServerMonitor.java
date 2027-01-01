package deer.client.db.monitor;

import java.util.List;
import java.util.Optional;

/**
 * Ciò che un motore sa dire del proprio server. Tutte le query sono di sola
 * lettura e del plugin; gli identificatori sono neutri, e i testi li mette
 * l'interfaccia.
 */
public interface ServerMonitor {

    /** Un motore di cui non si sa leggere niente. */
    ServerMonitor NONE = new ServerMonitor() {};

    /** Perché una connessione non si apre. */
    enum State {
        OK, DOWN, SERVICE_UNAVAILABLE, PASSWORD_EXPIRED, LOGIN_REFUSED, ERROR
    }

    /**
     * Un numero del quadro.
     *
     * @param id identificatore neutro, per esempio {@code sessions_active}
     * @param sql una riga con una colonna
     * @param counter vero se è un totale che cresce dall'avvio: si mostra al secondo
     * @param permission il permesso che serve
     */
    record Indicator(String id, String sql, boolean counter, String permission) {}

    /**
     * Un controllo di salute: ogni riga restituita è un problema, con
     * l'oggetto nella prima colonna e il valore letto nella seconda. Nessuna
     * riga: superato.
     */
    record Check(String id, String area, String sql, String permission) {}

    /** Un elenco pronto: rapporto, parametri o confronto. La prima colonna è la chiave. */
    record Report(String id, String sql, String permission) {}

    /**
     * Un registro del server. Le colonne sono momento, origine o gravità e
     * messaggio; con una colonna sola è il testo intero del file.
     *
     * @param id {@code server} o {@code jobs}
     * @param sql la query; {@code {archive}} è il numero dell'archivio, 0 quello aperto
     * @param archives quanti archivi precedenti si possono chiedere
     * @param rotate l'istruzione che apre un archivio nuovo, se il motore la ha
     */
    record ErrorLog(String id, String sql, int archives, Optional<String> rotate, String permission) {}

    default List<Indicator> indicators() {
        return List.of();
    }

    /** Le attese: categoria, millisecondi, momento dell'avvio del server. */
    default Optional<Report> waits() {
        return Optional.empty();
    }

    /**
     * Vero se il motore non accumula le attese: {@link #waits} dà allora le
     * sessioni che aspettano adesso, e l'interfaccia le somma sull'intervallo.
     */
    default boolean sampledWaits() {
        return false;
    }

    default List<Check> checks() {
        return List.of();
    }

    /** I parametri: nome, valore, {@code 1} se diverso dal predefinito. */
    default List<Report> parameters() {
        return List.of();
    }

    default List<Report> reports() {
        return List.of();
    }

    /** Spazio, utenti e ruoli, per il confronto fra due server: chiave e valore. */
    default List<Report> comparisons() {
        return List.of();
    }

    default List<ErrorLog> errorLogs() {
        return List.of();
    }

    /** Lo stato dell'istanza, una riga e una colonna, dove il motore lo distingue. */
    default Optional<Report> instanceStatus() {
        return Optional.empty();
    }

    /** Classifica l'errore di un'apertura fallita. */
    default State classify(String sqlState, int vendorCode) {
        if (sqlState == null) {
            return State.ERROR;
        }
        if (sqlState.startsWith("08")) {
            return State.DOWN;
        }
        return sqlState.startsWith("28") ? State.LOGIN_REFUSED : State.ERROR;
    }
}
