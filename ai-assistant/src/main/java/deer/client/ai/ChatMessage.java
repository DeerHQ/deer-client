package deer.client.ai;

import java.util.List;

/**
 * Un messaggio della conversazione.
 *
 * @param role chi lo manda
 * @param parts testo, immagini, chiamate di strumenti ed esiti
 * @param source il modello che ha prodotto la risposta, vuoto se sconosciuto o se parla l'utente
 */
public record ChatMessage(Role role, List<ChatPart> parts, String source) {

    /** Chi parla. */
    public enum Role {
        USER,
        ASSISTANT
    }

    /** Un messaggio senza indicazione del modello. */
    public ChatMessage(Role role, List<ChatPart> parts) {
        this(role, parts, "");
    }

    /** Copia la lista. */
    public ChatMessage {
        parts = List.copyOf(parts);
        source = role == Role.ASSISTANT && source != null ? source.strip() : "";
    }

    /** La stessa risposta con la provenienza della richiesta che l'ha prodotta. */
    public ChatMessage withSource(String source) {
        return new ChatMessage(role, parts, source);
    }

    /** Un messaggio di solo testo dell'utente. */
    public static ChatMessage user(String text) {
        return new ChatMessage(Role.USER, List.of(new ChatPart.Text(text)));
    }

    /** Un messaggio di solo testo del modello. */
    public static ChatMessage assistant(String text) {
        return new ChatMessage(Role.ASSISTANT, List.of(new ChatPart.Text(text)));
    }

    /** Il testo del messaggio, senza immagini e strumenti. */
    public String text() {
        StringBuilder out = new StringBuilder();
        for (ChatPart p : parts) {
            if (p instanceof ChatPart.Text t) {
                out.append(t.text());
            }
        }
        return out.toString();
    }

    /** Le chiamate di strumenti del messaggio. */
    public List<ChatPart.ToolCall> toolCalls() {
        return parts.stream().filter(ChatPart.ToolCall.class::isInstance).map(ChatPart.ToolCall.class::cast)
                .toList();
    }
}
