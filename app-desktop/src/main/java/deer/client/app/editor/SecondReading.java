package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.db.ExecutionResult;
import deer.client.db.plan.PlanCapture;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Il piano misurato quando non basta un'esecuzione sola. Vale solo per le query che leggono: ciò che
 * modifica non si esegue mai una seconda volta.
 */
final class SecondReading {
    private static final Pattern READ = Pattern
            .compile("(?s)^(?:\\s|\\(|--[^\\n]*\\n|/\\*.*?\\*/)*(?:SELECT|WITH)\\b.*", Pattern.CASE_INSENSITIVE);

    private SecondReading() {}

    /** Testi, nomi tra virgolette e commenti: dentro, una parola non è un comando. */
    private static final Pattern QUOTED = Pattern
            .compile("(?s)'[^']*'|\"[^\"]*\"|`[^`]*`|\\[[^\\]]*\\]|--[^\\n]*|/\\*.*?\\*/");
    private static final Pattern CHANGES = Pattern.compile("(?i)\\b(?:INSERT|UPDATE|DELETE|MERGE|UPSERT|EXEC|EXECUTE|CALL"
            + "|CREATE|ALTER|DROP|TRUNCATE|INTO|DECLARE|SET|GRANT|REVOKE|NEXTVAL|SETVAL|NEXT\\s+VALUE)\\b|;\\s*\\S");

    /**
     * Vero per un'istruzione che si può ripetere: una query sola, senza niente che scriva. Nel dubbio no:
     * un lotto può modificare senza dirlo nei risultati.
     */
    static boolean repeatable(String sql) {
        return READ.matcher(sql).matches() && !CHANGES.matcher(QUOTED.matcher(sql).replaceAll(" x ")).find();
    }

    /**
     * Per i motori che misurano solo con un comando a parte: prima il piano, poi l'esecuzione, che così
     * tiene il suo cursore. Un piano che non riesce non ferma l'istruzione.
     *
     * @param plan riceve il piano sul thread JavaFX, prima del risultato
     * @param failed riceve l'errore del piano sul thread JavaFX
     */
    static CompletableFuture<ExecutionResult> planFirst(DatabaseSession session, String sql, ExecutionOptions options,
            Supplier<CompletableFuture<ExecutionResult>> run, BooleanSupplier cancelled,
            Consumer<ExecutionResult.Rows> plan, Consumer<Throwable> failed) {
        return session.measureQuery(sql, options).handle((rows, error) -> {
            if (error == null) {
                javafx.application.Platform.runLater(() -> plan.accept(rows));
            } else if (cancelled.getAsBoolean()) {
                return CompletableFuture.<ExecutionResult>failedFuture(Fx.unwrap(error));
            } else {
                javafx.application.Platform.runLater(() -> failed.accept(error));
            }
            return run.get();
        }).thenCompose(next -> next);
    }

    /**
     * Per i motori che aggiungono il piano ai risultati e non tengono aperto il cursore: se la query ha
     * altre pagine, la si rilegge senza piano.
     *
     * @param plain le opzioni di un'esecuzione senza piano
     * @param repeated chiamata sul thread JavaFX quando la query si esegue di nuovo
     */
    static CompletableFuture<ExecutionResult> allPages(DatabaseSession session, String sql, ExecutionOptions plain,
            PlanCapture capture, CompletableFuture<ExecutionResult> measured, Runnable repeated) {
        return measured.thenCompose(received -> {
            MeasuredPlans.Split split = MeasuredPlans.split(received, capture);
            if (!(split.result().orElse(null) instanceof ExecutionResult.Rows rows && rows.hasMore()
                    && rows.cursor() == 0 && rows.following().isEmpty())) {
                return CompletableFuture.completedFuture(received);
            }
            javafx.application.Platform.runLater(repeated);
            return session.execute(sql, plain).thenApply(again -> again instanceof ExecutionResult.Rows r
                    ? r.withFollowing(List.copyOf(split.plans())) : again);
        });
    }
}
