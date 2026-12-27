package deer.client.simulation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.Explanation;
import java.util.List;
import java.util.Optional;

/** Legge la risposta del modello: il primo oggetto JSON, anche se il modello l'ha messo tra recinti di codice. */
final class JsonReply {
    private static final ObjectMapper JSON = new ObjectMapper();

    private JsonReply() {}

    /**
     * L'oggetto JSON della risposta.
     *
     * @param reply il testo del modello
     * @return l'oggetto
     * @throws Invalid se non c'è un oggetto JSON leggibile, o se il modello ha risposto con un errore
     */
    static JsonNode parse(String reply) throws Invalid {
        if (reply == null || reply.isBlank()) {
            throw new Invalid(SimulationProblem.EMPTY_REPLY);
        }
        int start = reply.indexOf('{');
        int end = reply.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new Invalid(SimulationProblem.NO_JSON);
        }
        JsonNode node;
        try {
            node = JSON.readTree(reply.substring(start, end + 1));
        } catch (JsonProcessingException e) {
            throw new Invalid(SimulationProblem.INVALID_JSON, e.getOriginalMessage());
        }
        if (!node.isObject()) {
            throw new Invalid(SimulationProblem.NOT_OBJECT);
        }
        return node;
    }

    /** L'errore che il modello dichiara, se c'è. */
    static Optional<String> error(JsonNode node) {
        JsonNode e = node.get("error");
        return e == null || e.isNull() ? Optional.empty() : Optional.of(e.isTextual() ? e.asText() : e.toString());
    }

    /** La risposta non rispetta il contratto: va riprovata o rifiutata, mai mostrata. */
    static final class Invalid extends Exception {
        private static final long serialVersionUID = 1L;

        private final transient Explanation problem;

        Invalid(SimulationProblem problem, Object... args) {
            this(List.of(Explanation.of(problem, args)));
        }

        /** @param problems i problemi della risposta, almeno uno */
        Invalid(List<Explanation> problems) {
            this(problems.stream().reduce((a, b) -> Explanation.of(SimulationProblem.ALSO, a, b)).orElseThrow());
        }

        private Invalid(Explanation problem) {
            super(problem.message());
            this.problem = problem;
        }

        /** Tutti i problemi in un motivo solo; {@link #getMessage()} è il suo testo italiano, per il modello. */
        Explanation problem() {
            return problem;
        }
    }
}
