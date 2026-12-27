package deer.client.ai;

/**
 * Ciò che si manda al provider: le istruzioni di sistema e il messaggio
 * dell'utente, che contiene i metadati scelti. È esattamente il testo che
 * l'utente vede nell'anteprima prima di inviare.
 *
 * @param system le istruzioni per il modello
 * @param user il messaggio: contesto dello schema e richiesta
 * @param maxTokens il limite della risposta
 * @param jsonSchema lo schema JSON che la risposta deve rispettare, o {@code null}: lo usano solo i servizi
 *     compatibili con OpenAI, e va mandato solo a chi lo sa applicare, come {@code llama-server}
 */
public record AiPrompt(String system, String user, int maxTokens, String jsonSchema) {
    /** Il limite predefinito della risposta. */
    public static final int DEFAULT_MAX_TOKENS = 2048;

    /** Una richiesta senza vincoli sul formato della risposta. */
    public AiPrompt(String system, String user, int maxTokens) {
        this(system, user, maxTokens, null);
    }

    /** Rifiuta i testi nulli. */
    public AiPrompt {
        system = system == null ? "" : system;
        user = user == null ? "" : user;
        maxTokens = maxTokens <= 0 ? DEFAULT_MAX_TOKENS : maxTokens;
    }

    /** Il testo dell'anteprima: istruzioni e messaggio, come partono. */
    public String preview() {
        return "[system]\n" + system + "\n\n[user]\n" + user;
    }
}
