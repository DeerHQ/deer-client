package deer.client.ai;

import java.util.List;

/**
 * Una richiesta della conversazione: istruzioni, messaggi e strumenti. È ciò
 * che parte, e che l'anteprima mostra con {@link #preview()}.
 *
 * @param system le istruzioni per il modello, con il contesto scelto dall'utente
 * @param messages la conversazione fin qui; l'ultimo è dell'utente
 * @param tools gli strumenti offerti; vuota se il modello non li usa
 * @param maxTokens il limite della risposta
 */
public record ChatRequest(String system, List<ChatMessage> messages, List<ToolSpec> tools, int maxTokens) {

    /** Copia le liste. */
    public ChatRequest {
        system = system == null ? "" : system;
        // Il modello che ha scritto ciascuna risposta serve al commento nell'editor e resta sul computer.
        messages = messages.stream().map(m -> m.source().isEmpty() ? m : m.withSource("")).toList();
        tools = tools == null ? List.of() : List.copyOf(tools);
        maxTokens = maxTokens <= 0 ? AiPrompt.DEFAULT_MAX_TOKENS : maxTokens;
    }

    /** Una richiesta di un messaggio solo, da un prompt. */
    public static ChatRequest of(AiPrompt prompt) {
        return new ChatRequest(prompt.system(), List.of(ChatMessage.user(prompt.user())), List.of(),
                prompt.maxTokens());
    }

    /** Il testo dell'anteprima: istruzioni, strumenti e messaggi come partono; le immagini per nome e dimensione. */
    public String preview() {
        StringBuilder out = new StringBuilder("[system]\n").append(system);
        if (!tools.isEmpty()) {
            out.append("\n\n[tools]");
            tools.forEach(t -> out.append("\n- ").append(t.name()).append(": ").append(t.description()));
        }
        for (ChatMessage m : messages) {
            out.append("\n\n[").append(m.role() == ChatMessage.Role.USER ? "user" : "assistant").append("]");
            for (ChatPart p : m.parts()) {
                switch (p) {
                    case ChatPart.Text t -> out.append('\n').append(t.text());
                    case ChatPart.Image i -> out.append("\n<").append(i.mediaType()).append(' ').append(i.name())
                            .append(", ").append(i.base64().length() * 3 / 4 / 1024).append(" KB>");
                    case ChatPart.ToolCall c -> out.append("\n<tool_use ").append(c.name()).append(' ')
                            .append(c.inputJson()).append('>');
                    case ChatPart.ToolResult r -> out.append("\n<tool_result ").append(r.name())
                            .append(r.error() ? " error" : "").append(">\n").append(r.content());
                }
            }
        }
        return out.toString();
    }
}
