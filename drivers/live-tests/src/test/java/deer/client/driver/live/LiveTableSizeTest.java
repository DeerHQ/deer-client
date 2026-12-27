package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Lo spazio occupato di «Statistiche» su Oracle, con un utente qualsiasi. */
@Tag(LiveEngine.TAG)
class LiveTableSizeTest {
    private static final String TABLE = "DCDIMENSIONI_T";

    @Test
    void loSpazioDellaTabellaEQuelloDeiSuoiSegmenti() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "solo Oracle");
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + TABLE + " PURGE");
            run(s, "CREATE TABLE " + TABLE + " (ID INT) PARTITION BY RANGE (ID) (PARTITION A VALUES LESS THAN (10), "
                    + "PARTITION B VALUES LESS THAN (100))");
            try {
                run(s, "INSERT INTO " + TABLE + " SELECT LEVEL FROM DUAL CONNECT BY LEVEL < 100");
                String owner = one(s, "SELECT USER FROM DUAL");
                long expected = Long.parseLong(one(s, "SELECT SUM(BYTES) FROM USER_SEGMENTS WHERE SEGMENT_NAME = '"
                        + TABLE + "'"));
                assertTrue(expected > 0);
                assertEquals(Optional.of(expected), size(s, owner, TABLE));
                assertEquals(Optional.empty(), size(s, owner, "DCDIMENSIONI_MAI_CREATA"));

                // Di un altro schema lo sa solo chi legge le viste dell'amministratore; agli altri non è un errore.
                assertEquals(readsAll(s), size(s, "SYS", "OBJ$").isPresent());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + TABLE + " PURGE");
            }
        }
    }

    private static Optional<Long> size(DatabaseSession s, String schema, String table) throws Exception {
        return s.metadata().tableSize(new MetaNode(MetaKind.TABLE, table, null, schema, null, null, "", false)).join();
    }

    private static boolean readsAll(DatabaseSession s) {
        try {
            one(s, "SELECT COUNT(*) FROM DBA_SEGMENTS WHERE ROWNUM = 1");
            return true;
        } catch (CompletionException e) {
            return false;
        }
    }

    private static String one(DatabaseSession s, String sql) {
        return String.valueOf(LiveEngine.rows(s, sql).getFirst().getFirst());
    }

    private static ExecutionResult run(DatabaseSession s, String sql) {
        return s.execute(sql, ExecutionOptions.DEFAULT).join();
    }
}
