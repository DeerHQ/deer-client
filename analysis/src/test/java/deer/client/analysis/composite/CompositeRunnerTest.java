package deer.client.analysis.composite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CompositeRunnerTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    private static CompositeTask task(boolean continueAfterFailure) {
        return new CompositeTask("Notte", List.of(CompositeTask.Step.script("c", "pulizia.sql", false),
                CompositeTask.Step.export("Export clienti", continueAfterFailure), CompositeTask.Step.waitFor(3),
                CompositeTask.Step.transfer("Copia", false)));
    }

    /** Parole di prova: le vere le dà l'applicazione. */
    private static final CompositeRunner.Texts TEXTS = new CompositeRunner.Texts() {
        @Override
        public String step(CompositeTask.Step step) {
            return step.kind() + " " + step.taskName();
        }

        @Override
        public String waiting(int seconds) {
            return "attesa " + seconds;
        }

        @Override
        public String interrupted() {
            return "interrotto";
        }

        @Override
        public String failed(String detail) {
            return "fallito: " + detail;
        }

        @Override
        public String continuing() {
            return "continua";
        }
    };

    private static CompositeRunner runner(List<String> done, List<Long> slept) {
        return new CompositeRunner((step, log) -> {
            done.add(step.kind().name());
            log.accept("eseguito " + step.kind());
            if (step.kind() == CompositeTask.Kind.EXPORT) {
                throw new IllegalStateException("cartella mancante");
            }
        }, slept::add, CLOCK, TEXTS);
    }

    @Test
    void unPassoFallitoFermaLAttivitaSalvoCheChiedaDiContinuare() {
        List<String> done = new ArrayList<>();
        List<Long> slept = new ArrayList<>();
        List<RunRecord> progress = new ArrayList<>();
        RunRecord stop = runner(done, slept).run(task(false), "manuale", () -> false, progress::add);
        assertEquals(RunRecord.Status.FAILED, stop.status());
        assertEquals(List.of(RunRecord.Status.OK, RunRecord.Status.FAILED, RunRecord.Status.SKIPPED,
                RunRecord.Status.SKIPPED), stop.steps().stream().map(RunRecord.StepRun::status).toList());
        assertTrue(stop.steps().get(1).log().contains("fallito: cartella mancante"),
                stop.steps().get(1).log().toString());
        assertEquals("EXPORT Export clienti", stop.steps().get(1).label());
        assertEquals(List.of(), slept);
        assertEquals(RunRecord.Status.RUNNING, progress.getFirst().status());
        assertEquals(RunRecord.Status.PENDING, progress.getFirst().steps().getFirst().status());

        done.clear();
        RunRecord go = runner(done, slept).run(task(true), "pianificata", () -> false, r -> { });
        assertEquals(RunRecord.Status.FAILED, go.status());
        assertEquals(List.of(RunRecord.Status.OK, RunRecord.Status.FAILED_CONTINUED, RunRecord.Status.OK,
                RunRecord.Status.OK), go.steps().stream().map(RunRecord.StepRun::status).toList());
        assertEquals(List.of(3000L), slept);
        assertEquals(3, done.size());
        // Le parole sono quelle date: il runner non ne ha di sue.
        assertEquals("continua", go.steps().get(1).log().getLast());
        assertEquals(List.of("attesa 3"), go.steps().get(2).log());
    }

    @Test
    void lAnnulloFermaIPassiSuccessivi() {
        List<String> done = new ArrayList<>();
        boolean[] cancel = {false};
        CompositeRunner r = new CompositeRunner((step, log) -> {
            done.add(step.kind().name());
            cancel[0] = true;
        }, ms -> { }, CLOCK, TEXTS);
        RunRecord run = r.run(task(true), "manuale", () -> cancel[0], x -> { });
        assertEquals(RunRecord.Status.CANCELLED, run.status());
        assertEquals(1, done.size());
        assertEquals(RunRecord.Status.CANCELLED, run.steps().getLast().status());
    }

    @Test
    void attivitaEStoriaSiSalvano(@TempDir Path dir) throws Exception {
        CompositeStore store = new CompositeStore(dir);
        store.save(task(true));
        assertEquals(task(true), store.byName("Notte").orElseThrow());
        RunHistory history = new RunHistory(dir);
        RunRecord run = runner(new ArrayList<>(), new ArrayList<>()).run(task(true), "cli", () -> false, x -> { });
        history.save(run);
        history.save(run);
        assertEquals(List.of(run), history.all());
        store.delete("Notte");
        assertEquals(List.of(), store.all());
    }
}
