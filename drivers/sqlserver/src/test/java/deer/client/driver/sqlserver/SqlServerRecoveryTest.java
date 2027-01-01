package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.Recovery;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlServerRecoveryTest {
    private final SqlServerPlugin plugin = new SqlServerPlugin();

    @Test
    void lOraLocaleDiventaUtcNellaLetturaDelPassato() {
        MetaNode node = new MetaNode(MetaKind.TABLE, "t", null, "dbo", null, null, "", false);
        Recovery.Table table = new Recovery.Table(node, List.of("id"), List.of("id"), ZoneOffset.UTC, null, null,
                new Recovery.Versioning(true, "", false, "da", "a", ""));
        var instant = LocalDateTime.of(2026, 7, 1, 10, 30).atZone(ZoneId.of("Europe/Rome")).toInstant();

        assertEquals("SELECT [id] FROM [dbo].[t] FOR SYSTEM_TIME AS OF '2026-07-01T08:30:00.000'",
                new SqlServerRecovery().asOfQuery(plugin, table, Recovery.Point.at(instant)));
    }

    @Test
    void laStoriaLeggeAncheLeVersioniDiDurataNulla() {
        MetaNode node = new MetaNode(MetaKind.TABLE, "t", null, "dbo", null, null, "", false);
        Recovery.Table table = new Recovery.Table(node, List.of("id"), List.of("id"), ZoneOffset.UTC, null, null,
                new Recovery.Versioning(true, "[dbo].[t_History]", false, "da", "a", ""));

        assertEquals("SELECT [da], [a], NULL, [id] FROM (SELECT [da], [a], [id] FROM [dbo].[t]"
                        + " UNION ALL SELECT [da], [a], [id] FROM [dbo].[t_History]) AS [v]"
                        + " WHERE [id] = ? ORDER BY [da], [a]",
                new SqlServerRecovery().versionsQuery(plugin, table));
    }
}
