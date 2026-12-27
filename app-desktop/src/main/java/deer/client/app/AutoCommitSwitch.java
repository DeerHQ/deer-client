package deer.client.app;

import deer.client.engine.DatabaseSession;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * Il passaggio tra commit automatico e manuale, uguale dalla barra di un
 * editor e dalla finestra «Transazione e isolamento». Riaccendere
 * l'auto-commit conferma ciò che è in sospeso: se c'è qualcosa, decide
 * l'utente.
 */
public final class AutoCommitSwitch {
    private AutoCommitSwitch() {}

    /**
     * Cambia modalità. Con modifiche in sospeso chiede: «Commit» le conferma,
     * «Rollback» le scarta e poi cambia, «Annulla» lascia tutto com'è. Si
     * chiama dal thread dell'interfaccia.
     *
     * @return vero se la modalità è quella chiesta, falso se l'utente ha annullato
     */
    public static CompletableFuture<Boolean> change(AppContext app, DatabaseSession session, boolean autoCommit) {
        return change(session, autoCommit, () -> TransactionPrompt.ask(app.sessions().nameOf(session)),
                Fx::later);
    }

    /** @param ask la domanda, fatta con {@code ui}: vero per commit, falso per rollback, null per annullare */
    static CompletableFuture<Boolean> change(DatabaseSession session, boolean autoCommit, Supplier<Boolean> ask,
            Executor ui) {
        if (!autoCommit) {
            return session.setAutoCommit(false).thenApply(v -> true);
        }
        if (session.transactionPending()) {
            return decide(session, ask, ui);
        }
        return turnOn(session, ask, ui);
    }

    /** Un'istruzione ancora in corso può lasciare modifiche: lo sa la sessione, quando arriva il suo turno. */
    private static CompletableFuture<Boolean> turnOn(DatabaseSession session, Supplier<Boolean> ask, Executor ui) {
        return session.autoCommitUnlessPending().thenCompose(done -> done ? CompletableFuture.completedFuture(true)
                : CompletableFuture.supplyAsync(() -> decide(session, ask, ui), ui).thenCompose(f -> f));
    }

    private static CompletableFuture<Boolean> decide(DatabaseSession session, Supplier<Boolean> ask, Executor ui) {
        Boolean commit = ask.get();
        if (commit == null) {
            return CompletableFuture.completedFuture(false);
        }
        if (commit) {
            return session.setAutoCommit(true).thenApply(v -> true);
        }
        // Dopo il rollback si ricontrolla: un'altra scheda può aver già modificato qualcos'altro.
        return session.rollback().thenCompose(v -> turnOn(session, ask, ui));
    }
}
