package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * La dashboard e il monitor dei lock su SQL Server: i processi interni
 * non sono sessioni attive, e l'attesa sta solo sul lock che aspetta.
 */
@Tag(LiveEngine.TAG)
class LiveSqlServerMonitorTest {
    private static final String TABLE = "dbo.dc_revisioni";

    @Test
    void lAttesaESoloDelLockInCodaEIProcessiInterniNonContano() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), engine.id() + ": la prova è per le viste di SQL Server");
        try (DatabaseSession watcher = engine.open(); DatabaseSession holder = engine.open();
                DatabaseSession waiter = engine.open()) {
            LiveEngine.attempt(watcher, "DROP TABLE IF EXISTS " + TABLE);
            run(watcher, "CREATE TABLE " + TABLE + " (id int PRIMARY KEY, nota nvarchar(96) NOT NULL)");
            try {
                run(watcher, "INSERT INTO " + TABLE + " VALUES (88, N'prima versione')");
                String a = spid(holder);
                String b = spid(waiter);
                assertEquals("0", active(watcher), "nessun utente lavora, solo il motore");

                var held = holder.execute("BEGIN TRAN; UPDATE " + TABLE + " SET nota = N'A' WHERE id = 88; "
                        + "WAITFOR DELAY '00:00:06'; ROLLBACK;", ExecutionOptions.DEFAULT);
                List<List<String>> locks = List.of();
                for (int i = 0; i < 40 && locks.stream().noneMatch(r -> r.get(0).equals(a) && r.get(5).equals("X"));
                        i++) {
                    Thread.sleep(100);
                    locks = locks(watcher);
                }
                var waits = waiter.execute("UPDATE " + TABLE + " SET nota = N'B' WHERE id = 88",
                        ExecutionOptions.DEFAULT);
                for (int i = 0; i < 40 && locks.stream().noneMatch(r -> r.get(6).equals("WAIT")); i++) {
                    Thread.sleep(100);
                    locks = locks(watcher);
                }
                assertEquals("2", active(watcher));

                List<String> queued = locks.getFirst();
                assertEquals(List.of(b, "WAIT", a), List.of(queued.get(0), queued.get(6), queued.get(8)),
                        "il lock in coda è il primo: " + locks);
                assertTrue(Long.parseLong(queued.get(7)) >= 0, queued.toString());
                List<List<String>> granted = locks.stream().filter(r -> r.get(6).equals("GRANT")).toList();
                assertTrue(granted.stream().anyMatch(r -> r.get(0).equals(a)), locks.toString());
                assertTrue(granted.stream().anyMatch(r -> r.get(0).equals(b)), locks.toString());
                assertTrue(granted.stream().allMatch(r -> r.get(7) == null && r.get(8) == null), locks.toString());
                held.join();
                waits.join();
            } finally {
                LiveEngine.attempt(watcher, "DROP TABLE IF EXISTS " + TABLE);
            }
        }
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT).join();
    }

    private static String spid(DatabaseSession s) {
        return String.valueOf(LiveEngine.rows(s, "SELECT @@SPID").getFirst().getFirst());
    }

    private static String active(DatabaseSession s) throws Exception {
        return s.metadata().query(s.plugin().statsQuery().orElseThrow(), 1).join().rows().getFirst().getFirst();
    }

    private static List<List<String>> locks(DatabaseSession s) throws Exception {
        return s.metadata().query(s.plugin().locksQuery().orElseThrow(), 5000).join().rows();
    }
}
