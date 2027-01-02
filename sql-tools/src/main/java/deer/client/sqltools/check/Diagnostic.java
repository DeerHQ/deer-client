package deer.client.sqltools.check;

import java.util.List;

/**
 * Un problema trovato nel testo mentre si scrive: un errore di sintassi, un
 * nome che il catalogo non conosce o una regola del linter. Il messaggio lo
 * compone l'interfaccia dalla regola e dagli argomenti, nella lingua scelta.
 *
 * @param start la posizione del primo carattere nello script
 * @param end la posizione dopo l'ultimo carattere, maggiore di {@code start}
 * @param severity quanto è grave
 * @param rule la regola, per esempio {@code unknown-table} o {@code select-star}
 * @param args i valori del messaggio: nomi di tabelle e colonne, testo del parser
 */
public record Diagnostic(int start, int end, Severity severity, String rule, List<String> args) {
    /** Errore di sintassi dalla grammatica. */
    public static final String SYNTAX = "syntax";
    /** Tabella o vista che il catalogo caricato non conosce. */
    public static final String UNKNOWN_TABLE = "unknown-table";
    /** Colonna che nessuna sorgente visibile ha. */
    public static final String UNKNOWN_COLUMN = "unknown-column";
    /** Colonna senza qualificatore che più sorgenti hanno. */
    public static final String AMBIGUOUS_COLUMN = "ambiguous-column";

    /** Problema del controllo T-SQL: gli argomenti sono il codice e il nome o simbolo. */
    public static final String TSQL = "tsql";
    /** Errore di sintassi detto dal server, a richiesta. */
    public static final String SERVER = "server";

    public Diagnostic {
        args = List.copyOf(args);
        if (end <= start) {
            end = start + 1;
        }
    }

    /** Quanto è grave un problema. */
    public enum Severity {
        /** L'istruzione non andrà: sintassi, nomi sconosciuti. */
        ERROR,
        /** Probabilmente non è ciò che si voleva. */
        WARNING,
        /** Un suggerimento. */
        INFO
    }

    /**
     * Vero se il problema copre la posizione.
     *
     * @param position la posizione nello script
     * @return vero se {@code start <= position < end}
     */
    public boolean covers(int position) {
        return position >= start && position < end;
    }
}
