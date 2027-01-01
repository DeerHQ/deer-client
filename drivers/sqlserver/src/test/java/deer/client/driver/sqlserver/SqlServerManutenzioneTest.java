package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.admin.MaintenancePlan;
import deer.client.db.admin.Upkeep;
import deer.client.db.admin.UpkeepAdvice;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlServerManutenzioneTest {
    private final SqlServerUpkeep upkeep = (SqlServerUpkeep) new SqlServerPlugin().admin().upkeep().orElseThrow();

    private static Upkeep.IndexHealth index(long pages, double fragmentation, long reads) {
        return new Upkeep.IndexHealth("dbo", "t", "i", false, false, pages, fragmentation, -1, 0, reads,
                Upkeep.Resumable.NONE);
    }

    @Test
    void laPropostaSegueLeSoglieEDiceIlMotivo() {
        var t = new UpkeepAdvice.Thresholds(100, 1, 10, 40);
        assertEquals(UpkeepAdvice.Reason.SMALL, UpkeepAdvice.advise(index(8, 90, 5), t).reason());
        assertEquals(UpkeepAdvice.Reason.UNREAD, UpkeepAdvice.advise(index(500, 90, 0), t).reason());
        assertEquals(UpkeepAdvice.Action.LEAVE, UpkeepAdvice.advise(index(500, 9, 5), t).action());
        assertEquals(UpkeepAdvice.Action.REORGANIZE, UpkeepAdvice.advise(index(500, 20, 5), t).action());
        assertEquals(UpkeepAdvice.Action.REBUILD, UpkeepAdvice.advise(index(500, 40, 5), t).action());
    }

    @Test
    void ilPianoTieneOrdineLimiteEdEsclusioni() {
        String sql = upkeep.planScript(new MaintenancePlan(
                List.of(MaintenancePlan.Step.CHECK, MaintenancePlan.Step.STATISTICS), UpkeepAdvice.Thresholds.DEFAULT,
                20, 30, 15, List.of("dbo.log%"), 30));
        assertTrue(sql.indexOf("DBCC CHECKDB") < sql.indexOf("N'statistics'"), sql);
        assertTrue(sql.contains("DATEADD(MINUTE, 15, SYSDATETIME())"), sql);
        assertTrue(sql.contains("NOT LIKE N'dbo.log%'"), sql);
        assertFalse(sql.contains("N'indexes'"), sql);
        assertFalse(sql.contains("REPAIR"), sql);
    }

    @Test
    void iMessaggiDiRitoNonSonoCorruzione() {
        assertFalse(SqlServerUpkeep.corruption(2528));
        assertFalse(SqlServerUpkeep.corruption(2536));
        assertTrue(SqlServerUpkeep.corruption(2533));
        assertTrue(SqlServerUpkeep.corruption(8928));
    }

    @Test
    void leOpzioniSeguonoEdizioneEVersioneEIlContatoreNonSiRimette() {
        assertFalse(SqlServerUpkeep.features(2, 15).online());
        assertTrue(SqlServerUpkeep.features(3, 14).resumable());
        assertFalse(SqlServerUpkeep.features(4, 16).jobs());
        assertTrue(upkeep.checkSql(Upkeep.Check.IDENTITY, "dbo", "t").endsWith("NORESEED)"));
        List<Upkeep.Problem> problems = new ArrayList<>();
        SqlServerUpkeep.identity("identity value '3', current column value '10'", "dbo.t", problems);
        assertEquals(1, problems.size());
    }
}
