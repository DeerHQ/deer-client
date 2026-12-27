package deer.client.app.features;

import deer.client.app.ui.OneLine;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/**
 * Un'istruzione eseguita nella sessione, per il log delle query.
 *
 * @param time quando è partita
 * @param connection il nome della connessione
 * @param sql il testo eseguito
 * @param duration quanto è durata
 * @param rows righe lette o modificate, -1 se non si sa
 * @param success vero se è riuscita
 * @param error il messaggio d'errore, vuoto se è riuscita
 */
public record QueryLogEntry(Instant time, String connection, String sql, Duration duration, long rows,
        boolean success, String error) {
    /** Normalizza i testi: mai {@code null}. */
    public QueryLogEntry {
        time = time == null ? Instant.now() : time;
        connection = connection == null ? "" : connection;
        sql = sql == null ? "" : sql;
        duration = duration == null ? Duration.ZERO : duration;
        error = error == null ? "" : error;
    }

    /** Un'istruzione riuscita. */
    public static QueryLogEntry ok(Instant time, String connection, String sql, Duration duration, long rows) {
        return new QueryLogEntry(time, connection, sql, duration, rows, true, "");
    }

    /** Un'istruzione fallita. */
    public static QueryLogEntry failed(Instant time, String connection, String sql, Duration duration,
            String error) {
        return new QueryLogEntry(time, connection, sql, duration, -1, false, error);
    }

    /**
     * L'istruzione su una riga sola, per la tabella del log; di una
     * lunghissima, come l'{@code INSERT} di un dump, solo l'inizio.
     */
    public String oneLine() {
        return OneLine.of(sql, OneLine.CELL);
    }

    /**
     * Vero se l'istruzione passa il filtro: il testo (senza distinguere
     * maiuscole) nel SQL, nella connessione o nell'errore; con
     * {@code onlyErrors} solo le istruzioni fallite.
     */
    public boolean matches(String filter, boolean onlyErrors) {
        if (onlyErrors && success) {
            return false;
        }
        String f = filter == null ? "" : filter.strip().toLowerCase(Locale.ROOT);
        if (f.isEmpty()) {
            return true;
        }
        return sql.toLowerCase(Locale.ROOT).contains(f) || connection.toLowerCase(Locale.ROOT).contains(f)
                || error.toLowerCase(Locale.ROOT).contains(f);
    }

    /** La durata da mostrare: millisecondi sotto il secondo, poi secondi con due decimali. */
    public String durationText() {
        long ms = duration.toMillis();
        return ms < 1000 ? ms + " ms" : String.format(Locale.ROOT, "%.2f s", ms / 1000.0);
    }
}
