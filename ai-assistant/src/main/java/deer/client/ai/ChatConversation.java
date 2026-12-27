package deer.client.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Una conversazione del pannello AI, una per connessione: i messaggi e il
 * contesto scelto dall'utente. Sta in memoria; se l'utente lo vuole si salva
 * su questo computer con {@link #toJson()}, senza le immagini.
 */
public final class ChatConversation {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<ChatMessage> messages = new ArrayList<>();
    private final List<ContextItem> context = new ArrayList<>();

    /** I messaggi, nell'ordine. */
    public List<ChatMessage> messages() {
        return List.copyOf(messages);
    }

    /** Il contesto scelto. */
    public List<ContextItem> context() {
        return List.copyOf(context);
    }

    /** Aggiunge un elemento al contesto; uno con la stessa etichetta e lo stesso tipo si sostituisce. */
    public void addContext(ContextItem item) {
        context.removeIf(c -> c.kind() == item.kind() && c.label().equals(item.label()));
        context.add(item);
    }

    /** Toglie un elemento dal contesto. */
    public void removeContext(ContextItem item) {
        context.remove(item);
    }

    /** Aggiunge un messaggio. */
    public void add(ChatMessage message) {
        messages.add(message);
    }

    /** Toglie l'ultimo messaggio, per una richiesta annullata prima della risposta. */
    public void removeLast() {
        if (!messages.isEmpty()) {
            messages.removeLast();
        }
    }

    /**
     * Le chiamate di strumenti dell'ultima risposta che non hanno ancora un esito.
     */
    public List<ChatPart.ToolCall> pendingToolCalls() {
        if (messages.isEmpty() || messages.getLast().role() != ChatMessage.Role.ASSISTANT) {
            return List.of();
        }
        return messages.getLast().toolCalls();
    }

    /**
     * Chiude le chiamate rimaste senza esito, come rifiutate: un provider non
     * accetta un nuovo messaggio dopo una chiamata senza risposta.
     *
     * @param reason il testo dell'esito
     */
    public void closePendingTools(String reason) {
        List<ChatPart.ToolCall> pending = pendingToolCalls();
        if (pending.isEmpty()) {
            return;
        }
        List<ChatPart> results = new ArrayList<>();
        for (ChatPart.ToolCall c : pending) {
            results.add(new ChatPart.ToolResult(c.id(), c.name(), reason, true));
        }
        messages.add(new ChatMessage(ChatMessage.Role.USER, results));
    }

    /** Svuota messaggi e contesto. */
    public void clear() {
        messages.clear();
        context.clear();
    }

    /** Vero se non c'è nessun messaggio. */
    public boolean isEmpty() {
        return messages.isEmpty();
    }

    /**
     * La richiesta da mandare: istruzioni con il contesto, tutti i messaggi e,
     * se il modello li usa, gli strumenti.
     */
    public ChatRequest request(PromptBuilder builder, String dialect, boolean tools) {
        return new ChatRequest(builder.chatSystem(dialect, ContextItem.render(context), tools), messages,
                tools ? AgentTools.specs() : List.of(), 4096);
    }

    /** Com'è adesso: chi la salva fuori dal thread dell'interfaccia non vede i messaggi che arrivano dopo. */
    public ChatConversation copy() {
        ChatConversation copy = new ChatConversation();
        copy.messages.addAll(messages);
        copy.context.addAll(context);
        return copy;
    }

    /** La conversazione come JSON, senza le immagini (restano il nome e il tipo). */
    public String toJson() {
        ObjectNode root = JSON.createObjectNode();
        root.put("format", 1);
        ArrayNode ctx = root.putArray("context");
        for (ContextItem c : context) {
            ctx.addObject().put("kind", c.kind().name()).put("label", c.label()).put("text", c.text());
        }
        ArrayNode msgs = root.putArray("messages");
        for (ChatMessage m : messages) {
            ObjectNode msg = msgs.addObject().put("role", m.role().name());
            if (!m.source().isEmpty()) {
                msg.put("source", m.source());
            }
            ArrayNode parts = msg.putArray("parts");
            for (ChatPart p : m.parts()) {
                switch (p) {
                    case ChatPart.Text t -> parts.addObject().put("type", "text").put("text", t.text());
                    case ChatPart.Image i -> parts.addObject().put("type", "text")
                            .put("text", "[" + i.mediaType() + " " + i.name() + "]");
                    case ChatPart.ToolCall c -> parts.addObject().put("type", "tool_call").put("id", c.id())
                            .put("name", c.name()).put("input", c.inputJson());
                    case ChatPart.ToolResult r -> parts.addObject().put("type", "tool_result")
                            .put("id", r.callId()).put("name", r.name()).put("content", r.content())
                            .put("error", r.error());
                }
            }
        }
        try {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Una conversazione salvata con {@link #toJson()}.
     *
     * @throws IOException se il testo non è una conversazione
     */
    public static ChatConversation fromJson(String json) throws IOException {
        JsonNode root = JSON.readTree(json);
        if (root == null || root.path("format").asInt() != 1) {
            throw new IOException("Formato della conversazione non riconosciuto");
        }
        ChatConversation c = new ChatConversation();
        for (JsonNode n : root.path("context")) {
            try {
                c.context.add(new ContextItem(ContextItem.Kind.valueOf(n.path("kind").asText()),
                        n.path("label").asText(), n.path("text").asText()));
            } catch (IllegalArgumentException e) {
                // Un tipo sconosciuto si salta.
            }
        }
        for (JsonNode n : root.path("messages")) {
            ChatMessage.Role role = "ASSISTANT".equals(n.path("role").asText()) ? ChatMessage.Role.ASSISTANT
                    : ChatMessage.Role.USER;
            List<ChatPart> parts = new ArrayList<>();
            for (JsonNode p : n.path("parts")) {
                switch (p.path("type").asText()) {
                    case "tool_call" -> parts.add(new ChatPart.ToolCall(p.path("id").asText(),
                            p.path("name").asText(), p.path("input").asText()));
                    case "tool_result" -> parts.add(new ChatPart.ToolResult(p.path("id").asText(),
                            p.path("name").asText(), p.path("content").asText(), p.path("error").asBoolean()));
                    default -> parts.add(new ChatPart.Text(p.path("text").asText()));
                }
            }
            c.messages.add(new ChatMessage(role, parts, n.path("source").asText("")));
        }
        return c;
    }
}
