package deer.client.sql;

import java.util.List;

/**
 * Che cosa ci si aspetta al cursore.
 *
 * @param kind la categoria
 * @param qualifier i nomi scritti prima del cursore e separati da punti, per
 *     esempio {@code [o]} in {@code o.|} o {@code [vendite]} in
 *     {@code FROM vendite.|}; vuoto se non ce ne sono
 * @param scopes le sorgenti visibili al cursore, dalla query più interna a
 *     quella più esterna: le colonne non qualificate vengono dalla prima,
 *     gli alias si cercano in tutte
 * @param ctes le CTE visibili, che si possono nominare come tabelle
 * @param keywords le parole chiave che la grammatica accetta al cursore, in maiuscolo
 */
public record CompletionContext(Kind kind, List<String> qualifier, List<List<TableReference>> scopes,
        List<TableReference> ctes, List<String> keywords) {
    public CompletionContext {
        qualifier = List.copyOf(qualifier);
        scopes = scopes.stream().map(List::copyOf).toList();
        ctes = List.copyOf(ctes);
        keywords = List.copyOf(keywords);
    }

    /** Un contesto che non dice nulla: senza grammatica decide il chiamante. */
    public static final CompletionContext UNKNOWN =
            new CompletionContext(Kind.UNKNOWN, List.of(), List.of(), List.of(), List.of());

    /** La categoria di ciò che si scrive al cursore. */
    public enum Kind {
        /** Nessuna grammatica o nessuna conclusione: decide il chiamante. */
        UNKNOWN,
        /** Dentro una stringa, un commento o un numero: non si propone nulla. */
        NONE,
        /** All'inizio di un'istruzione. */
        START,
        /** Solo parole chiave, quelle di {@link CompletionContext#keywords()}. */
        KEYWORD,
        /** Una tabella o una vista; senza qualificatore anche uno schema, con il qualificatore una tabella di quello schema. */
        TABLE,
        /** Una colonna: senza qualificatore delle sorgenti visibili, con il qualificatore di quell'alias o tabella. */
        COLUMN,
        /** Il nome di una funzione o di una procedura. */
        FUNCTION,
        /** Un nome nuovo, che si sta definendo: una tabella da creare, una variabile, una colonna nuova. */
        NEW_NAME
    }
}
