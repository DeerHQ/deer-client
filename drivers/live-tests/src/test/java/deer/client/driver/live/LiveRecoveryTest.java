package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.Recovery;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RecoveryReads;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Le versioni storiche attivate dall'app conservano le righe e ne danno la storia, sul server vero. */
@Tag(LiveEngine.TAG)
class LiveRecoveryTest {
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();
    private static final String TABLE = "dc_recovery";

    @Test
    void laStoriaDiUnaRigaModificataDueVolteEInOrdine() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "versioni storiche per tabella");
        try (DatabaseSession s = engine.open()) {
            drop(s);
            try {
                s.execute("CREATE TABLE " + TABLE + " (id INT NOT NULL PRIMARY KEY, v INT)", YES).join();
                s.execute("INSERT INTO " + TABLE + " VALUES (1, 10)", YES).join();
                Recovery recovery = s.plugin().recovery().orElseThrow();
                MetaNode node = new MetaNode(MetaKind.TABLE, TABLE, null, "dbo", null, null, "", false);
                Recovery.Table before = table(s, recovery, node);
                for (String sql : recovery.enableVersioning(s.plugin(), before, 0)) {
                    s.execute(sql, YES).join();
                }
                s.execute("UPDATE " + TABLE + " SET v = 20", YES).join();
                s.execute("UPDATE " + TABLE + " SET v = 30", YES).join();

                RecoveryReads.Grid versions = RecoveryReads.grid(s,
                        recovery.versionsQuery(s.plugin(), table(s, recovery, node)), List.of(1)).join();

                assertEquals(List.of("10", "20", "30"), versions.texts().stream().map(r -> r.get(4)).toList());
            } finally {
                drop(s);
            }
        }
    }

    private static Recovery.Table table(DatabaseSession s, Recovery recovery, MetaNode node) {
        return RecoveryReads.read(s, c -> recovery.table(c, s.plugin(), node)).join();
    }

    private static void drop(DatabaseSession s) {
        LiveEngine.attempt(s, "ALTER TABLE " + TABLE + " SET (SYSTEM_VERSIONING = OFF)");
        LiveEngine.attempt(s, "DROP TABLE " + TABLE);
        LiveEngine.attempt(s, "DROP TABLE " + TABLE + "_History");
    }
}
