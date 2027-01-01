package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.DatabaseException;
import deer.client.db.lock.DdlOperation;
import deer.client.db.lock.DdlStatement;
import deer.client.db.lock.LockBlock;
import deer.client.db.lock.LockRule;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Il blocco dichiarato da ogni regola è quello che vede una seconda sessione. */
@Tag(LiveEngine.TAG)
class LiveDdlLockTest {
    private static final String TABLE = "prova_blocchi";
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();

    @Test
    void unaSecondaSessioneConfermaIBlocchi() throws Exception {
        LiveEngine engine = LiveEngine.require();
        boolean postgres = engine.id().equals("postgresql");
        assumeTrue(postgres || engine.id().equals("sqlserver"), "nessuna regola per questo motore");
        String timeout = postgres ? "SET lock_timeout = '1s'" : "SET LOCK_TIMEOUT 1000";
        List<String> ddl = List.of(
                postgres ? "ALTER TABLE " + TABLE + " ADD COLUMN z int" : "ALTER TABLE " + TABLE + " ADD z int",
                "ALTER TABLE " + TABLE + " DROP COLUMN w",
                postgres ? "ALTER TABLE " + TABLE + " ALTER COLUMN v TYPE bigint"
                        : "ALTER TABLE " + TABLE + " ALTER COLUMN v bigint",
                "CREATE INDEX prova_blocchi_nuovo ON " + TABLE + " (v)",
                postgres ? "DROP INDEX prova_blocchi_w" : "DROP INDEX prova_blocchi_w ON " + TABLE);
        try (DatabaseSession first = engine.open(); DatabaseSession second = engine.open()) {
            for (String sql : ddl) {
                LiveEngine.attempt(first, "DROP TABLE " + TABLE);
                first.execute("CREATE TABLE " + TABLE + " (id int NOT NULL, v int, w int, u int)", YES).join();
                first.execute("CREATE INDEX prova_blocchi_w ON " + TABLE + " (u)", YES).join();
                // La colonna tolta non deve avere indici.
                first.execute("INSERT INTO " + TABLE + " VALUES (1, 1, 1, 1)", YES).join();
                first.commit().join();
                var statement = DdlStatement.parse(sql).orElseThrow();
                first.metadata().read(a -> {
                    try {
                        return second.metadata().read(b -> {
                            check(first, a, b, statement.operation(), timeout, sql);
                            return null;
                        }).join();
                    } catch (DatabaseException e) {
                        throw new IllegalStateException(e);
                    }
                }).join();
            }
            LiveEngine.attempt(first, "DROP TABLE " + TABLE);
        }
    }

    private static void check(DatabaseSession session, Connection a, Connection b, DdlOperation operation,
            String timeout, String sql) throws SQLException {
        LockBlock expected = LockRule.find(session.plugin().lockRules(), operation,
                session.plugin().majorVersion(a)).orElseThrow().blocks();
        boolean autoCommit = a.getAutoCommit();
        a.setAutoCommit(false);
        try (Statement s = a.createStatement(); Statement t = b.createStatement()) {
            s.execute(sql);
            t.execute(timeout);
            assertEquals(expected == LockBlock.BOTH, blocked(b, "SELECT id FROM " + TABLE), sql);
            assertEquals(expected != LockBlock.NEITHER, blocked(b, "INSERT INTO " + TABLE + " (id) VALUES (2)"), sql);
        } finally {
            a.rollback();
            a.setAutoCommit(autoCommit);
        }
    }

    private static boolean blocked(Connection connection, String sql) {
        try (Statement s = connection.createStatement()) {
            s.execute(sql);
            return false;
        } catch (SQLException e) {
            return true;
        }
    }
}
