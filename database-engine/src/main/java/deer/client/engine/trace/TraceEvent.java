package deer.client.engine.trace;

import java.time.Instant;
import java.util.List;

/**
 * Una chiamata JDBC registrata dalla traccia.
 *
 * @param time quando la chiamata è finita
 * @param connection il nome della connessione, con «metadati» per la connessione del navigator
 * @param call il metodo JDBC, per esempio {@code executeQuery}
 * @param sql il testo dell'istruzione, con i letterali segreti mascherati; vuoto se la chiamata non ne ha
 * @param parameters i parametri, già mascherati, nell'ordine degli indici
 * @param nanos quanto è durata
 * @param rows righe lette o toccate; -1 se non si sa
 * @param error il messaggio d'errore, vuoto se è andata bene
 */
public record TraceEvent(Instant time, String connection, String call, String sql, List<String> parameters,
        long nanos, long rows, String error) {
    /** Normalizza i campi mancanti. */
    public TraceEvent {
        sql = sql == null ? "" : sql;
        parameters = parameters == null ? List.of() : List.copyOf(parameters);
        error = error == null ? "" : error;
    }

    /** Millisecondi, con i decimali. */
    public double millis() {
        return nanos / 1e6;
    }

    /** Una riga di testo per il file della traccia. */
    public String line() {
        return format(sql.replace("\r", "\\r").replace("\n", "\\n"));
    }

    /** Il testo da copiare, con l'istruzione mascherata come è stata registrata. */
    public String text() {
        return format(sql);
    }

    private String format(String statement) {
        StringBuilder b = new StringBuilder();
        b.append(time).append(" [").append(connection).append("] ").append(call)
                .append(String.format(java.util.Locale.ROOT, " %.3f ms", millis()));
        if (rows >= 0) {
            b.append(" righe=").append(rows);
        }
        if (!statement.isEmpty()) {
            b.append(" sql=").append(statement);
        }
        if (!parameters.isEmpty()) {
            b.append(" parametri=").append(parameters);
        }
        if (!error.isEmpty()) {
            b.append(" errore=").append(error);
        }
        return b.toString();
    }
}
