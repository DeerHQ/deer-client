package deer.client.app.sqleditor;

import java.util.ArrayList;
import java.util.List;

/**
 * Il riepilogo di uno script eseguito: per ogni istruzione lo stato, il
 * tempo e le righe. Con «continua in caso di errore» uno script arriva in
 * fondo anche dopo un errore, e il riepilogo dice quali istruzioni sono
 * fallite.
 */
public final class ScriptSummary {

    /** Come è andata un'istruzione. */
    public enum Status {
        /** Eseguita. */
        OK,
        /** Fallita. */
        ERROR,
        /** Non eseguita: l'utente ha annullato o non ha confermato, o lo script si è fermato prima. */
        SKIPPED
    }

    /**
     * Un'istruzione dello script.
     *
     * @param index il numero, da 1
     * @param sql il testo eseguito
     * @param start dove comincia nell'editor
     * @param end dove finisce nell'editor
     * @param status come è andata
     * @param millis il tempo, in millisecondi; -1 se non è stata eseguita
     * @param rows le righe lette o toccate; -1 se non si sa
     * @param message l'errore o la nota, vuoto se non c'è
     */
    public record Entry(int index, String sql, int start, int end, Status status, long millis, long rows,
            String message) {
        /** Normalizza il messaggio. */
        public Entry {
            message = message == null ? "" : message;
        }

        /**
         * La prima riga dell'istruzione, accorciata, per la tabella.
         *
         * @return il testo
         */
        public String label() {
            return deer.client.app.ui.OneLine.of(sql, 120);
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    /** Toglie tutto, all'inizio di un'esecuzione. */
    public void clear() {
        entries.clear();
    }

    /**
     * Aggiunge un'istruzione.
     *
     * @param sql il testo eseguito
     * @param start inizio nell'editor
     * @param end fine nell'editor
     * @param status come è andata
     * @param millis il tempo
     * @param rows le righe
     * @param message l'errore o la nota
     * @return la riga aggiunta
     */
    public Entry add(String sql, int start, int end, Status status, long millis, long rows, String message) {
        Entry e = new Entry(entries.size() + 1, sql, start, end, status, millis, rows, message);
        entries.add(e);
        return e;
    }

    /**
     * Le istruzioni, in ordine.
     *
     * @return una copia
     */
    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    /**
     * Quante istruzioni sono finite con lo stato dato.
     *
     * @param status lo stato
     * @return il numero
     */
    public long count(Status status) {
        return entries.stream().filter(e -> e.status() == status).count();
    }

    /**
     * Il tempo di tutte le istruzioni eseguite.
     *
     * @return i millisecondi
     */
    public long totalMillis() {
        return entries.stream().mapToLong(e -> Math.max(0, e.millis())).sum();
    }
}
