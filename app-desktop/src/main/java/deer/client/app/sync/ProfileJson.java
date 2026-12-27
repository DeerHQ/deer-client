package deer.client.app.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * JSON del profilo: lettura e scrittura degli alberi, forma canonica (chiavi
 * in ordine) e impronta SHA-256 di un valore, per sapere se due valori sono
 * uguali senza badare all'ordine dei campi.
 */
public final class ProfileJson {
    /** Il mapper condiviso, con le stesse regole dei file dell'app. */
    public static final ObjectMapper MAPPER = JsonFileStore.newMapper();

    private ProfileJson() {}

    /** Il file come albero, o vuoto se non c'è. */
    public static java.util.Optional<JsonNode> read(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.ofNullable(MAPPER.readTree(file.toFile()));
    }

    /** L'oggetto JSON del file, o un oggetto vuoto se il file non c'è o non è un oggetto. */
    public static ObjectNode readObject(Path file) throws IOException {
        JsonNode n = read(file).orElse(null);
        return n instanceof ObjectNode o ? o : JsonNodeFactory.instance.objectNode();
    }

    /** Scrive l'albero in modo atomico, come {@link JsonFileStore}. */
    public static void write(Path file, JsonNode value) throws IOException {
        new JsonFileStore<>(file, JsonNode.class).write(value);
    }

    /** Il valore in forma canonica: oggetti con le chiavi in ordine, senza spazi. */
    public static String canonical(JsonNode value) {
        StringBuilder out = new StringBuilder();
        canonical(value, out);
        return out.toString();
    }

    private static void canonical(JsonNode n, StringBuilder out) {
        if (n == null || n.isMissingNode()) {
            out.append("null");
        } else if (n.isObject()) {
            List<String> names = new ArrayList<>();
            n.properties().forEach(e -> names.add(e.getKey()));
            Collections.sort(names);
            out.append('{');
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                out.append(JsonNodeFactory.instance.textNode(names.get(i)).toString()).append(':');
                canonical(n.get(names.get(i)), out);
            }
            out.append('}');
        } else if (n.isArray()) {
            out.append('[');
            Iterator<JsonNode> it = n.elements();
            boolean first = true;
            while (it.hasNext()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                canonical(it.next(), out);
            }
            out.append(']');
        } else if (n.isNumber()) {
            // 12 e 12.0 sono lo stesso numero.
            out.append(n.decimalValue().stripTrailingZeros().toPlainString());
        } else {
            out.append(n.toString());
        }
    }

    /**
     * L'impronta del valore: SHA-256 esadecimale della forma canonica;
     * {@code null} (elemento cancellato) ha l'impronta {@code "-"}.
     */
    public static String hash(JsonNode value) {
        if (value == null) {
            return "-";
        }
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(canonical(value).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Una copia profonda, perché chi la riceve possa cambiarla. */
    public static JsonNode copy(JsonNode value) {
        return value == null ? null : value.deepCopy();
    }

    /** Il valore come oggetto Java del tipo dato. */
    public static <T> T convert(JsonNode value, Class<T> type) throws IOException {
        try {
            return MAPPER.treeToValue(value, type);
        } catch (com.fasterxml.jackson.core.JsonProcessingException | IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    /** L'oggetto Java come albero. */
    public static JsonNode tree(Object value) {
        return MAPPER.valueToTree(value);
    }

    /** Le voci di un oggetto JSON, nell'ordine del file. */
    public static List<Map.Entry<String, JsonNode>> fields(JsonNode object) {
        List<Map.Entry<String, JsonNode>> out = new ArrayList<>();
        if (object != null && object.isObject()) {
            out.addAll(object.properties());
        }
        return out;
    }
}
