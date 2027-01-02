package deer.client.db.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SchedulesTest {
    private static final ZoneId ROME = ZoneId.of("Europe/Rome");

    private static JobSchedule daily(LocalTime time) {
        return new JobSchedule("", "notte", true, JobSchedule.Kind.DAILY, 1, Set.of(), 0, 0,
                LocalDate.of(2027, 1, 1), time, null, null, 0, "", List.of());
    }

    @Test
    void lOraLegaleNonSpostaLOrarioDelServer() {
        ZonedDateTime after = ZonedDateTime.of(2027, 3, 27, 12, 0, 0, 0, ROME);
        List<ZonedDateTime> runs = Schedules.next(daily(LocalTime.of(8, 0)), after, 2);
        assertEquals(List.of(8, 8), runs.stream().map(ZonedDateTime::getHour).toList());
        assertEquals(Duration.ofHours(24), Duration.between(runs.get(0), runs.get(1)));
        // Le 2:30 del 28 marzo non esistono: la partenza slitta avanti di un'ora.
        assertEquals(3, Schedules.next(daily(LocalTime.of(2, 30)), after, 1).getFirst().getHour());
    }

    @Test
    void iPassiSaltatiSonoQuelliSenzaEsitoNellUltimaEsecuzione() {
        JobRun outcome = new JobRun(0, "job", null, null, ServerJob.Outcome.FAILED, "", "", "");
        JobRun failed = new JobRun(1, "uno", null, null, ServerJob.Outcome.FAILED, "errore", "", "");
        JobRun old = new JobRun(2, "due", null, null, ServerJob.Outcome.SUCCEEDED, "", "", "");
        assertEquals(List.of("due", "tre"),
                JobRun.notRun(List.of(outcome, failed, outcome, old), List.of("uno", "due", "tre")));
    }

    @Test
    void dueJobNelloStessoOrarioSiSovrappongono() {
        ZonedDateTime t = ZonedDateTime.of(2027, 1, 1, 2, 0, 0, 0, ROME);
        List<Schedules.Overlap> found = Schedules.overlaps(List.of(
                new Schedules.Planned("a", t, Duration.ofMinutes(10)),
                new Schedules.Planned("b", t.plusMinutes(5), null),
                new Schedules.Planned("c", t.plusHours(1), null)));
        assertEquals(List.of(new Schedules.Overlap("a", "b", t.plusMinutes(5))), found);
    }
}
