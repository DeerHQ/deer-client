package deer.client.engine;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.ExecutionResult;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/**
 * Esegue uno script (per esempio letto da un file) su una sessione,
 * un'istruzione alla volta, dicendo a chi ascolta com'è andata ognuna. A un
 * errore si ferma o continua, a scelta; {@link #cancel()} ferma l'istruzione
 * in corso e non esegue le successive. Le istruzioni passano dalla stessa
 * {@link DatabaseSession#execute}: valgono sola lettura, transazioni e
 * modalità smart della connessione.
 */
public final class ScriptRunner {

    /**
     * L'esito di un'istruzione.
     *
     * @param index posizione, da 1
     * @param total istruzioni dello script
     * @param sql il testo
     * @param error il messaggio d'errore, vuoto se è andata bene
     * @param elapsed durata
     * @param count righe toccate o lette (della prima pagina), -1 se non note
     */
    public record Step(int index, int total, String sql, String error, Duration elapsed, long count,
            Explanation reason) {
        /** L'esito di un'istruzione senza un motivo del client. */
        public Step(int index, int total, String sql, String error, Duration elapsed, long count) {
            this(index, total, sql, error, elapsed, count, null);
        }

        public boolean ok() {
            return error.isEmpty();
        }
    }

    /**
     * Com'è finito lo script.
     *
     * @param executed istruzioni riuscite
     * @param failed istruzioni fallite
     * @param total istruzioni dello script
     * @param cancelled vero se l'utente l'ha fermato
     */
    public record Outcome(int executed, int failed, int total, boolean cancelled) {}

    private final DatabaseSession session;
    private volatile boolean cancelled;

    public ScriptRunner(DatabaseSession session) {
        this.session = session;
    }

    /** Le istruzioni di uno script, divise secondo il dialetto della connessione. */
    public static List<String> statements(String script, SqlFlavor flavor) {
        requireSupportedBatchSeparators(script, flavor, 0, script.length());
        return new SqlScriptSplitter(flavor).split(script).stream().map(SqlStatement::text).map(String::strip)
                .filter(s -> !s.isEmpty()).toList();
    }

    /** Prima di inviare qualsiasi istruzione, controlla i separatori nell'intervallo da eseguire. */
    public static void requireSupportedBatchSeparators(String script, SqlFlavor flavor, int from, int to) {
        if (new SqlLexer(flavor).hasCountedBatchSeparator(script, from, to)) {
            throw new ExplainedArgumentException(Explanation.of(EngineProblem.BATCH_COUNT_UNSUPPORTED));
        }
    }

    /** Ferma lo script: l'istruzione in corso si annulla e le altre non partono. */
    public void cancel() {
        cancelled = true;
        session.cancel();
    }

    /**
     * Esegue le istruzioni in ordine.
     *
     * @param statements le istruzioni
     * @param stopOnError vero per fermarsi al primo errore
     * @param options conferme: lo script si conferma prima di partire, una volta sola
     * @param listener riceve l'esito di ogni istruzione, da un thread in background
     */
    public CompletableFuture<Outcome> run(List<String> statements, boolean stopOnError, ExecutionOptions options,
            Consumer<Step> listener) {
        List<String> list = List.copyOf(statements);
        CompletableFuture<Outcome> result = CompletableFuture.supplyAsync(() -> {
            int ok = 0;
            int failed = 0;
            for (int i = 0; i < list.size(); i++) {
                if (cancelled) {
                    return new Outcome(ok, failed, list.size(), true);
                }
                String sql = list.get(i);
                long start = System.nanoTime();
                try {
                    ExecutionResult r = session.execute(sql, options).join();
                    long count = switch (r) {
                        case ExecutionResult.Rows rows -> rows.rows().size();
                        case ExecutionResult.Update u -> u.count();
                    };
                    ok++;
                    listener.accept(new Step(i + 1, list.size(), sql, "", Duration.ofNanos(System.nanoTime() - start),
                            count));
                } catch (CompletionException | java.util.concurrent.CancellationException e) {
                    failed++;
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    String message = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
                    listener.accept(new Step(i + 1, list.size(), sql, message,
                            Duration.ofNanos(System.nanoTime() - start), -1,
                            Explanation.find(cause).orElse(null)));
                    if (stopOnError || cancelled) {
                        return new Outcome(ok, failed, list.size(), cancelled);
                    }
                }
            }
            return new Outcome(ok, failed, list.size(), cancelled);
        }, r -> Thread.ofVirtual().name("script").start(r));
        return result;
    }
}
