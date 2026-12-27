package deer.client.app.sync;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;

/**
 * Un elemento del profilo: una connessione, uno snippet, una preferenza, una
 * scorciatoia, una dashboard…
 *
 * @param category la categoria
 * @param key la chiave, unica nella categoria (l'id della connessione, il nome dello snippet…)
 * @param label il nome da mostrare
 * @param value il valore JSON; mai segreti
 * @param modified quando è cambiato il file che lo contiene, in millisecondi dal 1970; 0 se non si sa
 */
public record ProfileItem(ProfileCategory category, String key, String label, JsonNode value, long modified) {
    public ProfileItem {
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(key, "key");
        label = label == null || label.isBlank() ? key : label;
        Objects.requireNonNull(value, "value");
    }

    /** Un elemento senza l'ora del file. */
    public ProfileItem(ProfileCategory category, String key, String label, JsonNode value) {
        this(category, key, label, value, 0);
    }

    /** La chiave unica in tutto il profilo: {@code categoria/chiave}. */
    public String id() {
        return id(category, key);
    }

    /** L'impronta del valore. */
    public String hash() {
        return ProfileJson.hash(value);
    }

    /** La chiave unica in tutto il profilo. */
    public static String id(ProfileCategory category, String key) {
        return category.id() + "/" + key;
    }
}
