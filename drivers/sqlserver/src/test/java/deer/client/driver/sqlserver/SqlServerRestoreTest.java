package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.restore.BackupSet;
import deer.client.db.restore.RestorePlan;
import deer.client.db.restore.RestoreTarget;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Il comando per le pagine, che su un server vero non è ancora provato. */
class SqlServerRestoreTest {

    @Test
    void lePagineSiRipristinanoConLaCodaDelLog() {
        BackupSet full = new BackupSet("d", BackupSet.Type.FULL, null, null, "16", BigDecimal.ONE, BigDecimal.TEN,
                null, null, "A", "A", List.of("/b/full.bak"), 1, 1, false);
        RestorePlan plan = new RestorePlan(List.of(full), RestorePlan.Problem.NONE, null, null, null, null,
                RestoreTarget.LATEST);
        assertEquals(List.of(
                "BACKUP LOG [d] TO DISK = N'/b/coda.trn' WITH NORECOVERY, NOFORMAT",
                "RESTORE DATABASE [d] PAGE = N'1:57' FROM DISK = N'/b/full.bak' WITH FILE = 1, NORECOVERY",
                "RESTORE LOG [d] FROM DISK = N'/b/coda.trn' WITH NORECOVERY",
                "RESTORE DATABASE [d] WITH RECOVERY"),
                new SqlServerRestore().restorePart(plan, "d", List.of(), List.of("1:57"), "/b/coda.trn", ""));
    }
}
