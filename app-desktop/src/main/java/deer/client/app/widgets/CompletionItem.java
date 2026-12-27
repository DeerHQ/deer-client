package deer.client.app.widgets;

import java.util.Objects;

/**
 * Una proposta di completamento.
 *
 * @param label testo mostrato nella lista
 * @param insertText testo inserito al posto dell'intervallo da sostituire
 * @param kind genere della proposta, per icona e colore: {@code table},
 *     {@code view}, {@code column}, {@code keyword}, {@code function},
 *     {@code schema}, {@code snippet}; ogni altro valore ha lo stile generico
 * @param detail dettaglio mostrato a destra (tipo, tabella...), anche vuoto
 * @param replaceStart inizio, incluso, del testo da sostituire nell'editor
 * @param replaceEnd fine, esclusa, del testo da sostituire nell'editor
 * @param note la nota scritta sull'oggetto nel progetto, mostrata tutta nel suggerimento; anche vuota
 */
public record CompletionItem(String label, String insertText, String kind, String detail, int replaceStart,
        int replaceEnd, String note) {
    /** Senza nota. */
    public CompletionItem(String label, String insertText, String kind, String detail, int replaceStart,
            int replaceEnd) {
        this(label, insertText, kind, detail, replaceStart, replaceEnd, "");
    }

    /** Controlla i campi: testo e intervallo obbligatori, genere, dettaglio e nota vuoti se mancano. */
    public CompletionItem {
        note = note == null ? "" : note;
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(insertText, "insertText");
        kind = kind == null ? "" : kind;
        detail = detail == null ? "" : detail;
        if (replaceStart < 0 || replaceEnd < replaceStart) {
            throw new IllegalArgumentException("Intervallo non valido: " + replaceStart + ".." + replaceEnd);
        }
    }
}
