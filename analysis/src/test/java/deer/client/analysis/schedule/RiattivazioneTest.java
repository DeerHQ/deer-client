package deer.client.analysis.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Riattivata o spostata, una pianificazione segue l'anteprima: da adesso in poi. Le ore sono di Roma. */
class RiattivazioneTest {
    @TempDir
    Path dir;
    private final ScheduleTest.ManualClock clock = new ScheduleTest.ManualClock(Instant.parse("2026-06-01T07:59:00Z"));
    private final List<Instant> runs = new ArrayList<>();
    private ScheduleStore store;
    private SchedulerCore core;

    @BeforeEach
    void prepara() {
        store = new ScheduleStore(dir, clock);
        core = new SchedulerCore(new SchedulerCore.Jobs() {
            @Override
            public List<ScheduledJob> all() throws Exception {
                return store.all();
            }

            @Override
            public void started(ScheduledJob job, Instant at) throws Exception {
                store.started(job.id(), at.toEpochMilli());
            }
        }, (job, done) -> {
            runs.add(clock.instant());
            done.run();
        }, clock, e -> {
            throw new AssertionError(e);
        });
    }

    private void tick(String instant) {
        clock.now = Instant.parse(instant);
        core.tick();
    }

    private ScheduledJob daily(int hour, boolean enabled) {
        return new ScheduledJob("j", ScheduledJob.Target.COMPOSITE, "Pausa", Schedule.daily(LocalTime.of(hour, 0)),
                enabled, false, clock.millis(), 0);
    }

    /** Salva e controlla che la scadenza vera sia quella che il dialogo mostra. */
    private void saveAsShown(ScheduledJob job) throws Exception {
        ZonedDateTime shown = SchedulerCore.nextRun(job, clock.instant(), clock.getZone()).orElseThrow();
        store.save(job);
        assertEquals(shown, core.nextRun(store.all().getFirst()).orElseThrow());
    }

    @Test
    void laScadenzaPassataDaSpentaNonSiRecupera() throws Exception {
        store.save(daily(10, false));
        tick("2026-06-01T08:00:05Z");
        clock.now = Instant.parse("2026-06-01T08:01:00Z");
        saveAsShown(store.all().getFirst().withEnabled(true));
        tick("2026-06-01T08:01:05Z");
        assertEquals(List.of(), runs);
        tick("2026-06-02T08:00:05Z");
        assertEquals(1, runs.size());
    }

    @Test
    void unOrarioSpostatoAPrimaDiAdessoParteDomani() throws Exception {
        store.save(daily(18, true));
        clock.now = Instant.parse("2026-06-01T10:00:00Z");
        saveAsShown(daily(11, true));
        tick("2026-06-01T10:00:05Z");
        assertEquals(List.of(), runs);
    }

    @Test
    void salvareSenzaCambiareOrarioNonPerdeLaScadenzaDovuta() throws Exception {
        ScheduledJob job = daily(10, true);
        store.save(job);
        clock.now = Instant.parse("2026-06-01T08:00:01Z");
        store.save(job);
        tick("2026-06-01T08:00:05Z");
        assertEquals(1, runs.size());
    }
}
