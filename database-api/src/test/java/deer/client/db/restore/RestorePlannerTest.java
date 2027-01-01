package deer.client.db.restore;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** La scelta dei backup e il controllo della catena. */
class RestorePlannerTest {
    private static final LocalDateTime T = LocalDateTime.of(2027, 1, 1, 10, 0);

    private static BackupSet set(BackupSet.Type type, int minute, int first, int last, int base, String fork) {
        return new BackupSet("d", type, T.plusMinutes(minute), T.plusMinutes(minute), "16", BigDecimal.valueOf(first),
                BigDecimal.valueOf(last), BigDecimal.valueOf(first), BigDecimal.valueOf(base), fork, fork,
                List.of("f" + minute), 1, 1, false);
    }

    private final BackupSet full = set(BackupSet.Type.FULL, 0, 10, 20, 0, "A");
    private final BackupSet diff = set(BackupSet.Type.DIFFERENTIAL, 10, 30, 40, 10, "A");
    private final BackupSet log1 = set(BackupSet.Type.LOG, 5, 5, 25, 0, "A");
    private final BackupSet log2 = set(BackupSet.Type.LOG, 15, 25, 50, 0, "A");
    private final BackupSet log3 = set(BackupSet.Type.LOG, 20, 50, 70, 0, "A");

    @Test
    void completoDifferenzialeEILogNecessariFinoAllIstante() {
        RestorePlan plan = RestorePlanner.plan(List.of(full, diff, log1, log2, log3),
                RestoreTarget.at(T.plusMinutes(17)));
        assertEquals(RestorePlan.Problem.NONE, plan.problem());
        assertEquals(List.of(full, diff, log2, log3), plan.steps());
    }

    @Test
    void unLogMancanteSiDiceConLUltimoIstanteRaggiungibile() {
        RestorePlan plan = RestorePlanner.plan(List.of(full, log1, log3), RestoreTarget.LATEST);
        assertEquals(RestorePlan.Problem.MISSING_LOG, plan.problem());
        assertEquals(BigDecimal.valueOf(25), plan.missingFrom());
        assertEquals(BigDecimal.valueOf(50), plan.missingTo());
        assertEquals(T.plusMinutes(5), plan.reachable());
    }

    @Test
    void lePartiDiDueCateneNonSiMescolano() {
        BackupSet other = set(BackupSet.Type.LOG, 16, 25, 90, 0, "B");
        RestorePlan plan = RestorePlanner.plan(List.of(full, log1, other, log2, log3), RestoreTarget.LATEST);
        assertEquals(List.of(full, log1, log2, log3), plan.steps());
    }

    @Test
    void laTransazioneContrassegnataFermaAlLogCheLaContiene() {
        LogMark mark = new LogMark("m", T.plusMinutes(12), BigDecimal.valueOf(45));
        RestorePlan plan = RestorePlanner.plan(List.of(full, log1, log2, log3), RestoreTarget.at(mark));
        assertEquals(List.of(full, log1, log2), plan.steps());
    }
}
