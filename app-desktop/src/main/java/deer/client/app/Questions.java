package deer.client.app;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import javafx.application.Platform;

/**
 * Le domande di chi apre una connessione (driver, comandi, password, password
 * principale), una alla volta: chi ne apre due insieme non si trova una
 * finestra sopra l'altra. Ciò che serve per farle si legge prima, fuori dal
 * thread JavaFX.
 */
public final class Questions {
    private final Executor ui;
    private CompletableFuture<?> last = CompletableFuture.completedFuture(null);

    public Questions() {
        this(Platform::runLater);
    }

    /** @param ui il thread delle domande */
    Questions(Executor ui) {
        this.ui = ui;
    }

    /**
     * Fa la domanda sul thread JavaFX, quando a quelle chieste prima si è
     * risposto. Si può chiamare da ogni thread, ma quello JavaFX non deve
     * aspettare la risposta.
     */
    public synchronized <T> CompletableFuture<T> ask(Supplier<T> question) {
        CompletableFuture<T> answer = last.handle((ok, e) -> null).thenApplyAsync(ready -> question.get(), ui);
        last = answer;
        return answer;
    }
}
