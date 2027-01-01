package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ServerQueryHistory;
import deer.client.engine.DatabaseSession;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** La storia delle query di SQL Server, su un database creato e tolto dalla prova. */
@Tag(LiveEngine.TAG)
class LiveQueryHistoryTest {
    private static final String DATABASE = "dc_storia_query";

    private static List<List<String>> rows(Statement st, String sql) throws SQLException {
        try (ResultSet rs = st.executeQuery(sql)) {
            List<List<String>> out = new ArrayList<>();
            while (rs.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    row.add(rs.getString(i));
                }
                out.add(row);
            }
            return out;
        }
    }

    @Test
    void siAccendeSiLeggeESiSvuota() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "solo SQL Server");
        try (DatabaseSession s = engine.open()) {
            ServerQueryHistory history = s.plugin().admin().serverQueryHistory().orElseThrow();
            s.metadata().read((connection, plugin) -> {
                String previous = connection.getCatalog();
                try (Statement st = connection.createStatement()) {
                    st.execute("CREATE DATABASE " + DATABASE);
                    try {
                        st.execute("USE " + DATABASE);
                        check(history, st);
                    } finally {
                        st.execute("USE [" + previous + "]");
                        st.execute("ALTER DATABASE " + DATABASE + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE");
                        st.execute("DROP DATABASE " + DATABASE);
                    }
                }
                return null;
            }).join();
        }
    }

    private static void check(ServerQueryHistory history, Statement st) throws SQLException {
        var status = history.status(rows(st, history.statusSql()).getFirst());
        var settings = new ServerQueryHistory.Settings(true, true, "ALL", 100, 60, 1, 30, true, null);
        for (AdminStatement a : history.configure(settings, status)) {
            st.execute(a.sql());
        }
        st.execute("CREATE TABLE numeri (n int)");
        st.execute("INSERT INTO numeri SELECT TOP (2000) ROW_NUMBER() OVER (ORDER BY (SELECT NULL)) "
                + "FROM sys.all_objects a CROSS JOIN sys.all_objects b");
        // Costosa per letture, CPU e durata.
        String heavy = "SELECT /* dc pesante */ COUNT_BIG(*) FROM numeri a CROSS JOIN numeri b WHERE a.n + b.n > 0";
        rows(st, heavy);
        for (int i = 0; i < 5; i++) {
            rows(st, "SELECT /* dc leggera */ COUNT(*) FROM numeri WHERE n = 1 OPTION (MAXDOP 1)");
        }
        st.execute("EXEC sys.sp_query_store_flush_db");

        status = history.status(rows(st, history.statusSql()).getFirst());
        assertEquals(ServerQueryHistory.State.READ_WRITE, status.actual());
        var period = new ServerQueryHistory.Period(Instant.now().minus(Duration.ofHours(1)),
                Instant.now().plus(Duration.ofHours(1)));
        for (var metric : List.of(ServerQueryHistory.Metric.DURATION, ServerQueryHistory.Metric.CPU,
                ServerQueryHistory.Metric.LOGICAL_READS)) {
            for (var stat : ServerQueryHistory.Stat.values()) {
                var top = rows(st, history.topSql(metric, stat, period, "dc ", false, null, 10));
                assertTrue(top.getFirst().get(1).contains("dc pesante"), metric + " " + stat + ": " + top);
            }
        }
        var light = rows(st, history.topSql(ServerQueryHistory.Metric.EXECUTIONS, ServerQueryHistory.Stat.TOTAL, period,
                "dc leggera", false, null, 10)).getFirst();
        assertEquals(5, Long.parseLong(light.get(2)));
        long id = Long.parseLong(light.getFirst());
        assertEquals(1, rows(st, history.topSql(ServerQueryHistory.Metric.CPU, ServerQueryHistory.Stat.TOTAL, period,
                String.valueOf(id), false, java.util.Set.of(id), 10)).size());
        var plans = rows(st, history.plansSql(id, period));
        assertTrue(!history.readablePlan(plans.getFirst().get(7)).isBlank());
        assertTrue(!rows(st, history.trendSql(id, ServerQueryHistory.Metric.DURATION, period)).isEmpty());
        assertTrue(!rows(st, history.consumptionSql(ServerQueryHistory.Metric.MEMORY, period)).isEmpty());
        rows(st, history.topSql(ServerQueryHistory.Metric.LOGICAL_WRITES, ServerQueryHistory.Stat.AVERAGE, period, "", true, null,
                10));
        if (history.waits(status)) {
            rows(st, history.waitsSql(period));
            rows(st, history.waitQueriesSql("Lock", period, 10));
        }
        for (AdminStatement a : history.clear()) {
            st.execute(a.sql());
        }
        assertTrue(rows(st, history.consumptionSql(ServerQueryHistory.Metric.CPU, period)).isEmpty());
    }
}
