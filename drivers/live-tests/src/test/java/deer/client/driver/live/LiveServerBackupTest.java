package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.admin.AdminStatement;
import deer.client.db.backup.ServerBackup;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** I backup fatti dal server, sui motori che li hanno: partono e la verifica li accetta. */
@Tag(LiveEngine.TAG)
class LiveServerBackupTest {
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();
    private static final String DB = "dc_backup";
    private static final String BASE = "SELECT CAST(differential_base_lsn AS varchar(40)) FROM sys.master_files "
            + "WHERE database_id = DB_ID('" + DB + "') AND type = 0";

    @Test
    void completoDifferenzialeLogEGruppoDiFile() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            ServerBackup backup = s.plugin().serverBackup().orElse(null);
            assumeTrue(backup != null, "il motore non ha il backup fatto dal server");
            LiveEngine.attempt(s, "DROP DATABASE " + DB);
            s.execute("CREATE DATABASE " + DB, YES).join();
            try {
                s.execute("ALTER DATABASE " + DB + " SET RECOVERY FULL", YES).join();
                String folder = LiveEngine.rows(s, "SELECT CAST(SERVERPROPERTY('InstanceDefaultBackupPath') "
                        + "AS nvarchar(512))").getFirst().getFirst().toString();
                run(s, backup, ServerBackup.Type.FULL, "", false, folder);
                Object base = LiveEngine.rows(s, BASE).getFirst().getFirst();
                run(s, backup, ServerBackup.Type.FULL, "", true, folder);
                assertEquals(base, LiveEngine.rows(s, BASE).getFirst().getFirst(),
                        "la sola copia non cambia la base del differenziale");
                run(s, backup, ServerBackup.Type.DIFFERENTIAL, "", false, folder);
                run(s, backup, ServerBackup.Type.LOG, "", false, folder);
                run(s, backup, ServerBackup.Type.FILEGROUP, "PRIMARY", false, folder);
            } finally {
                s.execute("DROP DATABASE " + DB, YES).join();
            }
        }
    }

    private static void run(DatabaseSession s, ServerBackup backup, ServerBackup.Type type, String part,
            boolean copyOnly, String folder) {
        String file = folder + "/" + DB + "_" + type + "_" + System.nanoTime() + ".bak";
        List<AdminStatement> statements = backup.statements(new ServerBackup.Request(DB, type, part, file, "",
                copyOnly, false, true, "", true));
        assertEquals(2, s.admin().run(statements, true, line -> { }).join());
    }
}
