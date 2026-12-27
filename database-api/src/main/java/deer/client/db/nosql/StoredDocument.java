package deer.client.db.nosql;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Un documento letto dal motore.
 *
 * @param fields i campi in ordine; valori {@code null}, {@link Boolean},
 *     {@link Number}, {@link String}, {@link java.util.List}, {@link Map} o
 *     {@link TypedValue}
 * @param json il documento come JSON del motore (per l'albero, l'export e la modifica)
 */
public record StoredDocument(Map<String, Object> fields, String json) {
    public StoredDocument {
        Objects.requireNonNull(json, "json");
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }
}
