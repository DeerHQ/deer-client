package deer.client.app.objects;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin.SourceDefinition;
import deer.client.db.DatabasePlugin.SourceSwap;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.StatementRun;
import deer.client.sql.SqlClassifier;
import deer.client.sql.StatementKind;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;

/**
 * Uno {@link StatementRun} con i messaggi per l'utente: quante istruzioni ha
 * eseguito, e lo dice nell'errore, perché con l'auto-commit quelle prima
 * dell'errore restano fatte, a meno che si sia chiesto di eseguirle tutte o
 * nessuna; se ha rimesso ciò che aveva tolto.
 */
final class SqlRun {
    private final List<String> statements;
    private final SourceDefinition restore;
    private final boolean whole;
    private final StatementRun run;
    /** Vero quando un errore ha annullato anche le istruzioni riuscite: si può premere di nuovo «Esegui». */
    private volatile boolean undone;

    SqlRun(List<String> statements, ExecutionOptions options) {
        this(statements, options, false);
    }

    /** @param restore rimette ciò che la prima istruzione toglie */
    SqlRun(List<String> statements, ExecutionOptions options, SourceDefinition restore) {
        this(statements, options, false, restore);
    }

    SqlRun(SourceSwap swap, ExecutionOptions options) {
        this(swap.statements(), swap.checkedNode() != null, swap.restore(), StatementRun.replace(swap, options));
    }

    /**
     * @param whole vero per eseguirle tutte o nessuna ({@link DatabaseSession#executeWhole}). Un
     *     {@code COMMIT} scritto fra le istruzioni lo renderebbe falso: allora vanno una per una
     */
    SqlRun(List<String> statements, ExecutionOptions options, boolean whole) {
        this(statements, options, whole && statements.size() > 1
                && statements.stream().noneMatch(s -> SqlClassifier.classify(s) == StatementKind.TRANSACTION), null);
    }

    private SqlRun(List<String> statements, ExecutionOptions options, boolean whole, SourceDefinition restore) {
        this(statements, whole, restore,
                whole ? StatementRun.whole(statements, options) : new StatementRun(statements, options, restore));
    }

    private SqlRun(List<String> statements, boolean whole, SourceDefinition restore, StatementRun run) {
        this.statements = List.copyOf(statements);
        this.restore = restore;
        this.whole = whole;
        this.run = run;
    }

    /** Esegue; se non riesce, il messaggio dell'errore è già quello da mostrare. */
    CompletableFuture<Integer> start(CompletableFuture<DatabaseSession> connection) {
        return run.start(connection).exceptionallyCompose(e -> {
            if (run.session() == null) {
                // Una connessione che non si apre dice già che cosa non va.
                return CompletableFuture.failedFuture(e);
            }
            String text = failure(e);
            undone = whole;
            return CompletableFuture.failedFuture(new DatabaseException(text, e));
        });
    }

    /** Ferma l'istruzione in corso; quelle dopo non partono. */
    void cancel() {
        run.cancel();
    }

    int executed() {
        return undone ? 0 : run.executed();
    }

    /** Vero se l'oggetto è stato tolto e il ripristino non è riuscito. */
    boolean originalLost() {
        return run.restored() == StatementRun.Restored.FAILED;
    }

    /** «n istruzioni eseguite», e se la transazione è ancora aperta. */
    String outcome() {
        return withTransaction(I18n.t("tools.applied", run.executed()), run.session());
    }

    private String failure(Throwable error) {
        int executed = run.executed();
        int next = executed + 1;
        boolean stopped = Fx.unwrap(error) instanceof CancellationException;
        StringBuilder b = new StringBuilder(run.cancelled() ? I18n.t("sqlaction.cancelled") : "");
        if (!stopped) {
            // Riuscite tutte, può fallire la conferma: non è colpa di una in particolare.
            b.append(b.isEmpty() ? "" : "\n").append(statements.size() == 1 || executed == statements.size()
                    ? Fx.message(error)
                    : I18n.t("tools.applyFailed", next, statements.size(), statements.get(executed)) + "\n"
                            + Fx.message(error));
        }
        if (run.restored() != StatementRun.Restored.NOT_NEEDED) {
            b.append(b.isEmpty() ? "" : "\n").append(originalLost()
                    ? I18n.t("sqlaction.restoreFailed", Fx.message(run.restoreError()),
                            restore.complete().isEmpty() ? restore.text() : restore.script().strip())
                    : I18n.t("sqlaction.restored"));
        } else if (executed > 0) {
            b.append('\n').append(whole ? I18n.t("tools.applyUndone") : I18n.t("tools.applyDone", executed));
        }
        return withTransaction(b.toString(), run.session());
    }

    /** Il testo e, se la sessione ha modifiche non confermate, l'invito a chiudere la transazione. */
    private static String withTransaction(String text, DatabaseSession s) {
        return s != null && s.transactionPending() ? text + "\n" + I18n.t("data.savedInTransaction") : text;
    }
}
