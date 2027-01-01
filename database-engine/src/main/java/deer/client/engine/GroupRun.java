package deer.client.engine;

import java.util.List;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Lo stesso lavoro su più destinazioni, in serie o con un massimo in
 * parallelo, con una regola per gli errori.
 */
public final class GroupRun {
    /** Dopo un errore: fermati, continua o chiedi. */
    public enum OnError { STOP, CONTINUE, ASK }

    /** Com'è messa una destinazione. */
    public enum State { PENDING, RUNNING, OK, FAILED, SKIPPED }

    /** Il lavoro su una destinazione: vero se è riuscito; un'eccezione vale come falso. */
    @FunctionalInterface
    public interface Job<T> {
        boolean run(T target) throws Exception;
    }

    private record Done<T>(T target, boolean ok) { }

    private GroupRun() {}

    /**
     * Blocca il thread di chi chiama finché nulla è più in corso.
     *
     * @param parallel quante destinazioni insieme al massimo; 1 per andare in serie
     * @param tryOneFirst la prima va da sola, e se fallisce le altre non partono (con ASK si chiede)
     * @param stop vero quando l'utente ha fermato: ciò che è in corso finisce, il resto si salta
     * @param askContinue con ASK, chiede se continuare dopo l'errore su una destinazione
     * @param states riceve ogni cambio di stato
     */
    public static <T> void run(List<T> targets, int parallel, OnError rule, boolean tryOneFirst, Job<T> job,
            BooleanSupplier stop, Predicate<T> askContinue, BiConsumer<T, State> states) throws InterruptedException {
        int next = 0;
        int running = 0;
        boolean halted = false;
        boolean trial = tryOneFirst;
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            ExecutorCompletionService<Done<T>> results = new ExecutorCompletionService<>(pool);
            while (true) {
                int limit = trial ? 1 : Math.max(1, parallel);
                while (!halted && !stop.getAsBoolean() && running < limit && next < targets.size()) {
                    T target = targets.get(next++);
                    states.accept(target, State.RUNNING);
                    results.submit(() -> {
                        try {
                            return new Done<>(target, job.run(target));
                        } catch (Exception e) {
                            return new Done<>(target, false);
                        }
                    });
                    running++;
                }
                if (running == 0) {
                    break;
                }
                Done<T> done;
                try {
                    done = results.take().get();
                } catch (java.util.concurrent.ExecutionException e) {
                    throw new IllegalStateException(e.getCause());
                }
                running--;
                states.accept(done.target(), done.ok() ? State.OK : State.FAILED);
                if (!done.ok() && !halted && next < targets.size() && !stop.getAsBoolean()) {
                    halted = switch (rule) {
                        case STOP -> true;
                        case CONTINUE -> trial;
                        case ASK -> !askContinue.test(done.target());
                    };
                }
                trial = false;
            }
        }
        for (int i = next; i < targets.size(); i++) {
            states.accept(targets.get(i), State.SKIPPED);
        }
    }
}
