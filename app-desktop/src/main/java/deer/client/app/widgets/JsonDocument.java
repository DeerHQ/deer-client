package deer.client.app.widgets;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeType;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import deer.client.app.I18n;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Un documento JSON da vedere ad albero e modificare, senza interfaccia: i
 * nodi si indicano con un percorso (chiavi e posizioni), si cambiano, si
 * aggiungono e si tolgono, e il documento si riscrive come JSON valido. Gli
 * errori di sintassi dicono riga e colonna.
 */
public final class JsonDocument {
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*");

    private JsonNode root;
    private final boolean pretty;

    /** Un errore di sintassi o una modifica impossibile. */
    public static final class JsonEditException extends Exception {
        private static final long serialVersionUID = 1L;

        /** Con il messaggio. */
        public JsonEditException(String message) {
            super(message);
        }
    }

    private JsonDocument(JsonNode root, boolean pretty) {
        this.root = root;
        this.pretty = pretty;
    }

    /**
     * Legge un testo JSON. Il documento si riscriverà indentato se il testo
     * andava a capo, compatto altrimenti.
     *
     * @throws JsonEditException con riga e colonna dell'errore
     */
    public static JsonDocument parse(String text) throws JsonEditException {
        String s = text == null ? "" : text.strip();
        if (s.isEmpty()) {
            throw new JsonEditException(I18n.t("json.doc.empty"));
        }
        try {
            return new JsonDocument(MAPPER.readTree(s), s.indexOf('\n') >= 0);
        } catch (JacksonException e) {
            throw new JsonEditException(describe(e));
        }
    }

    private static String describe(JacksonException e) {
        JsonLocation at = e.getLocation();
        String message = e.getOriginalMessage();
        int cut = message == null ? -1 : message.indexOf('\n');
        if (cut > 0) {
            message = message.substring(0, cut);
        }
        // Il motivo è quello di Jackson, in inglese; riga e colonna sono nella lingua.
        return at == null || at.getLineNr() < 0 ? String.valueOf(message)
                : I18n.t("json.doc.position", String.valueOf(at.getLineNr()), String.valueOf(at.getColumnNr()),
                        message);
    }

    /** La radice. */
    public JsonNode root() {
        return root;
    }

    /** Il documento come testo JSON: indentato o compatto come quello letto. */
    public String write() {
        try {
            return pretty ? MAPPER.writer().with(SerializationFeature.INDENT_OUTPUT).writeValueAsString(root)
                    : MAPPER.writeValueAsString(root);
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Il nodo al percorso, o {@code null} se non c'è. */
    public JsonNode at(List<Object> path) {
        JsonNode n = root;
        for (Object step : path) {
            if (n == null) {
                return null;
            }
            n = step instanceof Integer i ? (n.isArray() ? n.get(i) : null) : (n.isObject() ? n.get((String) step)
                    : null);
        }
        return n;
    }

    /** Il tipo di un nodo, in parole: oggetto, array, stringa, numero, booleano, null. */
    public static String typeName(JsonNode n) {
        JsonNodeType t = n == null ? JsonNodeType.MISSING : n.getNodeType();
        return switch (t) {
            case OBJECT, POJO -> "object";
            case ARRAY -> "array";
            case STRING, BINARY -> "string";
            case NUMBER -> "number";
            case BOOLEAN -> "boolean";
            case NULL, MISSING -> "null";
        };
    }

    /**
     * Il percorso come lo scrive JSONPath: {@code $.ordini[0].cliente},
     * con le chiavi che non sono identificatori tra virgolette
     * ({@code $["a b"]}).
     */
    public static String pathText(List<Object> path) {
        StringBuilder sb = new StringBuilder("$");
        for (Object step : path) {
            if (step instanceof Integer i) {
                sb.append('[').append(i).append(']');
            } else {
                String key = (String) step;
                if (IDENTIFIER.matcher(key).matches()) {
                    sb.append('.').append(key);
                } else {
                    sb.append("[\"").append(key.replace("\\", "\\\\").replace("\"", "\\\"")).append("\"]");
                }
            }
        }
        return sb.toString();
    }

    /**
     * Legge il valore scritto dall'utente: se è JSON valido vale come tale
     * ({@code 12}, {@code true}, {@code null}, {@code "12"}, {@code [1]}),
     * altrimenti è una stringa. Un testo che comincia con le virgolette è una
     * stringa JSON scritta a metà, non un testo da prendere alla lettera.
     *
     * @throws JsonEditException se comincia con le virgolette e non è JSON valido
     */
    public static JsonNode literal(String text) throws JsonEditException {
        String s = text == null ? "" : text.strip();
        if (!s.isEmpty()) {
            try {
                return MAPPER.readTree(s);
            } catch (JacksonException e) {
                if (s.startsWith("\"")) {
                    throw new JsonEditException(I18n.t("widgets.value.invalidJson", describe(e)));
                }
                // Non è JSON: è il testo di una stringa.
            }
        }
        return TextNode.valueOf(text == null ? "" : text);
    }

    /**
     * Il nodo come testo JSON da modificare su una riga: {@link #literal} ne
     * rilegge lo stesso valore. Le stringhe hanno virgolette ed escape, e ogni
     * carattere di controllo è un escape: un campo di testo li toglierebbe.
     */
    static String literalText(JsonNode n) {
        String json;
        try {
            json = MAPPER.writeValueAsString(n);
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
        StringBuilder sb = new StringBuilder(json.length());
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            // Jackson protegge quelli sotto U+0020, non quelli da U+007F a U+009F.
            sb.append(Character.isISOControl(c) ? String.format("\\u%04x", (int) c) : String.valueOf(c));
        }
        return sb.toString();
    }

    /** Sostituisce il valore al percorso; il percorso vuoto sostituisce la radice. */
    public void set(List<Object> path, JsonNode value) throws JsonEditException {
        if (path.isEmpty()) {
            root = value;
            return;
        }
        JsonNode parent = parentOf(path);
        Object last = path.getLast();
        if (parent instanceof ObjectNode o && last instanceof String key && o.has(key)) {
            o.set(key, value);
        } else if (parent instanceof ArrayNode a && last instanceof Integer i && i >= 0 && i < a.size()) {
            a.set(i, value);
        } else {
            throw new JsonEditException(I18n.t("json.doc.noNode", pathText(path)));
        }
    }

    /** Aggiunge una chiave a un oggetto. */
    public void addKey(List<Object> objectPath, String key, JsonNode value) throws JsonEditException {
        if (!(at(objectPath) instanceof ObjectNode o)) {
            throw new JsonEditException(I18n.t("json.doc.notObject", pathText(objectPath)));
        }
        if (key == null || key.isEmpty()) {
            throw new JsonEditException(I18n.t("json.doc.emptyKey"));
        }
        if (o.has(key)) {
            throw new JsonEditException(I18n.t("json.doc.duplicateKey", key, pathText(objectPath)));
        }
        o.set(key, value);
    }

    /** Aggiunge un elemento in fondo a un array. */
    public void addItem(List<Object> arrayPath, JsonNode value) throws JsonEditException {
        if (!(at(arrayPath) instanceof ArrayNode a)) {
            throw new JsonEditException(I18n.t("json.doc.notArray", pathText(arrayPath)));
        }
        a.add(value);
    }

    /** Toglie il nodo al percorso; la radice non si toglie. */
    public void remove(List<Object> path) throws JsonEditException {
        if (path.isEmpty()) {
            throw new JsonEditException(I18n.t("json.doc.root"));
        }
        JsonNode parent = parentOf(path);
        Object last = path.getLast();
        if (parent instanceof ObjectNode o && last instanceof String key && o.has(key)) {
            o.remove(key);
        } else if (parent instanceof ArrayNode a && last instanceof Integer i && i >= 0 && i < a.size()) {
            a.remove(i);
        } else {
            throw new JsonEditException(I18n.t("json.doc.noNode", pathText(path)));
        }
    }

    private JsonNode parentOf(List<Object> path) {
        return at(new ArrayList<>(path.subList(0, path.size() - 1)));
    }
}
