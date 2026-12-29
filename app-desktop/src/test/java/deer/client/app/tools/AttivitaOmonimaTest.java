package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.schedule.Schedule;
import deer.client.analysis.schedule.ScheduledJob;
import deer.client.app.I18n;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Un'attività salvata non ne sostituisce una omonima senza chiederlo. */
class AttivitaOmonimaTest {
    private static SavedTasks.Task export(String table, String folder) {
        return new SavedTasks.Task("Riepilogo", SavedTasks.Kind.EXPORT, "dev",
                List.of(new SavedTasks.TableRef(null, null, table)), "CSV", folder, "", "", "", false, 0);
    }

    @Test
    void conIlNomeOccupatoIlFileNonCambia(@TempDir Path dir) throws Exception {
        SavedTasks store = new SavedTasks(dir);
        assertTrue(store.add(export("vendite", "export2")));
        assertFalse(store.add(export("reparti", "export3")));
        assertEquals(List.of(export("vendite", "export2")), new SavedTasks(dir).all());
        assertTrue(store.add(export("vendite", "export2")), "la stessa definizione non è un conflitto");
        store.save(export("reparti", "export3"));
        assertEquals(List.of(export("reparti", "export3")), new SavedTasks(dir).all());
    }

    @Test
    void laDomandaDiceChiEsegueLAttivita() {
        I18n.init("it");
        Schedule daily = Schedule.daily(LocalTime.of(20, 13));
        List<ScheduledJob> jobs = List.of(
                new ScheduledJob("a", ScheduledJob.Target.SAVED_TASK, "Riepilogo", daily, true, false, 0, 0),
                new ScheduledJob("b", ScheduledJob.Target.SAVED_TASK, "Riepilogo", daily, false, false, 0, 0),
                new ScheduledJob("c", ScheduledJob.Target.COMPOSITE, "Riepilogo", daily, true, false, 0, 0),
                new ScheduledJob("d", ScheduledJob.Target.SAVED_TASK, "Altra", daily, true, false, 0, 0));
        List<CompositeTask> composites = List.of(
                new CompositeTask("Notte", List.of(CompositeTask.Step.export("Riepilogo", false))),
                new CompositeTask("Pausa", List.of(CompositeTask.Step.waitFor(1))));
        assertEquals(List.of("Pianificazioni: ogni giorno alle 20:13", "Pianificazioni: ogni giorno alle 20:13 (spenta)",
                "Attività composte: Notte"), TaskUsers.lines(jobs, composites, "Riepilogo"));
    }
}
