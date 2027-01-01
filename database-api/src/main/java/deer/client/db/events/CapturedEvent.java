package deer.client.db.events;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Un evento registrato.
 *
 * @param time l'istante in ISO 8601 (UTC)
 * @param fields campi dell'evento e campi aggiunti, per nome
 */
public record CapturedEvent(String name, String time, Map<String, String> fields) {
    public CapturedEvent {
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }

    public String field(String field) {
        return fields.getOrDefault(field, "");
    }

    /** La durata in millisecondi, o -1: il server la dà in microsecondi. */
    public double millis() {
        try {
            return Long.parseLong(field("duration")) / 1000.0;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
