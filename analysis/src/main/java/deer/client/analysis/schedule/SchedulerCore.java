package deer.client.analysis.schedule;

import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Il cuore del pianificatore, senza thread: a ogni {@link #tick()} guarda
 * quali attività sono dovute e le fa partire. Chi lo usa chiama
 * {@code tick} a intervalli regolari (l'applicazione ogni 20 secondi).
 * Un'attività già in corso non riparte; le esecuzioni perse mentre
 * l'applicazione era chiusa non si recuperano: la prima esecuzione si
 * calcola dall'ultima, dalla creazione o dall'avvio del pianificatore,
 * il più recente dei tre.
 */
public final class SchedulerCore {
    /** Chi conosce e aggiorna le attività. */
    public interface Jobs {
        /** Le attività pianificate. */
        List<ScheduledJob> all() throws Exception;

        /** Registra che l'attività è partita in quell'istante. */
        void started(ScheduledJob job, Instant at) throws Exception;
    }

    /** Chi esegue un'attività dovuta: deve chiamare {@code done} alla fine, anche se fallisce. */
    public interface Runner {
        void run(ScheduledJob job, Runnable done);
    }

    private final Jobs jobs;
    private final Runner runner;
    private final Clock clock;
    private final Instant startedAt;
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    /** Gli ultimi avvii di questo pianificatore: valgono anche se il file non si è potuto scrivere. */
    private final Map<String, Long> started = new ConcurrentHashMap<>();
    private final Consumer<Exception> errors;

    /**
     * @param errors riceve gli errori della lettura delle attività
     */
    public SchedulerCore(Jobs jobs, Runner runner, Clock clock, Consumer<Exception> errors) {
        this.jobs = jobs;
        this.runner = runner;
        this.clock = clock;
        this.startedAt = clock.instant();
        this.errors = errors;
    }

    /**
     * La prossima esecuzione di un'attività.
     *
     * @param since da quando contare: l'avvio del pianificatore
     * @return vuota se l'attività è spenta o non scatta più
     */
    public static Optional<ZonedDateTime> nextRun(ScheduledJob job, Instant since, java.time.ZoneId zone) {
        if (!job.enabled()) {
            return Optional.empty();
        }
        long base = Math.max(Math.max(job.lastRunMillis(), job.createdMillis()), since.toEpochMilli());
        ZonedDateTime from = ZonedDateTime.ofInstant(Instant.ofEpochMilli(base), zone);
        return Optional.ofNullable(job.schedule().next(from));
    }

    /** La prossima esecuzione, contando dall'avvio di questo pianificatore. */
    public Optional<ZonedDateTime> nextRun(ScheduledJob job) {
        long ran = started.getOrDefault(job.id(), 0L);
        return nextRun(ran > job.lastRunMillis() ? job.withLastRun(ran) : job, startedAt, clock.getZone());
    }

    /** Vero se l'attività sta girando. */
    public boolean isRunning(String id) {
        return running.contains(id);
    }

    /**
     * Fa partire le attività dovute.
     *
     * @return quelle partite
     */
    public List<ScheduledJob> tick() {
        List<ScheduledJob> all;
        try {
            all = jobs.all();
        } catch (Exception e) {
            errors.accept(e);
            return List.of();
        }
        Instant now = clock.instant();
        List<ScheduledJob> due = all.stream().filter(j -> !running.contains(j.id()))
                .filter(j -> nextRun(j).map(t -> !t.toInstant().isAfter(now)).orElse(false)).toList();
        for (ScheduledJob job : due) {
            running.add(job.id());
            started.put(job.id(), now.toEpochMilli());
            try {
                jobs.started(job, now);
            } catch (Exception e) {
                errors.accept(e);
            }
            try {
                runner.run(job.withLastRun(now.toEpochMilli()), () -> running.remove(job.id()));
            } catch (RuntimeException e) {
                running.remove(job.id());
                errors.accept(e);
            }
        }
        return due;
    }
}
