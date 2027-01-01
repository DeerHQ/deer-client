package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.advisor.AdvisorReport;
import deer.client.db.advisor.QueryAdvice;
import deer.client.db.advisor.QueryPlans;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Dove il server tiene gli indici mancanti: il piano li riporta, le viste si leggono e lo script funziona. */
@Tag(LiveEngine.TAG)
class LiveConsigliIndiciTest {
    private static final String TABLE = "dc_consigli";

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void ilPianoELeVistePropongonoUnIndiceCheSiCrea() throws Exception {
        try (DatabaseSession s = LiveEngine.require().open()) {
            QueryPlans plans = s.plugin().admin().queryPlans().orElse(null);
            assumeTrue(plans != null && plans.readsMissingIndexes(), "il motore non tiene indici mancanti");
            LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            try {
                exec(s, "CREATE TABLE " + TABLE + " (id int IDENTITY PRIMARY KEY, cliente int, nota char(200))");
                exec(s, "INSERT INTO " + TABLE + " (cliente, nota) SELECT TOP (50000) "
                        + "ABS(CHECKSUM(NEWID())) % 5000, 'x' FROM sys.all_objects a CROSS JOIN sys.all_objects b");
                // Una query così semplice avrebbe un piano banale, senza indici mancanti né nel piano né
                // nelle viste: la sottoquery costante obbliga il motore a ottimizzare per intero.
                String query = "SELECT id, nota FROM " + TABLE + " WHERE cliente = 7 AND 1 = (SELECT 1)";
                // La query corre una volta: le viste del server contano solo ciò che è girato.
                exec(s, query);
                AdvisorReport report = s.metadata()
                        .read(c -> AdvisorReport.of(c, s.plugin(), query, false)).join();
                assertFalse(report.measured());
                QueryAdvice missing = report.findings().stream().map(AdvisorReport.Finding::advice)
                        .filter(a -> a.kind() == QueryAdvice.Kind.MISSING_INDEX).findFirst().orElseThrow();
                assertTrue(s.metadata().read(plans::missingIndexes).join().indexes().stream()
                        .anyMatch(m -> m.table().name().equals(TABLE)));
                assertTrue(s.metadata().read(c -> plans.plan(c, query, true)).join().measured());
                exec(s, missing.script());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            }
        }
    }
}
