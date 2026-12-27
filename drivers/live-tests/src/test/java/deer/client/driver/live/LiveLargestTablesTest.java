package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.engine.ExecutionOptions;
import deer.client.engine.DatabaseSession;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Le tabelle più grandi delle dashboard: in ordine, con quelle di dimensione ignota in fondo. */
@Tag(LiveEngine.TAG)
class LiveLargestTablesTest {
    private static final String BIG = "dc_spazio_grande";
    private static final String NEW = "dc_spazio_nuova";

    @Test
    void leTabellePiuGrandiSonoInOrdine() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            assumeTrue(s.plugin().tableStatsQuery().isPresent(), engine.id() + ": nessuna statistica nel catalogo");
            LiveEngine.attempt(s, "DROP TABLE " + BIG);
            LiveEngine.attempt(s, "DROP TABLE " + NEW);
            try {
                s.execute(engine.ddl("CREATE TABLE " + BIG + " (id INTEGER PRIMARY KEY)"), ExecutionOptions.DEFAULT)
                        .join();
                // Mai analizzata: PostgreSQL non ne sa le righe.
                s.execute(engine.ddl("CREATE TABLE " + NEW + " (id INTEGER PRIMARY KEY)"), ExecutionOptions.DEFAULT)
                        .join();
                inOrder(s, s.plugin().biggestTablesQuery(10), 3);
                inOrder(s, s.plugin().largestTablesQuery(10), 2);
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + BIG);
                LiveEngine.attempt(s, "DROP TABLE " + NEW);
            }
        }
    }

    private static void inOrder(DatabaseSession s, Optional<String> query, int column) {
        List<List<Object>> rows = LiveEngine.rows(s, query.orElseThrow());
        assertTrue(!rows.isEmpty() && rows.size() <= 10, rows.toString());
        List<Double> values = new ArrayList<>();
        for (List<Object> row : rows) {
            values.add(row.get(column) == null ? -1 : Double.parseDouble(row.get(column).toString()));
        }
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Collections.reverseOrder());
        assertEquals(sorted, values, rows.toString());
    }
}
