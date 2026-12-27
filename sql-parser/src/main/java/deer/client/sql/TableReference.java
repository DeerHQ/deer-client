package deer.client.sql;

import java.util.List;

/**
 * Una sorgente di righe nominata in un'istruzione: una tabella o vista, una
 * CTE, una tabella derivata da una sottoquery o una funzione che restituisce
 * righe.
 *
 * @param schema lo schema scritto prima del nome, o {@code null}
 * @param name il nome, senza virgolette; per una tabella derivata senza alias è vuoto
 * @param alias l'alias, o {@code null}
 * @param kind che cosa è
 * @param columns le colonne note dal testo, per CTE e tabelle derivate; vuote
 *     se si devono prendere dal catalogo
 * @param expands le sorgenti di cui la query prende tutte le colonne con
 *     {@code *} o {@code alias.*}: le loro colonne si aggiungono a {@code columns}
 * @param start la posizione del nome nello script
 * @param end la posizione dopo il nome, o dopo l'alias se c'è
 */
public record TableReference(String schema, String name, String alias, Kind kind, List<String> columns,
        List<TableReference> expands, int start, int end) {
    public TableReference {
        columns = List.copyOf(columns);
        expands = List.copyOf(expands);
    }

    /** Che cosa è la sorgente. */
    public enum Kind {
        /** Una tabella o una vista del catalogo. */
        TABLE,
        /** Una CTE definita con {@code WITH}. */
        CTE,
        /** Una sottoquery nel {@code FROM}. */
        DERIVED,
        /** Una funzione che restituisce righe. */
        FUNCTION
    }

    /**
     * Il nome con cui l'istruzione si riferisce alla sorgente: l'alias se c'è, altrimenti il nome.
     *
     * @return l'alias o il nome
     */
    public String visibleName() {
        return alias != null ? alias : name;
    }
}
