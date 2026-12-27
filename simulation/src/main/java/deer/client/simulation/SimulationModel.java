package deer.client.simulation;

import java.util.concurrent.CompletableFuture;

/**
 * Il modello che inventa le righe: un servizio che riceve istruzioni e
 * richiesta e restituisce il testo della risposta. Nell'applicazione è il
 * modello interno o un servizio locale compatibile con OpenAI, come Ollama;
 * nei test un modello finto. Annullare il futuro interrompe la richiesta.
 */
@FunctionalInterface
public interface SimulationModel {
    /**
     * @param system le istruzioni, con la versione del contratto
     * @param user la richiesta: solo schema, righe già simulate e istruzione
     * @return il testo della risposta
     */
    CompletableFuture<String> ask(String system, String user);

    /**
     * Come {@link #ask(String, String)}, con lo schema JSON che la risposta
     * deve rispettare. Chi non lo sa applicare lo ignora: la risposta si
     * controlla comunque.
     *
     * @param jsonSchema lo schema JSON della risposta
     */
    default CompletableFuture<String> ask(String system, String user, String jsonSchema) {
        return ask(system, user);
    }
}
