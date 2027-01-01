package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.InstanceQuery;
import deer.client.sqltools.why.FunnelRun;
import deer.client.sqltools.why.RowFunnel;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** «Perché queste righe?» sul motore vero: gli otto casi, e l'ultimo passo che conta come la query. */
@Tag(LiveEngine.TAG)
class LiveWhyRowsTest {
    private static final String FROM = "SELECT c.id FROM perche_c c ";

    @Test
    void indicaIlPassoELaCausa() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            drop(s);
            for (String sql : List.of("CREATE TABLE perche_c (id INT, nome VARCHAR(20), sede INT)",
                    "CREATE TABLE perche_o (cliente INT, stato VARCHAR(20))",
                    "INSERT INTO perche_c VALUES (1, 'anna', 1)", "INSERT INTO perche_c VALUES (2, 'bruno ', NULL)",
                    "INSERT INTO perche_o VALUES (1, 'ok')", "INSERT INTO perche_o VALUES (1, 'ok')")) {
                s.execute(engine.ddl(sql), ExecutionOptions.DEFAULT.confirm()).join();
            }
            check(s, FROM + "WHERE c.nome = 'zeno'", 1, FunnelRun.Verdict.ZEROES, null);
            check(s, FROM + "JOIN perche_o o ON o.cliente = c.sede + 100", 1, FunnelRun.Verdict.ZEROES, null);
            check(s, FROM + "JOIN perche_o o ON o.cliente = c.id", 1, FunnelRun.Verdict.SAME, null);
            check(s, FROM + "LEFT JOIN perche_o o ON o.cliente = c.id", 1, FunnelRun.Verdict.MULTIPLIES,
                    RowFunnel.Cause.DUPLICATE_KEY);
            check(s, FROM + "WHERE c.sede = 7", 1, FunnelRun.Verdict.ZEROES, RowFunnel.Cause.NULL_VALUES);
            check(s, FROM + "WHERE c.nome = 'bruno'", 1, FunnelRun.Verdict.ZEROES, RowFunnel.Cause.SPACES);
            check(s, FROM + "WHERE c.nome = 'ANNA'", 1, FunnelRun.Verdict.ZEROES, RowFunnel.Cause.LETTER_CASE);
            check(s, FROM + "LEFT JOIN perche_o o ON o.cliente = c.id WHERE o.stato = 'ok'", 2,
                    FunnelRun.Verdict.REDUCES, RowFunnel.Cause.OUTER_CANCELLED);
            check(s, FROM + "WHERE c.id IN (SELECT cliente FROM perche_o WHERE stato = 'no')", 1,
                    FunnelRun.Verdict.ZEROES, RowFunnel.Cause.EMPTY_SUBQUERY);
        } finally {
            try (DatabaseSession s = engine.open()) {
                drop(s);
            }
        }
    }

    private static void drop(DatabaseSession s) {
        for (String table : List.of("perche_c", "perche_o")) {
            s.execute("DROP TABLE " + table, ExecutionOptions.DEFAULT.confirm()).handle((r, e) -> null).join();
        }
    }

    private static long count(DatabaseSession s, String sql) throws Exception {
        return Long.parseLong(String.valueOf(new InstanceQuery(sql, null, 1).run(s).get().rows().getFirst()
                .getFirst()));
    }

    private static void check(DatabaseSession s, String sql, int step, FunnelRun.Verdict verdict,
            RowFunnel.Cause cause) throws Exception {
        List<RowFunnel.Step> steps = RowFunnel.of(sql, s.plugin().flavor()).getFirst().steps();
        List<FunnelRun.Result> results = FunnelRun.run(steps, q -> count(s, q), () -> false, r -> { });
        // SQL Server e MySQL ignorano maiuscole o spazi finali: lì il passo non azzera e non c'è causa da dire.
        boolean lenient = cause == RowFunnel.Cause.SPACES || cause == RowFunnel.Cause.LETTER_CASE;
        if (!lenient || results.get(step).rows() == 0) {
            assertEquals(verdict, results.get(step).verdict(), sql);
            assertTrue(cause == null || results.get(step).findings().stream().anyMatch(f -> f.cause() == cause),
                    sql + " " + results.get(step).findings());
        }
        assertEquals(count(s, "SELECT COUNT(*) FROM (" + sql + ") q"), results.getLast().rows(), sql);
    }
}
