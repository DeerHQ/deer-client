package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.driver.sqlserver.SqlServerExecution.PlanRow;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** Il limite di righe di SQL Server: TOP dove si può, OFFSET ... FETCH dopo un ORDER BY. */
class SqlServerEsecuzioneTest {
    private final SqlServerPlugin plugin = new SqlServerPlugin();

    @Test
    void senzaOrderBySiMetteTopDopoLaSelect() {
        assertEquals("SELECT TOP (100) * FROM dbo.ordini WHERE id > 1",
                plugin.limitQuery("SELECT * FROM dbo.ordini WHERE id > 1;", 100));
        assertEquals("SELECT DISTINCT TOP (5) nome FROM t", plugin.limitQuery("SELECT DISTINCT nome FROM t", 5));
        assertEquals("WITH x AS (SELECT * FROM t) SELECT TOP (3) * FROM x",
                plugin.limitQuery("WITH x AS (SELECT * FROM t) SELECT * FROM x", 3));
    }

    @Test
    void conOrderBySiUsaOffsetFetchEIlDdlETransazionale() {
        assertEquals("SELECT * FROM t ORDER BY id\nOFFSET 0 ROWS FETCH NEXT 10 ROWS ONLY",
                plugin.limitQuery("SELECT * FROM t ORDER BY id", 10));
        assertTrue(plugin.transactionalDdl());
    }

    @Test
    void leRigheToccateSonoQuelleDelPrimoOperatoreCheScrive() {
        // Un DELETE con una cascata: conta la tabella dell'istruzione, non l'altra.
        List<PlanRow> plan = List.of(
                new PlanRow(null, "DELETE", 1800.0),
                new PlanRow("Clustered Index Delete", "PLAN_ROW", 1799.6),
                new PlanRow("Clustered Index Scan", "PLAN_ROW", 2000.0),
                new PlanRow("Clustered Index Delete", "PLAN_ROW", 5400.0));
        assertEquals(OptionalLong.of(1800), SqlServerExecution.affectedRows(plan));
        assertEquals(OptionalLong.of(12), SqlServerExecution.affectedRows(List.of(
                new PlanRow(null, "UPDATE", 12.0), new PlanRow("Table Update", "PLAN_ROW", 12.0))));
    }

    @Test
    void senzaOperatoreCheScriveValeLaRigaDellIstruzioneOppureNiente() {
        assertEquals(OptionalLong.of(40), SqlServerExecution.affectedRows(List.of(
                new PlanRow(null, "MERGE", 40.2), new PlanRow("Index Seek", "PLAN_ROW", 40.0))));
        assertEquals(OptionalLong.empty(), SqlServerExecution.affectedRows(List.of(
                new PlanRow(null, "SELECT", 10.0), new PlanRow("Index Seek", "PLAN_ROW", 10.0))));
        assertEquals(OptionalLong.empty(), SqlServerExecution.affectedRows(List.of()));
    }

    @Test
    void unMergeArrivaAlServerConIlPuntoEVirgola() {
        var plugin = new SqlServerPlugin();
        String merge = "MERGE t AS d USING s ON d.id = s.id WHEN MATCHED THEN DELETE";
        assertEquals(merge + "\n;", plugin.serverText(merge));
        assertEquals(merge + " -- fine\n;", plugin.serverText(merge + " -- fine"));
        assertEquals("WITH s AS (SELECT 1 AS id) " + merge + "\n;",
                plugin.serverText("WITH s AS (SELECT 1 AS id) " + merge));
        assertEquals(List.of("SET SHOWPLAN_ALL ON", merge + "\n;"), plugin.explain(merge + ";", false));
        // Il resto non cambia: già chiuso, un nome o un testo che contiene la parola, un sorgente.
        for (String same : List.of(merge + ";", merge + "; -- fine", "DELETE FROM t", "SELECT 'merge'",
                "SELECT 1 -- merge", "SELECT [merge] FROM t",
                "CREATE PROCEDURE p AS BEGIN " + merge + "; END")) {
            assertEquals(same, plugin.serverText(same));
        }
    }
}
