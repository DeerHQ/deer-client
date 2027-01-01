package deer.client.db.security;

import deer.client.core.Explanation;
import java.util.List;

/**
 * Quello che si è letto dal server.
 *
 * @param currentDatabase il database della connessione
 * @param databases lo stato di cifratura dei database
 * @param keys chiavi e certificati
 * @param problems quello che non si è potuto leggere
 */
public record KeyInventory(String currentDatabase, List<DatabaseEncryption> databases, List<SecurityKey> keys,
        List<Explanation> problems) {
    /** Copia le liste. */
    public KeyInventory {
        databases = List.copyOf(databases);
        keys = List.copyOf(keys);
        problems = List.copyOf(problems);
    }
}
