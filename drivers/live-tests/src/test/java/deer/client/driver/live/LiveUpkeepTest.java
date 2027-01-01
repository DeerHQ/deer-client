package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.Upkeep;
import deer.client.db.admin.UpkeepAdvice;
import deer.client.engine.DatabaseSession;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** La misura, le statistiche e il controllo del contatore identity sul motore vero. */
@Tag(LiveEngine.TAG)
class LiveUpkeepTest {
    private static final String TABLE = "dc_upk_misura";

    private static void run(DatabaseSession s, String... sql) {
        s.admin().run(AdminStatement.of(List.of(sql)), true, line -> {}).join();
    }

    @Test
    void misuraStatisticheEContatoreSulMotoreVero() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            assumeTrue(s.plugin().admin().upkeep().isPresent(), engine.id() + ": nessuna misura dichiarata");
            Upkeep upkeep = s.plugin().admin().upkeep().orElseThrow();
            String schema = engine.schema();
            LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            try {
                // Chiave casuale: gli inserimenti spezzano le pagine.
                run(s, "CREATE TABLE " + TABLE + " (n int IDENTITY(1,1), k uniqueidentifier NOT NULL, "
                        + "pieno char(800) NOT NULL DEFAULT 'x', CONSTRAINT " + TABLE + "_pk PRIMARY KEY CLUSTERED (k))",
                        "DECLARE @i int = 0; WHILE @i < 2000 BEGIN INSERT INTO " + TABLE
                                + " (k) VALUES (NEWID()); SET @i += 1; END",
                        "CREATE STATISTICS dc_upk_n ON " + TABLE + " (n)",
                        "INSERT INTO " + TABLE + " (k) SELECT NEWID() FROM " + TABLE);

                List<Upkeep.IndexHealth> found = s.readAside(c -> upkeep.indexes(c, schema, TABLE,
                        Upkeep.Depth.LIGHT, st -> {})).join();
                assertEquals(1, found.size(), found.toString());
                double server = s.readAside(c -> {
                    try (var st = c.createStatement(); var rs = st.executeQuery(
                            "SELECT avg_fragmentation_in_percent FROM sys.dm_db_index_physical_stats(DB_ID(), "
                                    + "OBJECT_ID('" + schema + "." + TABLE + "'), 1, NULL, 'LIMITED')")) {
                        rs.next();
                        return rs.getDouble(1);
                    }
                }).join();
                assertEquals(server, found.getFirst().fragmentation(), 0.01);
                assertEquals(UpkeepAdvice.Action.REBUILD, UpkeepAdvice.advise(found.getFirst(),
                        new UpkeepAdvice.Thresholds(1, 0, 5, 30)).action(), found.toString());

                Upkeep.Statistic old = statistic(s, upkeep, schema);
                assertTrue(UpkeepAdvice.stale(old, 20, 30), old.toString());
                run(s, upkeep.updateStatisticsSql(old, true));
                Upkeep.Statistic fresh = statistic(s, upkeep, schema);
                assertTrue(!UpkeepAdvice.stale(fresh, 20, 30), fresh.toString());

                String current = "SELECT IDENT_CURRENT('" + schema + "." + TABLE + "')";
                long before = number(s, current);
                var result = s.readAside(c -> upkeep.check(c, Upkeep.Check.IDENTITY, schema, TABLE, st -> {})).join();
                assertTrue(result.problems().isEmpty(), result.toString());
                assertEquals(before, number(s, current));
                assertTrue(s.readAside(c -> upkeep.check(c, Upkeep.Check.TABLE, schema, TABLE, st -> {})).join()
                        .problems().isEmpty());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            }
        }
    }

    private static Upkeep.Statistic statistic(DatabaseSession s, Upkeep upkeep, String schema) {
        return s.readAside(c -> upkeep.statistics(c, schema, TABLE, st -> {})).join().stream()
                .filter(x -> x.name().equals("dc_upk_n")).findFirst().orElseThrow();
    }

    private static long number(DatabaseSession s, String sql) {
        return s.readAside(c -> {
            try (var st = c.createStatement(); var rs = st.executeQuery(sql)) {
                rs.next();
                return rs.getLong(1);
            }
        }).join();
    }
}
