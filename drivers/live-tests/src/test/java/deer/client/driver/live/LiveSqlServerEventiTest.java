package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.events.Capture;
import deer.client.db.events.EventReport;
import deer.client.db.events.EventSessions;
import deer.client.db.events.Limits;
import deer.client.db.events.SessionSpec;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Le sessioni di eventi sul motore vero: query lenta ed errore di un'altra connessione, e lo script che ricrea. */
@Tag(LiveEngine.TAG)
class LiveSqlServerEventiTest {
    private static final String NAME = EventSessions.OWN_PREFIX + "prova";

    @Test
    void registraUnAltraConnessioneELoScriptRicreaLaSessione() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), engine.id() + ": la prova è per gli Extended Events");
        try (DatabaseSession watcher = engine.open(); DatabaseSession other = engine.open()) {
            EventSessions events = watcher.plugin().eventSessions().orElseThrow();
            assumeTrue(watcher.metadata().read(events::problem).join().isEmpty(), "mancano i permessi");
            int spid = Integer.parseInt(
                    String.valueOf(LiveEngine.rows(other, "SELECT @@SPID").getFirst().getFirst()));
            SessionSpec spec = events.template(EventSessions.Template.ONE_SESSION, NAME, spid, 0, Limits.DEFAULT);
            try {
                run(watcher, events.createSql(spec));
                SessionSpec first = watcher.metadata().read(c -> events.definition(c, NAME)).join();
                run(watcher, events.dropSql(NAME));
                run(watcher, events.createSql(first));
                assertEquals(first, watcher.metadata().read(c -> events.definition(c, NAME)).join());
                run(watcher, events.startSql(NAME));
                run(other, "WAITFOR DELAY '00:00:01'");
                LiveEngine.attempt(other, "SELECT 1/0");
                Capture capture = Capture.EMPTY;
                for (int i = 0; i < 50 && capture.events().size() < 2; i++) {
                    Thread.sleep(200);
                    capture = watcher.metadata().read(c -> events.read(c, NAME, 1000)).join();
                }
                var mine = EventReport.filter(capture.events(), String.valueOf(spid), "");
                assertEquals(capture.events(), mine);
                assertTrue(mine.stream().anyMatch(e -> e.millis() >= 900), mine.toString());
                assertTrue(mine.stream().anyMatch(e -> e.field("error_number").equals("8134")), mine.toString());
            } finally {
                LiveEngine.attempt(watcher, events.stopSql(NAME));
                LiveEngine.attempt(watcher, events.dropSql(NAME));
            }
        }
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}
