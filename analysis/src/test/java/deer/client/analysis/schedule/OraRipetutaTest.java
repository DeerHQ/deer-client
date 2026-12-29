package deer.client.analysis.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Al ritorno all'ora solare le ore tra le 2 e le 3 ci sono due volte: una scadenza vale una volta. */
class OraRipetutaTest {
    private static final ZoneId ROMA = ZoneId.of("Europe/Rome");

    private static final List<Schedule> ALLE_DUE_E_MEZZA = List.of(Schedule.cron("30 2 * * *"),
            Schedule.daily(LocalTime.of(2, 30)), Schedule.weekly(List.of(DayOfWeek.values()), LocalTime.of(2, 30)));

    private static ZonedDateTime utc(String instant) {
        return Instant.parse(instant).atZone(ROMA);
    }

    @Test
    void ilRecuperoAlRisveglioNonSiRipeteVentiMinutiDopo() {
        for (Schedule schedule : ALLE_DUE_E_MEZZA) {
            ScheduleTest.ManualClock clock = new ScheduleTest.ManualClock(Instant.parse("2026-10-25T00:15:00Z"));
            ScheduledJob[] job = {new ScheduledJob("j", ScheduledJob.Target.COMPOSITE, "Pausa", schedule, true, false,
                    clock.millis(), 0)};
            List<Instant> runs = new ArrayList<>();
            SchedulerCore core = new SchedulerCore(new SchedulerCore.Jobs() {
                @Override
                public List<ScheduledJob> all() {
                    return List.of(job[0]);
                }

                @Override
                public void started(ScheduledJob started, Instant at) {
                    job[0] = started.withLastRun(at.toEpochMilli());
                }
            }, (started, done) -> {
                runs.add(clock.instant());
                done.run();
            }, clock, e -> {
                throw new AssertionError(e);
            });
            // 02:15 +02:00, poi il computer dorme fino alle 02:10 +01:00 e resta acceso per tutta l'ora.
            core.tick();
            for (Instant t = Instant.parse("2026-10-25T01:10:00Z"); t.isBefore(Instant.parse("2026-10-25T03:00:00Z"));
                    t = t.plusSeconds(20)) {
                clock.now = t;
                core.tick();
            }
            assertEquals(List.of(Instant.parse("2026-10-25T01:10:00Z")), runs, schedule.toString());
            assertEquals(utc("2026-10-26T01:30:00Z"), core.nextRun(job[0]).orElseThrow(), schedule.toString());
        }
    }

    @Test
    void laProssimaScadenzaEUgualeDaPrimaEDaDentroLOraRipetuta() {
        Schedule everyTwo = Schedule.cron("*/2 * * * *");
        ZonedDateTime three = utc("2027-10-31T02:00:00Z");
        assertEquals(three, everyTwo.next(utc("2027-10-31T00:58:00Z")), "dalle 02:58 +02:00");
        assertEquals(three, everyTwo.next(utc("2027-10-31T01:02:00Z")), "dalle 02:02 +01:00");
    }

    @Test
    void laPrimaDelleDueParteAncheDaPocoPrima() {
        for (Schedule schedule : ALLE_DUE_E_MEZZA) {
            assertEquals(utc("2026-10-25T00:30:00Z"), schedule.next(utc("2026-10-25T00:29:00Z")), schedule.toString());
        }
    }

    /** L'ora saltata a marzo resta com'era: si parte dopo il salto. */
    @Test
    void unOraSaltataParteDopoIlSalto() {
        for (Schedule schedule : ALLE_DUE_E_MEZZA) {
            assertEquals(utc("2026-03-29T01:30:00Z"), schedule.next(utc("2026-03-29T00:10:00Z")), schedule.toString());
        }
    }
}
