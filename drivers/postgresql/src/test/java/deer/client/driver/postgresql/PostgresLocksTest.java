package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.lock.DdlStatement;
import deer.client.db.lock.LockBlock;
import deer.client.db.lock.LockRule;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

class PostgresLocksTest {
    private record Case(String sql, int version, LockBlock blocks, Boolean rewrites) {}

    private static final List<Case> CASES = List.of(
            new Case("ALTER TABLE t ADD COLUMN a int", 17, LockBlock.BOTH, false),
            new Case("ALTER TABLE t ADD COLUMN a int DEFAULT 1", 17, LockBlock.BOTH, false),
            new Case("ALTER TABLE t ADD COLUMN a int DEFAULT 1", 10, LockBlock.BOTH, true),
            new Case("ALTER TABLE t ADD COLUMN a timestamptz DEFAULT now()", 17, LockBlock.BOTH, null),
            new Case("ALTER TABLE t DROP COLUMN a", 17, LockBlock.BOTH, false),
            new Case("ALTER TABLE t ALTER COLUMN a TYPE bigint", 17, LockBlock.BOTH, null),
            new Case("ALTER TABLE t ALTER COLUMN a SET NOT NULL", 17, LockBlock.BOTH, false),
            new Case("ALTER TABLE t ALTER COLUMN a SET NOT NULL", 11, LockBlock.BOTH, false),
            new Case("ALTER TABLE t ADD FOREIGN KEY (a) REFERENCES u", 17, LockBlock.WRITES, false),
            new Case("ALTER TABLE t ADD FOREIGN KEY (a) REFERENCES u NOT VALID", 17, LockBlock.WRITES, false),
            new Case("ALTER TABLE t ADD CHECK (a > 0)", 17, LockBlock.BOTH, false),
            new Case("ALTER TABLE t ADD CHECK (a > 0) NOT VALID", 17, LockBlock.BOTH, false),
            new Case("ALTER TABLE t VALIDATE CONSTRAINT c", 17, LockBlock.NEITHER, false),
            new Case("ALTER TABLE t ADD PRIMARY KEY (a)", 17, LockBlock.BOTH, false),
            new Case("ALTER TABLE t ADD UNIQUE (a)", 17, LockBlock.BOTH, false),
            new Case("CREATE INDEX i ON t (a)", 17, LockBlock.WRITES, false),
            new Case("CREATE INDEX CONCURRENTLY i ON t (a)", 17, LockBlock.NEITHER, false),
            new Case("DROP INDEX i", 17, LockBlock.BOTH, false),
            new Case("DROP INDEX CONCURRENTLY i", 17, LockBlock.NEITHER, false),
            new Case("DROP TABLE t", 17, LockBlock.BOTH, false),
            new Case("TRUNCATE t", 17, LockBlock.BOTH, null),
            new Case("ALTER TABLE t RENAME TO u", 17, LockBlock.BOTH, false));

    @Test
    void ilVincoloSiFaInPiuPassi() {
        assertEquals("CREATE UNIQUE INDEX CONCURRENTLY t_a_b_key ON s.t (a, b);\n"
                + "ALTER TABLE s.t ADD CONSTRAINT t_a_b_key UNIQUE USING INDEX t_a_b_key",
                PostgresLocks.indexThenConstraint("ALTER TABLE s.t ADD UNIQUE (a, b)"));
        assertTrue(PostgresLocks.notNullSteps("ALTER TABLE \"T\" ALTER COLUMN a SET NOT NULL")
                .contains("ADD CONSTRAINT \"T_a_nn\" CHECK (a IS NOT NULL) NOT VALID"));
    }

    @Test
    void ogniRegolaHaIlSuoCasoEIlRiferimentoAllaDocumentazione() {
        var covered = new HashSet<LockRule>();
        for (Case c : CASES) {
            var operation = DdlStatement.parse(c.sql()).orElseThrow().operation();
            LockRule rule = LockRule.find(PostgresLocks.RULES, operation, c.version()).orElseThrow();
            assertEquals(c.blocks(), rule.blocks(), c.sql());
            assertEquals(c.rewrites(), rule.rewrites(), c.sql());
            assertTrue(rule.reference().startsWith("https://"), c.sql());
            covered.add(rule);
        }
        assertEquals(new HashSet<>(PostgresLocks.RULES), covered);
    }
}
