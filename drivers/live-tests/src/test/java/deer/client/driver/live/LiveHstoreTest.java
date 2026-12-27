package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Un valore {@code hstore} letto dalla griglia si riscrive com'è, e il server ci ritrova le stesse coppie. */
@Tag(LiveEngine.TAG)
class LiveHstoreTest {
    private static final ExecutionOptions CONFIRMED = new ExecutionOptions(100, 10_000, true);

    private static List<List<Object>> rows(DatabaseSession s, String sql) {
        return ((ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join()).rows();
    }

    @Test
    void unHstoreLettoSiRiscriveUguale() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "hstore è di PostgreSQL");
        try (DatabaseSession s = engine.open()) {
            s.execute("CREATE EXTENSION IF NOT EXISTS hstore", ExecutionOptions.DEFAULT).join();
            s.execute("DROP TABLE IF EXISTS deer_hstore", CONFIRMED).join();
            s.execute("CREATE TABLE deer_hstore (id int PRIMARY KEY, mappa hstore)", ExecutionOptions.DEFAULT).join();
            try {
                s.execute("INSERT INTO deer_hstore VALUES (1, 'a=>uno,b=>due'), (2, hstore(ARRAY['città', 'prezzo', "
                        + "'testo', 'segni'], ARRAY['Forlì', '1,25', NULL, 'l''a \"b\" \\ =>'])), (3, ''), (4, NULL)",
                        ExecutionOptions.DEFAULT).join();
                // Più letture: dopo qualcuna il driver può chiedere i valori in binario.
                for (int i = 0; i < 8; i++) {
                    List<List<Object>> read = rows(s, "SELECT mappa FROM deer_hstore ORDER BY id");
                    for (int id = 1; id <= 3; id++) {
                        String text = (String) read.get(id - 1).getFirst();
                        assertEquals(true, rows(s, "SELECT mappa = '" + text.replace("'", "''")
                                + "'::hstore FROM deer_hstore WHERE id = " + id).getFirst().getFirst(), text);
                    }
                    assertEquals("", read.get(2).getFirst());
                    assertNull(read.get(3).getFirst());
                }
            } finally {
                s.execute("DROP TABLE deer_hstore", CONFIRMED).join();
            }
        }
    }
}
