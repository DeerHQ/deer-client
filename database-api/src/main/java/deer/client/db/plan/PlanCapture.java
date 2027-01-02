package deer.client.db.plan;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * Come un motore raccoglie il piano misurato insieme all'esecuzione normale: un'impostazione di sessione,
 * accesa prima dell'istruzione e spenta dopo. I piani, uno per ogni istruzione eseguita anche interna a una
 * procedura, arrivano come risultati in più, oppure si leggono dopo con {@link #start}.
 */
public interface PlanCapture {
    /** L'istruzione che accende la raccolta. */
    String enable();

    /** L'istruzione che la spegne. */
    String disable();

    /** Una query che dà 1 se l'utente può leggere i piani del database corrente. */
    String permissionQuery();

    /** Il nome del permesso che serve. */
    String permission();

    /**
     * @param labels le colonne di un risultato
     * @return vero se è un piano aggiunto dalla raccolta
     */
    boolean isPlan(List<String> labels);

    /** Le colonne e le righe di un piano letto dopo l'istruzione. */
    record Table(List<String> labels, List<List<Object>> rows) {}

    /** I piani delle istruzioni eseguite da quando la lettura è stata preparata. */
    interface Reading {
        List<Table> read() throws SQLException;
    }

    /** Il nome di un piano nell'elenco; {@code millis} e {@code rows} possono mancare. */
    record Summary(Double millis, Long rows, String statement) {}

    /** Prima dell'istruzione, per i motori che non aggiungono i piani ai risultati. */
    default Reading start(Connection connection) throws SQLException {
        return List::of;
    }

    /** Il riassunto di un piano; vuoto dove lo si ricava dal testo del piano stesso. */
    default Optional<Summary> summary(List<String> labels, List<List<Object>> rows) {
        return Optional.empty();
    }
}
