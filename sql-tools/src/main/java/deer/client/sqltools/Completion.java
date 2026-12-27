package deer.client.sqltools;

/**
 * Una proposta di completamento.
 *
 * @param label il testo mostrato nell'elenco
 * @param insertText il testo da inserire al posto dell'intervallo
 *     {@code [replaceStart, replaceEnd)}, già tra virgolette se serve
 * @param kind che cosa si propone
 * @param detail una descrizione breve, per esempio il tipo di una colonna; può essere vuota
 * @param replaceStart inizio del testo da sostituire: la parola parziale al cursore
 * @param replaceEnd fine del testo da sostituire
 * @param note la nota scritta sull'oggetto nel progetto (Markdown), vuota se non c'è
 */
public record Completion(String label, String insertText, Kind kind, String detail, int replaceStart, int replaceEnd,
        String note) {
    /** Senza nota. */
    public Completion(String label, String insertText, Kind kind, String detail, int replaceStart, int replaceEnd) {
        this(label, insertText, kind, detail, replaceStart, replaceEnd, "");
    }

    /** La nota mai {@code null}. */
    public Completion {
        note = note == null ? "" : note;
    }

    /** Che cosa si propone. */
    public enum Kind {
        /** Una parola chiave. */
        KEYWORD,
        /** Uno schema. */
        SCHEMA,
        /** Una tabella. */
        TABLE,
        /** Una vista. */
        VIEW,
        /** Una colonna. */
        COLUMN,
        /** Una funzione. */
        FUNCTION,
        /** Un frammento di istruzione. */
        SNIPPET,
        /** Una tabella da unire con la sua condizione, presa da una chiave esterna. */
        JOIN
    }
}
