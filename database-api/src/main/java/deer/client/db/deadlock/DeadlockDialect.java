package deer.client.db.deadlock;

import deer.client.core.Explanation;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * Come un motore conserva e scrive i suoi deadlock. Legge soltanto: nessun
 * metodo modifica il server.
 */
public interface DeadlockDialect {

    /**
     * I rapporti che il server conserva ancora, dal più recente. Il server ne
     * tiene solo gli ultimi.
     *
     * @throws SQLException se non si leggono, per esempio per i permessi
     */
    List<String> read(Connection connection) throws SQLException;

    /** Quale permesso serve per leggerli, quando {@link #read} fallisce. */
    Explanation permissionHelp();

    /**
     * I deadlock di un rapporto, letto dal server o da un file. Non apre
     * risorse esterne.
     *
     * @throws deer.client.core.ExplainedArgumentException se il testo è rovinato o non è un rapporto
     */
    List<DeadlockReport> parse(String document);

    /**
     * Il rapporto con i nomi di tabelle e indici al posto degli
     * identificativi, dove l'oggetto c'è ancora e i permessi lo consentono;
     * ciò che non si traduce resta, con il motivo in
     * {@link DeadlockReport.Resource#unresolved()}.
     */
    List<DeadlockReport> resolve(Connection connection, List<DeadlockReport> reports);
}
