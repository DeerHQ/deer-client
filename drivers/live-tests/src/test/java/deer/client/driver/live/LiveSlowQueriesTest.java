package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.TextRows;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** I contatori delle query per il confronto; «Query lente» su Oracle dà la query intera. */
@Tag(LiveEngine.TAG)
class LiveSlowQueriesTest {
    @Test
    void iContatoriPerIlConfrontoSiLeggono() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            var history = s.plugin().admin().queryHistory();
            assumeTrue(history.isPresent(), "il motore non ha «Query lente»");
            assertEquals(1, s.metadata().query(history.get().startSql(), 1).join().rows().size());
            assertEquals(7, s.metadata().query(history.get().countersSql(), 10).join().columns().size());
        }
    }

    @Test
    void unaQueryLungaArrivaIntera() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "solo Oracle");
        // Più dei 4000 caratteri di un VARCHAR2, con a capo e accenti; un paio di secondi, per stare tra le prime 200.
        StringBuilder sql = new StringBuilder("SELECT /* dclente perché */ COUNT(*) AS totale");
        for (int i = 0; i < 150; i++) {
            sql.append(",\n  SUM(CASE WHEN MOD(LEVEL, 7) = ").append(i).append(" THEN 1 END) AS c").append(i);
        }
        sql.append("\nFROM DUAL CONNECT BY LEVEL <= 300000");
        try (DatabaseSession s = engine.open()) {
            s.execute(sql.toString(), ExecutionOptions.DEFAULT).join();
            TextRows slow = s.metadata().query(s.plugin().admin().slowQueries().orElseThrow().sql(), 200).join();
            assertEquals(1, slow.rows().stream().filter(r -> sql.toString().equals(r.getFirst())).count());
        }
    }
}
