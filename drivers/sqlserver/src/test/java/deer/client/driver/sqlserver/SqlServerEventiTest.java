package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.events.Capture;
import deer.client.db.events.EventReport;
import deer.client.db.events.EventSessions;
import deer.client.db.events.EventValues;
import deer.client.db.events.Limits;
import deer.client.sql.SqlFlavor;
import org.junit.jupiter.api.Test;

class SqlServerEventiTest {
    private static final String XML = "<RingBufferTarget truncated=\"0\" totalEventsProcessed=\"3\" droppedCount=\"0\">"
            + "<event name=\"sql_batch_completed\" timestamp=\"2027-01-01T10:00:00.000Z\">"
            + "<data name=\"duration\"><value>1500000</value></data>"
            + "<data name=\"batch_text\"><value>SELECT * FROM t WHERE cf = 'SEGRETO42' -- SEGRETO42</value></data>"
            + "<action name=\"session_id\"><value>55</value></action></event>"
            + "<event name=\"error_reported\" timestamp=\"2027-01-01T10:00:01.000Z\">"
            + "<data name=\"message\"><value>Conversione di 'SEGRETO42' fallita</value></data>"
            + "<action name=\"session_id\"><value>60</value></action></event></RingBufferTarget>";

    @Test
    void valoriNascostiFiltroTotaliEIncompletezza() throws Exception {
        Capture capture = SqlServerEventSessions.ring(XML, 0, 100);
        assertTrue(capture.incomplete(), "tre visti, due in memoria");
        var shown = capture.events().stream().map(e -> EventValues.masked(e, SqlFlavor.STANDARD)).toList();
        assertFalse(shown.toString().contains("SEGRETO42"), shown.toString());
        var mine = EventReport.filter(shown, "55", "");
        assertEquals(1, mine.size());
        var totals = EventReport.totals(mine, EventReport.Group.SESSION);
        assertEquals(1, totals.getFirst().count());
        assertEquals(1500.0, totals.getFirst().totalMillis());
    }

    @Test
    void ilModelloHaUnLimiteELeSessioniDiSistemaNonSiEliminano() {
        var events = new SqlServerEventSessions(new SqlServerPlugin());
        String sql = events.createSql(events.template(EventSessions.Template.SLOW_QUERIES,
                EventSessions.OWN_PREFIX + "lente", 0, 1000, Limits.DEFAULT));
        assertTrue(sql.contains("[duration]>=(1000000)") && sql.contains("max_events_limit=(1000)"), sql);
        assertFalse(sql.contains(",\nADD TARGET"), sql);
        assertThrows(IllegalArgumentException.class, () -> events.dropSql("system_health"));
    }
}
