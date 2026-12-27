package deer.client.ai;

/** I protocolli che l'assistente sa parlare. Il servizio preciso lo sceglie {@link ProviderPreset}. */
public enum AiProviderKind {
    /** L'API Messages di Anthropic. */
    ANTHROPIC("anthropic"),
    /**
     * Un servizio con l'API «chat completions» compatibile con OpenAI, a un
     * indirizzo scelto dall'utente: anche un server locale.
     */
    OPENAI_COMPATIBLE("openai-compatible"),
    /** L'API nativa di Google Gemini ({@code generateContent}). */
    GEMINI("gemini");

    private final String id;

    AiProviderKind(String id) {
        this.id = id;
    }

    /** L'identificatore stabile, usato nella chiave dell'archivio delle credenziali. */
    public String id() {
        return id;
    }
}
