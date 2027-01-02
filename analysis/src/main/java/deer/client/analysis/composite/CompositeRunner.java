package deer.client.analysis.composite;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Esegue un'attività composta un passo alla volta, sul thread di chi chiama:
 * le attese le fa da sé, gli altri passi li affida a un {@link StepExecutor}.
 * Un passo che fallisce ferma l'attività, salvo che chieda di continuare;
 * allora l'esito finale è comunque «fallito».
 */
public final class CompositeRunner {
    /** Chi esegue i passi che toccano i database e i file. */
    @FunctionalInterface
    public interface StepExecutor {
        /**
         * Esegue un passo.
         *
         * @param log riceve le righe del log del passo
         * @throws Exception se il passo fallisce
         */
        void execute(CompositeTask.Step step, Consumer<String> log) throws Exception;

        /** Gli elementi su cui ripetere il passo ({@link CompositeTask.Step#forEach()}). */
        default List<String> items(CompositeTask.Step step) throws Exception {
            throw new IllegalStateException(step.forEach());
        }

        /** Il valore di un passo {@link CompositeTask.Kind#SET}. */
        default String value(CompositeTask.Step step) throws Exception {
            return step.sql();
        }
    }

    /** Chi aspetta: {@link Thread#sleep} nell'applicazione, nulla nelle prove. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    /**
     * Le parole delle etichette dei passi e delle righe di log dell'esecuzione. Le dà chi usa il
     * {@code CompositeRunner}: questo modulo non traduce. Finiscono nella storia così come sono.
     */
    public interface Texts {
        /** Il nome breve di un passo. */
        String step(CompositeTask.Step step);

        /** La riga di un'attesa. */
        String waiting(int seconds);

        /** La riga di un passo interrotto. */
        String interrupted();

        /** La riga di un passo fallito, con il motivo. */
        String failed(String detail);

        /** La riga dopo un fallimento che non ferma l'attività. */
        String continuing();

        /** Che cosa dire di un errore di un passo: di base il suo messaggio. */
        default String error(Throwable error) {
            return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        }
    }

    private final StepExecutor executor;
    private final Sleeper sleeper;
    private final Clock clock;
    private final Texts texts;

    public CompositeRunner(StepExecutor executor, Sleeper sleeper, Clock clock, Texts texts) {
        this.executor = executor;
        this.sleeper = sleeper;
        this.clock = clock;
        this.texts = texts;
    }

    /**
     * Esegue l'attività.
     *
     * @param trigger chi l'ha fatta partire
     * @param cancelled vero quando l'utente annulla: il passo in corso finisce, gli altri non partono
     * @param progress riceve lo stato dopo ogni passo, anche quello iniziale
     * @return l'esecuzione finita
     */
    public RunRecord run(CompositeTask task, String trigger, BooleanSupplier cancelled, Consumer<RunRecord> progress) {
        String id = UUID.randomUUID().toString();
        long start = clock.millis();
        List<RunRecord.StepRun> done = new ArrayList<>();
        List<CompositeTask.Step> steps = task.steps();
        boolean failed = false;
        boolean stopped = false;
        boolean wasCancelled = false;
        Map<String, String> variables = new HashMap<>();
        boolean previousFailed = false;
        progress.accept(new RunRecord(id, task.name(), trigger, start, 0, RunRecord.Status.RUNNING, pending(steps, 0)));
        for (int i = 0; i < steps.size(); i++) {
            CompositeTask.Step step = steps.get(i);
            if (stopped || wasCancelled || cancelled.getAsBoolean()) {
                wasCancelled |= !stopped && cancelled.getAsBoolean();
                done.add(new RunRecord.StepRun(i + 1, texts.step(step), wasCancelled ? RunRecord.Status.CANCELLED
                        : RunRecord.Status.SKIPPED, 0, 0, List.of()));
                continue;
            }
            if (!StepFlow.holds(step.condition(), previousFailed, variables)) {
                done.add(new RunRecord.StepRun(i + 1, texts.step(step), RunRecord.Status.SKIPPED, 0, 0, List.of()));
                continue;
            }
            previousFailed = false;
            List<String> log = new ArrayList<>();
            long stepStart = clock.millis();
            RunRecord.Status status;
            try {
                if (step.kind() == CompositeTask.Kind.WAIT) {
                    log.add(texts.waiting(step.seconds()));
                    sleeper.sleep(step.seconds() * 1000L);
                } else {
                    Consumer<String> out = line -> {
                        synchronized (log) {
                            log.add(line);
                        }
                    };
                    boolean loop = !step.forEach().isBlank();
                    List<String> items = loop ? executor.items(StepFlow.substitute(step, variables))
                            : java.util.Collections.singletonList(null);
                    for (String item : items) {
                        if (cancelled.getAsBoolean()) {
                            break;
                        }
                        if (item != null) {
                            variables.put("item", item);
                            out.accept("${item} = " + item);
                        }
                        CompositeTask.Step now = StepFlow.substitute(step, variables);
                        if (step.kind() == CompositeTask.Kind.SET) {
                            variables.put(step.taskName(), executor.value(now));
                        } else {
                            executor.execute(now, out);
                        }
                    }
                }
                status = RunRecord.Status.OK;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.add(texts.interrupted());
                status = RunRecord.Status.CANCELLED;
                wasCancelled = true;
            } catch (Exception e) {
                log.add(texts.failed(texts.error(e)));
                failed = true;
                previousFailed = true;
                if (step.continueOnFailure()) {
                    status = RunRecord.Status.FAILED_CONTINUED;
                    log.add(texts.continuing());
                } else {
                    status = RunRecord.Status.FAILED;
                    stopped = true;
                }
            }
            done.add(new RunRecord.StepRun(i + 1, texts.step(step), status, stepStart, clock.millis(), log));
            List<RunRecord.StepRun> now = new ArrayList<>(done);
            now.addAll(pending(steps, i + 1));
            progress.accept(new RunRecord(id, task.name(), trigger, start, 0, RunRecord.Status.RUNNING, now));
        }
        RunRecord.Status overall = wasCancelled ? RunRecord.Status.CANCELLED
                : failed ? RunRecord.Status.FAILED : RunRecord.Status.OK;
        RunRecord end = new RunRecord(id, task.name(), trigger, start, clock.millis(), overall, done);
        progress.accept(end);
        return end;
    }

    private List<RunRecord.StepRun> pending(List<CompositeTask.Step> steps, int from) {
        List<RunRecord.StepRun> out = new ArrayList<>();
        for (int i = from; i < steps.size(); i++) {
            out.add(new RunRecord.StepRun(i + 1, texts.step(steps.get(i)), RunRecord.Status.PENDING, 0, 0, List.of()));
        }
        return out;
    }
}
