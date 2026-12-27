package deer.client.engine;

import deer.client.core.ReadOnlyMode;
import deer.client.db.DatabaseException;
import deer.client.sql.SqlWrites;

/**
 * L'azione non è partita perché l'interruttore globale «Solo lettura»
 * ({@link ReadOnlyMode}) è acceso e l'azione scriverebbe nel database.
 * Niente è arrivato al server.
 */
public final class ReadOnlyModeException extends DatabaseException implements ReadOnlyMode.Refusal {
    private static final long serialVersionUID = 1L;
    private final String action;

    /**
     * @param action che cosa è stato fermato: {@code sql}, {@code admin}, {@code session}, {@code password}…
     * @param what la descrizione per il messaggio
     */
    public ReadOnlyModeException(String action, String what) {
        super("«Solo lettura» è acceso: " + what + " scriverebbe nel database e non parte. "
                + "Spegni «Solo lettura» nella barra di stato per continuare.");
        this.action = action;
    }

    @Override
    public String action() {
        return action;
    }

    /** Fallisce se l'interruttore è acceso e l'istruzione scriverebbe. */
    public static void check(String sql, deer.client.sql.SqlFlavor flavor) throws ReadOnlyModeException {
        if (ReadOnlyMode.isOn() && SqlWrites.writes(sql, flavor)) {
            throw new ReadOnlyModeException("sql", "l'istruzione");
        }
    }

    /** Fallisce se l'interruttore è acceso: per le azioni che scrivono sempre. */
    public static void check(String action, String what) throws ReadOnlyModeException {
        if (ReadOnlyMode.isOn()) {
            throw new ReadOnlyModeException(action, what);
        }
    }
}
