package deer.client.db;

/**
 * Un database del server, per i motori che hanno insieme database e schemi.
 *
 * @param name nome
 * @param state se si può aprire e, se no, perché
 * @param system vero per i database del server, nascosti con gli oggetti di sistema
 */
public record ServerDatabase(String name, State state, boolean system) {
    public enum State {
        ONLINE, READ_ONLY, OFFLINE, RESTORING, UNAVAILABLE, NO_ACCESS;

        /** Vero se gli oggetti del database si possono leggere. */
        public boolean openable() {
            return this == ONLINE || this == READ_ONLY;
        }
    }
}
