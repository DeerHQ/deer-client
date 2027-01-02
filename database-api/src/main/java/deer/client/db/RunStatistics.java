package deer.client.db;

import deer.client.db.plan.PlanNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Le misure della propria sessione, la traccia e i piani rimasti in memoria. Ciò che un motore non dà
 * semplicemente manca: mai zero al posto di un dato che non c'è.
 */
public interface RunStatistics {

    enum Metric { CPU_MS, LOGICAL_READS, PHYSICAL_READS, REDO_BYTES, SORTS, ROUNDTRIPS, BYTES_SENT, BYTES_RECEIVED }

    /** Le letture di una tabella, come le dichiara il server. */
    record TableReads(String table, long logical, long physical) {}

    /** Un'istruzione ancora in memoria sul server. */
    record CachedStatement(String id, int child, String text) {}

    /** Il permesso da nominare quando le misure non si leggono. */
    String permission();

    /** I contatori cumulativi della sessione. */
    Map<Metric, Long> read(Connection c) throws SQLException;

    /** Le istruzioni di sessione che accendono le misure per tabella. */
    default List<String> begin() {
        return List.of();
    }

    /** Quelle che riportano la sessione com'era. */
    default List<String> end() {
        return List.of();
    }

    default List<TableReads> tableReads(List<String> messages) {
        return new ArrayList<>();
    }

    /** Vero se si può accendere la traccia della propria sessione. */
    default boolean traces() {
        return false;
    }

    default void startTrace(Connection c) throws SQLException {
        throw new SQLException("Traccia non disponibile");
    }

    default void stopTrace(Connection c) throws SQLException {}

    /** Dove il server scrive il file della traccia; {@code ""} se non si può sapere. */
    default String traceFile(Connection c) throws SQLException {
        return "";
    }

    /** Vero se si possono leggere i piani delle istruzioni in memoria, senza rieseguirle. */
    default boolean cachesPlans() {
        return false;
    }

    default List<CachedStatement> cached(Connection c, String search) throws SQLException {
        return List.of();
    }

    default List<PlanNode> cachedPlan(Connection c, CachedStatement statement) throws SQLException {
        return List.of();
    }
}
