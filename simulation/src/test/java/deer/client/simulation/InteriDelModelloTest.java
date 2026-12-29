package deer.client.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.sql.SqlFlavor;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Un intero del modello entra nel mondo com'è scritto, oppure la risposta non vale. */
class InteriDelModelloTest {
    private static final TableInfo TABLE = new TableInfo(new MetaNode(MetaKind.TABLE, "contatori", null, null, null,
            null, "", false), List.of(new ColumnDef("id", "INTEGER", Types.INTEGER, 0, 0, false, null, false, "", 1),
                    new ColumnDef("n", "DECIMAL(38)", Types.DECIMAL, 38, 0, true, null, false, "", 2)), List.of("id"),
            List.of(), List.of(), "");

    private final AtomicInteger requests = new AtomicInteger();

    private SimulationEngine engine(String rows) {
        return new SimulationEngine((schema, name) -> CompletableFuture.completedFuture(Optional.of(TABLE)),
                (system, user) -> {
                    requests.incrementAndGet();
                    return CompletableFuture.completedFuture("{\"tables\":{\"contatori\":" + rows + "}}");
                }, () -> new SimulationSettings("prova", 2, 1), SqlFlavor.SQLITE, "SQLite");
    }

    @Test
    void unInteroOltreISessantaquattroBitSiRichiede() {
        for (String row : List.of("{\"id\":9223372036854775808}", "{\"id\":\"-9223372036854775809\"}",
                "{\"id\":1,\"n\":1e19}")) {
            requests.set(0);
            try (SimulationEngine e = engine("[" + row + "]")) {
                Throwable failure = assertThrows(CompletionException.class, () -> e.execute(
                        "SELECT id FROM contatori").join()).getCause();
                assertInstanceOf(SimulationException.class, failure, row);
                assertTrue(failure.getMessage().contains("9223372036854775807"), failure.getMessage());
                assertEquals(2, requests.get(), row);
            }
        }
    }

    @Test
    void iLimitiDeiSessantaquattroBitRestanoEsatti() {
        try (SimulationEngine e = engine("[{\"id\":9223372036854775807},{\"id\":-9223372036854775808}]")) {
            assertEquals(List.of(List.of(Long.MIN_VALUE), List.of(Long.MAX_VALUE)), assertInstanceOf(
                    ExecutionResult.Rows.class, e.execute("SELECT id FROM contatori ORDER BY id").join()).rows());
        }
    }
}
