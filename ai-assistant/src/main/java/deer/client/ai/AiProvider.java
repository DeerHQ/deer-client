package deer.client.ai;

import deer.client.core.Explanation;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Un servizio di modelli linguistici. Le chiamate sono asincrone e hanno un
 * tempo massimo; annullare il futuro restituito interrompe la richiesta HTTP.
 */
public interface AiProvider {

    /** Il nome del provider e del modello, da mostrare e da scrivere nel commento della query generata. */
    String describe();

    /**
     * Manda il prompt e aspetta la risposta intera.
     *
     * @return il testo della risposta, da leggere con {@link ReplyParser}; fallisce con {@link AiException},
     *     anche se il modello si è fermato al limite di token
     */
    CompletableFuture<String> send(AiPrompt prompt);

    /**
     * Manda una richiesta della conversazione e riceve la risposta a pezzi,
     * man mano che il modello la scrive (Server-Sent Events).
     *
     * @param onText riceve ogni pezzo di testo, su un thread del client HTTP
     * @return la risposta completa, con le eventuali chiamate di strumenti; fallisce con {@link AiException}.
     *     Se il modello si è fermato al limite di token lo dice {@link ChatReply#truncated()}
     */
    default CompletableFuture<ChatReply> chat(ChatRequest request, Consumer<String> onText) {
        return CompletableFuture.failedFuture(new ExplainedAiException(Explanation.of(AiProblem.NO_CONVERSATION)));
    }

    /**
     * I modelli che il servizio offre, se li elenca.
     *
     * @return gli identificatori dei modelli, in ordine; fallisce con {@link AiException}
     */
    default CompletableFuture<List<String>> models() {
        return CompletableFuture.failedFuture(new ExplainedAiException(Explanation.of(AiProblem.NO_MODEL_LIST)));
    }
}
