package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.lock.DdlStatement;
import deer.client.db.lock.LockBlock;
import deer.client.db.lock.LockRule;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlServerLocksTest {
    private record Case(String sql, int version, LockBlock blocks, Boolean rewrites) {}

    private static final List<Case> CASES = List.of(
            new Case("ALTER TABLE t ADD a int", 16, LockBlock.BOTH, false),
            new Case("ALTER TABLE t ADD a int DEFAULT 1", 16, LockBlock.BOTH, null),
            new Case("ALTER TABLE t DROP COLUMN a", 16, LockBlock.BOTH, false),
            new Case("ALTER TABLE t ALTER COLUMN a bigint", 16, LockBlock.BOTH, null),
            new Case("ALTER TABLE t ADD FOREIGN KEY (a) REFERENCES u", 16, LockBlock.BOTH, false),
            new Case("ALTER TABLE t ADD CHECK (a > 0)", 16, LockBlock.BOTH, false),
            new Case("ALTER TABLE t ADD PRIMARY KEY (a)", 16, LockBlock.BOTH, null),
            new Case("ALTER TABLE t ADD UNIQUE (a)", 16, LockBlock.BOTH, null),
            new Case("CREATE INDEX i ON t (a)", 16, LockBlock.BOTH, false),
            new Case("CREATE CLUSTERED INDEX i ON t (a)", 16, LockBlock.BOTH, true),
            new Case("DROP INDEX i ON t", 16, LockBlock.BOTH, null),
            new Case("DROP TABLE t", 16, LockBlock.BOTH, false),
            new Case("TRUNCATE TABLE t", 16, LockBlock.BOTH, false));

    @Test
    void ogniRegolaHaIlSuoCasoEIlRiferimentoAllaDocumentazione() {
        var covered = new HashSet<LockRule>();
        for (Case c : CASES) {
            var operation = DdlStatement.parse(c.sql()).orElseThrow().operation();
            LockRule rule = LockRule.find(SqlServerLocks.RULES, operation, c.version()).orElseThrow();
            assertEquals(c.blocks(), rule.blocks(), c.sql());
            assertEquals(c.rewrites(), rule.rewrites(), c.sql());
            assertTrue(rule.reference().startsWith("https://"), c.sql());
            covered.add(rule);
        }
        assertEquals(new HashSet<>(SqlServerLocks.RULES), covered);
    }
}
