package deer.client.db.security;

/**
 * Lo stato di cifratura di un database.
 *
 * @param database il nome
 * @param state lo stato
 * @param percent l'avanzamento di una cifratura o decifratura in corso
 * @param algorithm l'algoritmo della chiave, o vuoto
 * @param protector il certificato o la chiave che protegge, o vuoto se non si sa
 */
public record DatabaseEncryption(String database, State state, double percent, String algorithm, String protector) {
    /** Lo stato. */
    public enum State {
        ON,
        OFF,
        ENCRYPTING,
        DECRYPTING,
        CHANGING,
        UNKNOWN
    }
}
