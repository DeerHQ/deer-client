package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * Le stime delle righe di una tabella si tengono per poco e si buttano dopo
 * ogni modifica dell'editor.
 */
class EstimateCacheTest {
    private static final MetaNode T = new MetaNode(MetaKind.TABLE, "T", null, "PUBLIC", null, null, "", false);

    private static DatabaseSession session(String name) throws Exception {
        ConnectionProfile p = new ConnectionProfile("e", "stime", "h2", "", 0, name, "sa", "", Map.of(),
                Environment.DEV, "", false, true, false);
        String url = "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1";
        Connection main = DriverManager.getConnection(url, "sa", "");
        return new DatabaseSession(p, PluginRegistry.load().byId("h2").orElseThrow(), main,
                () -> {
                    try {
                        return DriverManager.getConnection(url, "sa", "");
                    } catch (java.sql.SQLException e) {
                        throw deer.client.db.DatabaseException.of(e);
                    }
                });
    }

    /** Scrive righe da un'altra connessione: l'editor non lo sa, la stima tenuta resta. */
    private static void insertAside(String name, int rows) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1", "sa", "");
                Statement st = c.createStatement()) {
            st.execute("INSERT INTO t SELECT x FROM SYSTEM_RANGE(1000, " + (999 + rows) + ")");
        }
    }

    @Test
    void unaStimaTenutaNonTornaAlServerFinoAllaModificaDellEditor() throws Exception {
        try (DatabaseSession s = session("cache1")) {
            s.execute("CREATE TABLE t (id INT PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t SELECT x FROM SYSTEM_RANGE(1, 10)", ExecutionOptions.DEFAULT).join();
            assertEquals(OptionalLong.of(10), ExecutionEstimates.tableRows(s, T).join());

            insertAside("cache1", 5);
            assertEquals(OptionalLong.of(10), ExecutionEstimates.tableRows(s, T).join(), "stima tenuta");

            // Una lettura non butta niente; una modifica sì.
            s.execute("SELECT COUNT(*) FROM t", ExecutionOptions.DEFAULT).join();
            assertEquals(OptionalLong.of(10), ExecutionEstimates.tableRows(s, T).join());
            s.execute("DELETE FROM t WHERE id = 1", ExecutionOptions.DEFAULT).join();
            assertEquals(OptionalLong.of(14), ExecutionEstimates.tableRows(s, T).join(), "stima richiesta");
        }
    }

    @Test
    void laFineDiUnaTransazioneButtaLeStime() throws Exception {
        try (DatabaseSession s = session("cache2")) {
            s.execute("CREATE TABLE t (id INT PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            assertEquals(OptionalLong.of(0), ExecutionEstimates.tableRows(s, T).join());
            insertAside("cache2", 3);
            s.rollback().join();
            assertEquals(OptionalLong.of(3), ExecutionEstimates.tableRows(s, T).join());
        }
    }

    @Test
    void unaStimaScadeDopoIlTempoEQuellaVuotaNonSiTiene() {
        AtomicLong now = new AtomicLong();
        EstimateCache cache = new EstimateCache(now::get, Duration.ofSeconds(30));
        cache.put("t", OptionalLong.of(7));
        cache.put("vuota", OptionalLong.empty());
        now.addAndGet(Duration.ofSeconds(29).toNanos());
        assertEquals(OptionalLong.of(7), cache.get("t"));
        assertTrue(cache.get("vuota").isEmpty());
        now.addAndGet(Duration.ofSeconds(1).toNanos());
        assertTrue(cache.get("t").isEmpty(), "scaduta");
        cache.put("t", OptionalLong.of(8));
        cache.clear();
        assertTrue(cache.get("t").isEmpty());
    }
}
