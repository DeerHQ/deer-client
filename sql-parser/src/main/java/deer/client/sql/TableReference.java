package deer.client.sql;

import java.util.List;

/**
 * Una sorgente di righe nominata in un'istruzione: una tabella o vista, una
 * CTE, una tabella derivata da una sottoquery o una funzione che restituisce
 * righe.
 *
 * @param schema lo schema scritto prima del nome, o {@code null}
 * @param name il nome, senza virgolette; per una tabella derivata senza alias è vuoto
 * @param alias l'alias senza delimitatori, o {@code null}
 * @param kind che cosa è
 * @param columns le colonne note dal testo, per CTE e tabelle derivate; vuote
 *     se si devono prendere dal catalogo
 * @param expands le sorgenti di cui la query prende tutte le colonne con
 *     {@code *} o {@code alias.*}: le loro colonne si aggiungono a {@code columns}
 * @param start la posizione del nome nello script
 * @param nameEnd la posizione dopo il nome di una tabella o di una CTE, prima dell'alias
 * @param end la posizione dopo il nome, o dopo l'alias se c'è
 * @param aliasSql l'alias com'è scritto nel SQL, con gli eventuali delimitatori, o {@code null}
 */
public record TableReference(String schema, String name, String alias, Kind kind, List<String> columns,
        List<TableReference> expands, int start, int nameEnd, int end, String aliasSql) {
    public TableReference {
        columns = List.copyOf(columns);
        expands = List.copyOf(expands);
    }

    public TableReference(String schema, String name, String alias, Kind kind, List<String> columns,
            List<TableReference> expands, int start, int end) {
        this(schema, name, alias, kind, columns, expands, start, end, end, null);
    }

    /** Vero se l'alias è scritto tra delimitatori di identificatore. */
    public boolean aliasQuoted() {
        return aliasQuoted(aliasSql);
    }

    /** Vero se quell'alias, com'è scritto nel SQL, è tra delimitatori di identificatore. */
    public static boolean aliasQuoted(String aliasSql) {
        return aliasSql != null && !aliasSql.isEmpty() && "\"`[".indexOf(aliasSql.charAt(0)) >= 0;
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
