package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.engine.DatabaseSession;
import deer.client.engine.DryRun;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** «Prova senza salvare» conta le righe toccate anche quando l'istruzione le restituisce. */
@Tag(LiveEngine.TAG)
class LiveDryRunTest {
    private static final String TABLE = "prova_returning";
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();

    /** Le modifiche di tre righe che questo motore sa restituire. */
    private static List<String> returning(String engine) {
        String insert = "INSERT INTO " + TABLE + " VALUES (4, 4), (5, 5), (6, 6)";
        return switch (engine) {
            case "postgresql", "cockroachdb" -> List.of("DELETE FROM " + TABLE + " WHERE id <= 3 RETURNING id",
                    "UPDATE " + TABLE + " SET conto = conto + 12 RETURNING id", insert + " RETURNING id",
                    "WITH x AS (SELECT 3 AS n) DELETE FROM " + TABLE + " WHERE id <= (SELECT n FROM x) RETURNING id");
            case "mariadb" -> List.of("DELETE FROM " + TABLE + " WHERE id <= 3 RETURNING id",
                    insert + " RETURNING id");
            case "sqlserver" -> List.of("DELETE FROM " + TABLE + " OUTPUT deleted.id WHERE id <= 3",
                    "UPDATE " + TABLE + " SET conto = conto + 12 OUTPUT inserted.id");
            default -> List.of();
        };
    }

    @Test
    void laProvaContaLeRigheRestituite() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(!returning(engine.id()).isEmpty(), "il motore non restituisce le righe modificate");
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            s.execute("CREATE TABLE " + TABLE + " (id INT NOT NULL PRIMARY KEY, conto INT)", YES).join();
            try {
                s.execute("INSERT INTO " + TABLE + " VALUES (1, 1), (2, 2), (3, 3)", YES).join();
                for (String sql : returning(engine.id())) {
                    DryRun.Outcome one = DryRun.run(s, List.of(sql)).join();
                    assertEquals(3, one.affected(), sql);
                    assertTrue(one.complete(), sql);
                }
                DryRun.Outcome mixed = DryRun.run(s, List.of(returning(engine.id()).getFirst(),
                        "INSERT INTO " + TABLE + " VALUES (9, 9)")).join();
                assertEquals(4, mixed.affected());
                if (engine.id().equals("postgresql") || engine.id().equals("cockroachdb")) {
                    DryRun.Outcome hidden = DryRun.run(s, List.of("WITH d AS (DELETE FROM " + TABLE
                            + " WHERE id > 0 RETURNING id) SELECT count(*) FROM d",
                            "INSERT INTO " + TABLE + " VALUES (9, 9)")).join();
                    assertEquals(1, hidden.affected());
                    assertFalse(hidden.complete(), "di una modifica dentro WITH non si sa quante righe tocca");
                }
                if (engine.id().equals("postgresql")) {
                    for (String sql : List.of("DO $$ BEGIN DELETE FROM " + TABLE + "; END $$",
                            "TRUNCATE " + TABLE)) {
                        assertFalse(DryRun.run(s, List.of(sql)).join().complete(), "il server non dice le righe: "
                                + sql);
                    }
                    assertTrue(DryRun.run(s, List.of("DROP TABLE " + TABLE)).join().complete());
                }
                assertEquals("3", String.valueOf(LiveEngine.rows(s, "SELECT COUNT(*) FROM " + TABLE).getFirst()
                        .getFirst()));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            }
        }
    }
}
