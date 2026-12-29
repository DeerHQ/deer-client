package deer.client.analysis.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.JsonFileStore;
import java.nio.file.Path;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ScheduleTest {
    private static final ZoneId ROMA = ZoneId.of("Europe/Rome");
    private static final ZoneId UTC = ZoneId.of("UTC");

    private static ZonedDateTime t(String local) {
        return ZonedDateTime.of(java.time.LocalDateTime.parse(local), ROMA);
    }

    @Test
    void laGiornalieraParteOggiSeLOraNonEPassataAltrimentiDomani() {
        Schedule s = Schedule.daily(LocalTime.of(3, 15));
        assertEquals(t("2026-06-01T03:15"), s.next(t("2026-06-01T01:00")));
        assertEquals(t("2026-06-02T03:15"), s.next(t("2026-06-01T03:15")));
        assertEquals(t("2026-06-02T03:15"), s.next(t("2026-06-01T20:00")));
    }

    @Test
    void laSettimanaleSceglieIlPrimoGiornoUtile() {
        Schedule s = Schedule.weekly(List.of(DayOfWeek.FRIDAY, DayOfWeek.MONDAY), LocalTime.of(8, 0));
        // 2026-06-03 è un mercoledì.
        assertEquals(t("2026-06-05T08:00"), s.next(t("2026-06-03T09:00")));
        assertEquals(t("2026-06-08T08:00"), s.next(t("2026-06-05T08:00")));
        assertEquals(List.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), s.days());
        assertThrows(IllegalArgumentException.class, () -> Schedule.weekly(List.of(), LocalTime.NOON));
    }

    @Test
    void ogniNMinutiSiAllineaAiMultipli() {
        Schedule s = Schedule.everyMinutes(15);
        assertEquals(t("2026-06-01T10:15"), s.next(t("2026-06-01T10:07")));
        assertEquals(t("2026-06-01T10:30"), s.next(t("2026-06-01T10:15")));
        assertThrows(IllegalArgumentException.class, () -> Schedule.everyMinutes(0));
    }

    @Test
    void ilCronUsaLEspressione() {
        Schedule s = Schedule.cron("0 */6 * * *");
        assertEquals(t("2026-06-01T12:00"), s.next(t("2026-06-01T07:00")));
        assertThrows(IllegalArgumentException.class, () -> Schedule.cron("ogni tanto"));
        assertThrows(IllegalArgumentException.class, () -> new Schedule(Schedule.Kind.DAILY, "25:00", null, 0, null));
    }

    @Test
    void ogniPianificazioneHaIlSuoCronQuandoEsiste() {
        assertEquals("15 3 * * *", Schedule.daily(LocalTime.of(3, 15)).asCron(UTC).orElseThrow());
        assertEquals("0 8 * * 1,5", Schedule.weekly(List.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), LocalTime.of(8, 0))
                .asCron(UTC).orElseThrow());
        assertEquals("*/20 * * * *", Schedule.everyMinutes(20).asCron(UTC).orElseThrow());
        assertEquals("0 */2 * * *", Schedule.everyMinutes(120).asCron(UTC).orElseThrow());
        assertEquals("0 0 * * *", Schedule.everyMinutes(1440).asCron(UTC).orElseThrow());
        assertTrue(Schedule.everyMinutes(7).asCron(UTC).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "Europe/Rome", "Asia/Kolkata", "Asia/Tokyo", "America/New_York"})
    void ilCronDiOgniNMinutiSiProponeSoloSeCoincideNelFuso(String id) {
        ZoneId zone = ZoneId.of(id);
        for (int minutes : List.of(5, 20, 30, 60, 120, 180, 360, 720, 1440)) {
            Schedule every = Schedule.everyMinutes(minutes);
            every.asCron(zone).ifPresent(cron -> {
                Schedule same = Schedule.cron(cron);
                for (String from : List.of("2027-01-15T00:05", "2027-07-15T00:05")) {
                    ZonedDateTime t = LocalDateTime.parse(from).atZone(zone);
                    for (int i = 0; i < 300; i++) {
                        ZonedDateTime next = every.next(t);
                        assertEquals(next, same.next(t), id + ", ogni " + minutes + " minuti");
                        t = next;
                    }
                }
            });
        }
        // Dove l'ora locale è sfasata, meglio nessuna riga che una a un'altra ora.
        assertEquals(id.equals("UTC"), Schedule.everyMinutes(1440).asCron(zone).isPresent());
        assertEquals(!id.equals("Asia/Kolkata"), Schedule.everyMinutes(60).asCron(zone).isPresent());
        assertEquals("*/30 * * * *", Schedule.everyMinutes(30).asCron(zone).orElseThrow());
    }

    @Test
    void laPianificazioneSiSalvaInJsonESiRilegge(@TempDir Path dir) throws Exception {
        ScheduleStore store = new ScheduleStore(dir);
        ScheduledJob job = new ScheduledJob("a1", ScheduledJob.Target.COMPOSITE, "Notte",
                Schedule.weekly(List.of(DayOfWeek.SUNDAY), LocalTime.of(23, 5)), true, false, 1000, 0);
        store.save(job);
        assertEquals(List.of(job), store.all());
        assertTrue(new JsonFileStore<>(dir.resolve("schedules.json"), ScheduleStore.Document.class).read()
                .isPresent());
        store.delete("a1");
        assertEquals(List.of(), store.all());
    }

    @Test
    void lAvvioRegistratoNonSovrascriveUnaModificaNeRicreaUnJobTolto(@TempDir Path dir) throws Exception {
        ManualClock clock = new ManualClock(Instant.ofEpochMilli(6000));
        ScheduleStore store = new ScheduleStore(dir, clock);
        ScheduledJob read = new ScheduledJob("a1", ScheduledJob.Target.COMPOSITE, "Notte",
                Schedule.everyMinutes(5), true, false, 1000, 0);
        store.save(read);
        // Dopo che il pianificatore ha letto il job, l'utente lo spegne.
        store.save(read.withEnabled(false));
        store.started("a1", 5000);
        assertEquals(List.of(read.withEnabled(false).withLastRun(5000)), store.all());
        // Un salvataggio preparato prima dell'avvio non riporta indietro l'ultimo avvio.
        store.save(read);
        assertEquals(List.of(read.withCreated(6000).withLastRun(5000)), store.all());
        store.delete("a1");
        store.started("a1", 9000);
        assertEquals(List.of(), store.all());
    }

    /** Un orologio che si sposta a mano. */
    static final class ManualClock extends Clock {
        Instant now;

        ManualClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ROMA;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void ilPianificatoreParteSoloQuandoEDovutoENonDueVolte() {
        ManualClock clock = new ManualClock(t("2026-06-01T09:58").toInstant());
        List<ScheduledJob> jobs = new ArrayList<>(List.of(new ScheduledJob("j", ScheduledJob.Target.SAVED_TASK,
                "Export", Schedule.everyMinutes(5), true, false, 0, 0)));
        List<String> ran = new ArrayList<>();
        Runnable[] finish = new Runnable[1];
        SchedulerCore core = new SchedulerCore(new SchedulerCore.Jobs() {
            @Override
            public List<ScheduledJob> all() {
                return List.copyOf(jobs);
            }

            @Override
            public void started(ScheduledJob job, Instant at) {
                jobs.set(0, job.withLastRun(at.toEpochMilli()));
            }
        }, (job, done) -> {
            ran.add(job.targetName());
            finish[0] = done;
        }, clock, e -> {
            throw new AssertionError(e);
        });
        assertEquals(Optional.of(t("2026-06-01T10:00")), core.nextRun(jobs.getFirst()));
        assertEquals(List.of(), core.tick());
        clock.now = t("2026-06-01T10:00:05").toInstant();
        assertEquals(1, core.tick().size());
        assertTrue(core.isRunning("j"));
        // Ancora in corso alle 10:05: non riparte.
        clock.now = t("2026-06-01T10:05:01").toInstant();
        assertEquals(List.of(), core.tick());
        finish[0].run();
        assertEquals(1, core.tick().size());
        assertEquals(List.of("Export", "Export"), ran);
        // Spenta, non parte più.
        jobs.set(0, jobs.getFirst().withEnabled(false));
        finish[0].run();
        clock.now = t("2026-06-01T11:00").toInstant();
        assertEquals(List.of(), core.tick());
    }

    @Test
    void leEsecuzioniPerseAdApplicazioneChiusaNonSiRecuperano() {
        ScheduledJob job = new ScheduledJob("j", ScheduledJob.Target.SAVED_TASK, "Export",
                Schedule.daily(LocalTime.of(3, 0)), true, false, t("2026-01-01T00:00").toInstant().toEpochMilli(), 0);
        Instant start = t("2026-06-01T10:00").toInstant();
        assertEquals(t("2026-06-02T03:00"), SchedulerCore.nextRun(job, start, ROMA).orElseThrow());
    }
}
