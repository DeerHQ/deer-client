package deer.client.engine;

import deer.client.db.DatabasePlugin.SourceDefinition;
import deer.client.db.DatabasePlugin.SourceSwap;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le istruzioni di uno script su una sessione, una alla volta, fino al primo
 * errore. Chi toglie un oggetto per ricrearlo dà la definizione che lo
 * rimette: parte se l'errore, o l'annullamento, arriva a oggetto già tolto, anche quando quello nuovo c'è ma
 * non è completo. Le istruzioni che la definizione ha intorno valgono per tutto lo script: quelle di prima
 * partono per prime, così se non riescono non si è ancora tolto nulla.
 */
public final class StatementRun {
    private static final Logger LOG = LoggerFactory.getLogger(StatementRun.class);

    /** Che cosa è successo a ciò che la prima istruzione ha tolto. */
    public enum Restored {
        /** Non c'era niente da rimettere. */
        NOT_NEEDED,
        /** La definizione di prima è tornata. */
        DONE,
        /** La definizione di prima non è più nel database: {@link #restoreError}. */
        FAILED
    }

    private final List<String> statements;
    private final ExecutionOptions options;
    private final SourceDefinition restore;
    private final boolean whole;
    private final SourceSwap checkedSwap;
    private volatile Restored restored = Restored.NOT_NEEDED;
    private volatile Throwable restoreError;
    /** Vero quando lo script è finito, bene o male: ciò che segue non si ferma. */
    private volatile boolean finishing;
    private volatile DatabaseSession session;
    private volatile int executed;
    private volatile boolean cancelled;

    /** @param restore ciò che la prima istruzione toglie, o {@code null} */
    public StatementRun(List<String> statements, ExecutionOptions options, SourceDefinition restore) {
        this(statements, options, restore, false, null);
    }

    private StatementRun(List<String> statements, ExecutionOptions options, SourceDefinition restore, boolean whole,
            SourceSwap checkedSwap) {
        this.statements = List.copyOf(statements);
        this.options = options;
        this.restore = restore;
        this.whole = whole;
        this.checkedSwap = checkedSwap;
    }

    /** Le istruzioni riescono tutte o nessuna resta fatta: {@link DatabaseSession#executeWhole}. */
    public static StatementRun whole(List<String> statements, ExecutionOptions options) {
        return new StatementRun(statements, options, null, true, null);
    }

    /** Sostituisce un oggetto, con verifica nella transazione se richiesta dal driver. */
    public static StatementRun replace(SourceSwap swap, ExecutionOptions options) {
        return swap.checkedNode() == null ? new StatementRun(swap.statements(), options, swap.restore())
                : new StatementRun(swap.statements(), options, null, true, swap);
    }

    /** Esegue; il risultato è quante istruzioni. L'errore arriva a ripristino finito. */
    public CompletableFuture<Integer> start(CompletableFuture<DatabaseSession> connection) {
        return connection.thenCompose(s -> {
            session = s;
            if (whole) {
                return all(s);
            }
            CompletableFuture<Integer> chain = CompletableFuture.completedFuture(0);
            for (String st : restore == null ? List.<String>of() : restore.before()) {
                chain = chain.thenCompose(n -> step(s, st).thenApply(r -> n));
            }
            for (String st : statements) {
                chain = chain.thenCompose(n -> step(s, st).thenApply(r -> executed = n + 1));
            }
            return chain.whenComplete((n, e) -> finishing = true)
                    .exceptionallyCompose(e -> s.clearFailure().handle((x, ignored) -> restore(s))
                            .thenCompose(Function.identity())
                            .thenCompose(x -> CompletableFuture.<Integer>failedFuture(e)))
                    .handle((n, e) -> after(s).thenCompose(x -> e == null ? CompletableFuture.completedFuture(n)
                            : CompletableFuture.<Integer>failedFuture(e)))
                    .thenCompose(Function.identity());
        });
    }

    private CompletableFuture<Integer> all(DatabaseSession s) {
        if (cancelled) {
            return CompletableFuture.failedFuture(new CancellationException());
        }
        java.util.function.IntConsumer progress = n -> executed = n;
        CompletableFuture<Integer> run = checkedSwap == null ? s.executeWhole(statements, options, progress)
                : s.executeSourceSwap(checkedSwap, options, progress);
        return run.exceptionallyCompose(e -> s.clearFailure().handle((x, ignored) -> e)
                .thenCompose(CompletableFuture::<Integer>failedFuture));
    }

    private CompletableFuture<?> step(DatabaseSession s, String sql) {
        return cancelled ? CompletableFuture.failedFuture(new CancellationException()) : s.execute(sql, options);
    }

    /** Ferma l'istruzione in corso; quelle dopo non partono. */
    public void cancel() {
        cancelled = true;
        DatabaseSession s = session;
        // Il ripristino non si ferma, né ciò che rimette la sessione com'era.
        if (s != null && !finishing) {
            s.cancel();
        }
    }

    public boolean cancelled() {
        return cancelled;
    }

    /** Quante istruzioni sono riuscite, senza contare il ripristino; con {@link #whole} anche se poi annullate. */
    public int executed() {
        return executed;
    }

    /** La sessione, {@code null} finché non è aperta. */
    public DatabaseSession session() {
        return session;
    }

    public Restored restored() {
        return restored;
    }

    /** Perché il ripristino non è riuscito, o {@code null}. */
    public Throwable restoreError() {
        return restoreError;
    }

    /** Rimette ciò che è stato tolto; non fallisce mai, com'è andata lo dice {@link #restored}. */
    private CompletableFuture<Void> restore(DatabaseSession s) {
        if (restore == null || executed == 0) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<?> chain = CompletableFuture.completedFuture(null);
        if (executed > 1 || cancelled) {
            // L'oggetto nuovo c'è, o può esserci: un server può finire anche ciò che si è fermato.
            // Se non c'è, toglierlo può non riuscire e non importa.
            chain = s.execute(statements.getFirst(), options)
                    .handle((x, error) -> error == null ? CompletableFuture.<Void>completedFuture(null)
                            : s.clearFailure().exceptionally(ignored -> null))
                    .thenCompose(Function.identity());
        }
        chain = chain.thenCompose(x -> s.execute(restore.text(), options));
        for (String st : restore.complete()) {
            chain = chain.thenCompose(x -> s.execute(st, options));
        }
        return chain.handle((x, error) -> {
            restored = error == null ? Restored.DONE : Restored.FAILED;
            restoreError = error;
            return error == null ? CompletableFuture.<Void>completedFuture(null)
                    : s.clearFailure().exceptionally(ignored -> null);
        }).thenCompose(Function.identity());
    }

    /** Rimette la sessione com'era; non fallisce mai. */
    private CompletableFuture<Void> after(DatabaseSession s) {
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (String st : restore == null ? List.<String>of() : restore.after()) {
            chain = chain.thenCompose(x -> s.execute(st, options).<Void>thenApply(r -> null).exceptionally(e -> {
                LOG.warn("Dopo la sostituzione la sessione non è tornata com'era: {}", e.getMessage());
                return null;
            }));
        }
        return chain;
    }
}
