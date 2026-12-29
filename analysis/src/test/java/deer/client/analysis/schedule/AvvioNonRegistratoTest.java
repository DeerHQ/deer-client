package deer.client.analysis.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Una scadenza parte una volta sola anche se il suo avvio non si riesce a scrivere. */
class AvvioNonRegistratoTest {
    @Test
    void seIlSalvataggioFallisceLaStessaScadenzaNonRiparte() {
        ScheduleTest.ManualClock clock = new ScheduleTest.ManualClock(Instant.parse("2026-06-01T07:59:00Z"));
        ScheduledJob job = new ScheduledJob("j", ScheduledJob.Target.COMPOSITE, "Pausa",
                Schedule.daily(LocalTime.of(10, 0)), true, false, clock.millis(), 0);
        List<Instant> runs = new ArrayList<>();
        List<Exception> errors = new ArrayList<>();
        SchedulerCore core = new SchedulerCore(new SchedulerCore.Jobs() {
            @Override
            public List<ScheduledJob> all() {
                return List.of(job);
            }

            @Override
            public void started(ScheduledJob started, Instant at) throws IOException {
                throw new IOException("disco pieno");
            }
        }, (started, done) -> {
            runs.add(clock.instant());
            done.run();
        }, clock, errors::add);

        clock.now = Instant.parse("2026-06-01T08:00:05Z");
        core.tick();
        clock.now = clock.now.plusSeconds(20);
        core.tick();
        assertEquals(List.of(Instant.parse("2026-06-01T08:00:05Z")), runs);
        assertEquals(1, errors.size());
        assertEquals(Instant.parse("2026-06-02T08:00:00Z"), core.nextRun(job).orElseThrow().toInstant());

        clock.now = Instant.parse("2026-06-02T08:00:01Z");
        core.tick();
        assertEquals(2, runs.size(), "la scadenza del giorno dopo parte");
    }
}
