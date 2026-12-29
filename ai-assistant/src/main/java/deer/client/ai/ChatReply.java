package deer.client.ai;

import java.util.List;
import java.util.Set;

/**
 * La risposta completa del modello a una richiesta della conversazione.
 *
 * @param text il testo
 * @param toolCalls gli strumenti che il modello chiede di usare; non partono da soli
 * @param stopReason perché il modello si è fermato, come lo dice il provider
 */
public record ChatReply(String text, List<ChatPart.ToolCall> toolCalls, String stopReason) {
    /** Come i provider chiamano il limite di token, della risposta o del contesto. */
    private static final Set<String> LIMITS = Set.of("length", "max_tokens", "MAX_TOKENS",
            "model_context_window_exceeded");

    /** Copia la lista. */
    public ChatReply {
        text = text == null ? "" : text;
        toolCalls = List.copyOf(toolCalls);
        stopReason = stopReason == null ? "" : stopReason;
    }

    /** Vero se il modello si è fermato al limite di token: il testo è solo l'inizio della risposta. */
    public boolean truncated() {
        return stoppedByLimit(stopReason);
    }

    static boolean stoppedByLimit(String stopReason) {
        return LIMITS.contains(stopReason);
    }

    /** Il messaggio da aggiungere alla conversazione. */
    public ChatMessage message() {
        java.util.ArrayList<ChatPart> parts = new java.util.ArrayList<>();
        if (!text.isEmpty()) {
            parts.add(new ChatPart.Text(text));
        }
        parts.addAll(toolCalls);
        return new ChatMessage(ChatMessage.Role.ASSISTANT, parts);
    }
}
