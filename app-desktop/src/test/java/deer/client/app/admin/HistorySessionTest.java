package deer.client.app.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.history.PerformanceHistory;
import deer.client.db.history.PerformanceHistory.Source;
import deer.client.engine.TextRows;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class HistorySessionTest {

    @Test
    void senzaUnaSceltaNonParteNessunaIstruzione() {
        List<String> sent = new ArrayList<>();
        PerformanceHistory history = (PerformanceHistory) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {PerformanceHistory.class}, (p, m, a) -> "sql " + a[0]);
        HistorySession session = new HistorySession(history, (sql, max) -> {
            sent.add(sql);
            return CompletableFuture.completedFuture(new TextRows(List.of(), List.of()));
        });
        assertTrue(session.read(history::snapshotsSql).isCompletedExceptionally());
        session.choose(Source.LICENSED, true);
        assertTrue(session.read(history::snapshotsSql).isCompletedExceptionally());
        assertEquals(List.of(), sent);
        session.choose(Source.FREE, true);
        session.read(history::snapshotsSql).join();
        assertEquals(List.of("sql FREE"), sent);
    }
}
