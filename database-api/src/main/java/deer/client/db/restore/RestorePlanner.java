package deer.client.db.restore;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Sceglie completo, differenziale e log per arrivare a un punto, e controlla la
 * catena prima di cominciare. I log di un altro ramo di ripristino non entrano
 * nella sequenza.
 */
public final class RestorePlanner {
    private RestorePlanner() {}

    /** Il piano che parte da un backup completo. */
    public static RestorePlan plan(List<BackupSet> sets, RestoreTarget target) {
        List<BackupSet> fulls = sets.stream()
                .filter(s -> s.type() == BackupSet.Type.FULL && before(s, target))
                .sorted(Comparator.comparing(BackupSet::lastLsn).reversed())
                .toList();
        RestorePlan best = null;
        for (BackupSet full : fulls) {
            BackupSet diff = sets.stream()
                    .filter(s -> s.type() == BackupSet.Type.DIFFERENTIAL && before(s, target)
                            && s.databaseBackupLsn().compareTo(full.checkpointLsn()) == 0
                            && s.fork().equals(full.fork()))
                    .max(Comparator.comparing(BackupSet::lastLsn))
                    .orElse(null);
            List<BackupSet> base = diff == null ? List.of(full) : List.of(full, diff);
            RestorePlan plan = follow(sets, base, base.getLast().lastLsn(), base.getLast().fork(),
                    base.getLast().finish(), target);
            if (plan.complete()) {
                return plan;
            }
            if (best == null || plan.reachable().isAfter(best.reachable())) {
                best = plan;
            }
        }
        return best != null ? best
                : new RestorePlan(List.of(), RestorePlan.Problem.NO_FULL, null, null, null, null, target);
    }

    /**
     * Il piano che riprende un database lasciato in attesa: solo i log dal
     * punto in cui si era arrivati.
     */
    public static RestorePlan resume(List<BackupSet> sets, BigDecimal lsn, String fork, LocalDateTime restored,
            RestoreTarget target) {
        return follow(sets, List.of(), lsn, fork, restored, target);
    }

    private static boolean before(BackupSet s, RestoreTarget target) {
        if (target.mark() != null) {
            return s.lastLsn().compareTo(target.mark().lsn()) <= 0;
        }
        return target.time() == null || !s.finish().isAfter(target.time());
    }

    private static RestorePlan follow(List<BackupSet> sets, List<BackupSet> base, BigDecimal from, String branch,
            LocalDateTime finish, RestoreTarget target) {
        List<BackupSet> steps = new ArrayList<>(base);
        List<BackupSet> logs = sets.stream()
                .filter(s -> s.type() == BackupSet.Type.LOG)
                .sorted(Comparator.comparing(BackupSet::firstLsn))
                .toList();
        BigDecimal lsn = from;
        String fork = branch;
        LocalDateTime reachable = finish;
        // Il backup di partenza può già coincidere con l'istante chiesto.
        boolean reached = target.time() != null && finish != null && !finish.isBefore(target.time());
        while (!reached) {
            BackupSet next = next(logs, lsn, fork);
            if (next == null) {
                break;
            }
            steps.add(next);
            lsn = next.lastLsn();
            fork = next.fork();
            reachable = next.finish();
            if (target.mark() != null) {
                reached = next.lastLsn().compareTo(target.mark().lsn()) > 0;
            } else if (target.time() != null) {
                reached = !next.finish().isBefore(target.time());
            }
        }
        if (reached || target.mark() == null && target.time() == null && gap(logs, lsn, fork) == null) {
            return new RestorePlan(steps, RestorePlan.Problem.NONE, reachable, null, null, null, target);
        }
        BackupSet later = gap(logs, lsn, fork);
        if (later != null) {
            return new RestorePlan(steps, RestorePlan.Problem.MISSING_LOG, reachable, lsn, later.firstLsn(),
                    later.start(), target);
        }
        return new RestorePlan(steps, RestorePlan.Problem.BEYOND_LAST_BACKUP, reachable, null, null, null, target);
    }

    /** Il log che continua dal punto dato: prima quelli che restano sullo stesso ramo. */
    private static BackupSet next(List<BackupSet> logs, BigDecimal lsn, String fork) {
        BackupSet crossing = null;
        for (BackupSet log : logs) {
            if (log.firstLsn().compareTo(lsn) <= 0 && log.lastLsn().compareTo(lsn) > 0
                    && log.firstFork().equals(fork)) {
                if (log.fork().equals(fork)) {
                    return log;
                }
                crossing = log;
            }
        }
        return crossing;
    }

    /** Il primo log dello stesso ramo oltre un buco. */
    private static BackupSet gap(List<BackupSet> logs, BigDecimal lsn, String fork) {
        return logs.stream()
                .filter(l -> l.firstFork().equals(fork) && l.firstLsn().compareTo(lsn) > 0)
                .findFirst()
                .orElse(null);
    }
}
