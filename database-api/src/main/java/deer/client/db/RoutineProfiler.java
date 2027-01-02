package deer.client.db;

import deer.client.db.debug.RoutineDebugger.Check;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * Profilo delle routine e suite di test che il motore ha già. Nulla si installa: se manca un componente
 * o un permesso, {@link Check} dice quale e porta lo script per chi amministra.
 */
public interface RoutineProfiler {

    /** La chiamata da misurare: la esegue chi chiama, mentre il profilo è acceso. */
    interface Body {
        void run() throws SQLException;
    }

    /** Una riga eseguibile; zero esecuzioni se non è mai passata. */
    record Line(String unit, int line, long calls, long nanos, String text) {}

    /** Un nodo dell'albero delle chiamate: tempo proprio e totale, in microsecondi. */
    record CallNode(String name, long calls, long selfMicros, long totalMicros, List<CallNode> children) {}

    /** L'esito di una suite, con il rapporto del motore e i conteggi che riporta. */
    record SuiteResult(String report, int tests, int failed, int errored, int disabled) {}

    Check checkLines(Connection c) throws SQLException;

    Check checkCalls(Connection c) throws SQLException;

    Check checkSuites(Connection c) throws SQLException;

    /** Il tempo di ogni riga; la transazione della chiamata viene annullata. */
    List<Line> lines(Connection c, Body body) throws SQLException;

    /** Le radici dell'albero delle chiamate; la transazione della chiamata viene annullata. */
    List<CallNode> calls(Connection c, Body body) throws SQLException;

    /** Le suite presenti nello schema della connessione, come percorsi da passare a {@link #run}. */
    List<String> suites(Connection c) throws SQLException;

    SuiteResult run(Connection c, String suite) throws SQLException;
}
