package deer.client.db;

import java.sql.SQLWarning;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Un messaggio che il server manda durante un'istruzione, fuori dalle righe
 * del risultato: l'output di una procedura (per esempio quello di un
 * pacchetto di output del server), un avviso o una notifica.
 *
 * @param kind che cosa è
 * @param text il testo, così come lo manda il server
 */
public record ServerMessage(Kind kind, String text) {
    /** Messaggi letti al massimo da una catena di avvisi, per non girare all'infinito con un driver strano. */
    public static final int MAX_WARNINGS = 500;

    /** Che cosa è un messaggio. */
    public enum Kind {
        /** Testo scritto da una procedura o da un blocco, riga per riga. */
        OUTPUT,
        /** Una notifica informativa del server. */
        NOTICE,
        /** Un avviso: l'istruzione è riuscita, ma qualcosa merita attenzione. */
        WARNING
    }

    /** Controlla i campi. */
    public ServerMessage {
        Objects.requireNonNull(kind, "kind");
        text = text == null ? "" : text;
    }

    /**
     * I messaggi di una catena di {@link SQLWarning}. Lo stato SQL della
     * classe {@code 01} è un avviso; gli altri (per esempio {@code 00000})
     * sono notifiche o testo stampato dal codice sul server.
     *
     * @param first il primo avviso della catena, o {@code null}
     * @return i messaggi, in ordine; vuoto se non ce ne sono
     */
    public static List<ServerMessage> fromWarnings(SQLWarning first) {
        List<ServerMessage> out = new ArrayList<>();
        for (SQLWarning w = first; w != null && out.size() < MAX_WARNINGS; w = w.getNextWarning()) {
            String state = w.getSQLState();
            Kind kind = state != null && state.startsWith("01") ? Kind.WARNING : Kind.NOTICE;
            out.add(new ServerMessage(kind, w.getMessage()));
        }
        return out;
    }
}
