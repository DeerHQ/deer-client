package deer.client.db.nosql;

/**
 * Che cosa si sa di una chiave.
 *
 * @param key la chiave
 * @param type il tipo
 * @param typeName il nome del tipo nel motore
 * @param ttlMillis il tempo che le resta, in millisecondi; -1 se non scade, -2 se non esiste
 * @param length quanti elementi (o byte, per una stringa); -1 se non si sa
 */
public record KeyInfo(String key, KeyType type, String typeName, long ttlMillis, long length) {

    /** Vero se la chiave ha una scadenza. */
    public boolean expires() {
        return ttlMillis >= 0;
    }
}
