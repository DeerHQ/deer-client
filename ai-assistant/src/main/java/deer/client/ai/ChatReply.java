package deer.client.ai;

import java.util.List;

/**
 * La risposta completa del modello a una richiesta della conversazione.
 *
 * @param text il testo
 * @param toolCalls gli strumenti che il modello chiede di usare; non partono da soli
 * @param stopReason perché il modello si è fermato, come lo dice il provider
 */
public record ChatReply(String text, List<ChatPart.ToolCall> toolCalls, String stopReason) {
    /** Copia la lista. */
    public ChatReply {
        text = text == null ? "" : text;
        toolCalls = List.copyOf(toolCalls);
        stopReason = stopReason == null ? "" : stopReason;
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
