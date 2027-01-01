package deer.client.sqltools.why;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Conta i passi di un imbuto, uno alla volta, e controlla le cause dei passi che perdono o moltiplicano righe. */
public final class FunnelRun {
    /** Esegue un conteggio. */
    @FunctionalInterface
    public interface Counter {
        long count(String sql) throws Exception;
    }

    public enum Verdict { SAME, REDUCES, ZEROES, MULTIPLIES, FAILED }

    /** Una causa con il dato che la sostiene; {@code sql} è {@code null} se si legge dal testo. */
    public record Finding(RowFunnel.Cause cause, long rows, String sql) {}

    /**
     * @param index la posizione del passo
     * @param rows le righe contate, -1 se il conteggio è fallito
     * @param error il messaggio del database, o vuoto
     */
    public record Result(int index, long rows, Verdict verdict, List<Finding> findings, String error) {}

    private FunnelRun() {}

    /** Si ferma al primo passo che non riesce a contare o quando {@code stopped} è vero. */
    public static List<Result> run(List<RowFunnel.Step> steps, Counter counter, BooleanSupplier stopped,
            Consumer<Result> onStep) {
        List<Result> out = new ArrayList<>();
        long previous = -1;
        for (int i = 0; i < steps.size() && !stopped.getAsBoolean(); i++) {
            RowFunnel.Step step = steps.get(i);
            long rows;
            try {
                rows = counter.count(step.countSql());
            } catch (Exception e) {
                if (!stopped.getAsBoolean()) {
                    Result failed = new Result(i, -1, Verdict.FAILED, List.of(), String.valueOf(e.getMessage()));
                    out.add(failed);
                    onStep.accept(failed);
                }
                break;
            }
            Verdict verdict = rows == 0 && previous != 0 ? Verdict.ZEROES
                    : previous >= 0 && rows > previous ? Verdict.MULTIPLIES
                    : previous >= 0 && rows < previous ? Verdict.REDUCES : Verdict.SAME;
            List<Finding> findings = verdict == Verdict.SAME ? List.of() : findings(step, verdict, counter, stopped);
            Result result = new Result(i, rows, verdict, findings, "");
            out.add(result);
            onStep.accept(result);
            previous = rows;
        }
        return out;
    }

    private static List<Finding> findings(RowFunnel.Step step, Verdict verdict, Counter counter,
            BooleanSupplier stopped) {
        List<Finding> found = new ArrayList<>();
        for (RowFunnel.Probe probe : step.probes()) {
            boolean duplicate = probe.cause() == RowFunnel.Cause.DUPLICATE_KEY;
            if (stopped.getAsBoolean() || duplicate != (verdict == Verdict.MULTIPLIES)) {
                continue;
            }
            if (probe.countSql() == null) {
                found.add(new Finding(probe.cause(), 0, null));
                continue;
            }
            try {
                long n = counter.count(probe.countSql());
                if (probe.whenZero() ? n == 0 : n > 0) {
                    found.add(new Finding(probe.cause(), n, probe.countSql()));
                }
            } catch (Exception e) {
                // Un controllo che il database rifiuta (TRIM su un numero, sottoquery correlata) non dice niente.
            }
        }
        return found;
    }
}
