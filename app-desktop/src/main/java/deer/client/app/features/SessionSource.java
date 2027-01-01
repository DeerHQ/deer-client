package deer.client.app.features;

import deer.client.db.ExecutionResult;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Le sessioni del server, per {@link SessionManagerView}. Le query dipendono
 * dal motore: un'implementazione per database le scrive.
 */
public interface SessionSource {

    /** Le sessioni attive, una per riga. */
    CompletableFuture<ExecutionResult.Rows> list();

    /** Il nome della colonna che identifica la sessione, se c'è. */
    Optional<String> idColumn();

    /** Un avviso sull'ultima lettura, per esempio i permessi che mancano; vuoto se nessuno. */
    default String notice() {
        return "";
    }

    /** Vero se si può chiedere il piano in uso da una sessione. */
    default boolean hasPlan() {
        return false;
    }

    /** Il piano in uso dalla sessione, come testo. */
    default CompletableFuture<String> plan(String id) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException());
    }

    /** Annulla la query in corso della sessione. */
    CompletableFuture<Void> cancel(String id);

    /** Termina la sessione. */
    CompletableFuture<Void> terminate(String id);

    /** Vero se la query in corso di questa sessione si può annullare lasciandola aperta. */
    boolean canCancel(String id);

    /** Vero se questa sessione si può terminare. */
    boolean canTerminate(String id);
}
