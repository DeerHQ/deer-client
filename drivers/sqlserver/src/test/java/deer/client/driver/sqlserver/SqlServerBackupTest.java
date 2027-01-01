package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.backup.ServerBackup;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlServerBackupTest {
    private final ServerBackup backup = new SqlServerPlugin().serverBackup().orElseThrow();

    private static ServerBackup.Request request(ServerBackup.Type type, boolean copyOnly) {
        return new ServerBackup.Request("vendite", type, "", "/backup/l'ultimo.bak", "", copyOnly, false, true, "",
                true);
    }

    @Test
    void lIstruzioneESeguitaDallaVerifica() {
        var statements = backup.statements(request(ServerBackup.Type.FULL, true));
        assertEquals(2, statements.size());
        assertTrue(statements.get(0).sql().contains("N'/backup/l''ultimo.bak'"));
        assertTrue(statements.get(0).sql().contains("COPY_ONLY"));
        assertTrue(statements.get(1).sql().contains("RESTORE VERIFYONLY"));
    }

    @Test
    void senzaBackupCompletoOConRecuperoSempliceNonParte() {
        var overview = new ServerBackup.Overview(List.of(), List.of(), List.of(), List.of(), List.of(), 1, "x", false,
                false, true, true);
        assertEquals(2, backup.problems(overview, request(ServerBackup.Type.LOG, false)).size());
        assertEquals(1, backup.problems(overview, request(ServerBackup.Type.DIFFERENTIAL, false)).size());
        assertTrue(backup.problems(overview, request(ServerBackup.Type.FULL, false)).isEmpty());
    }
}
