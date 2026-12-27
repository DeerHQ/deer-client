package deer.client.sql;

import java.util.List;

/**
 * Ciò che l'analisi dice di uno script intero, per l'analisi semantica e il
 * linter: per ogni istruzione le tabelle nominate e i nomi di colonna con le
 * sorgenti che vedono, e gli errori di sintassi.
 *
 * <p>Con una grammatica (vedi ADR 0005) le colonne hanno gli ambiti veri,
 * anche nei corpi di procedure, funzioni, trigger e blocchi anonimi che la
 * grammatica legge; senza, il lexer scritto a mano trova le tabelle dopo
 * {@code FROM}, {@code JOIN}, {@code UPDATE} e {@code INTO} e le sole colonne
 * qualificate, e gli errori di sintassi restano vuoti.
 *
 * @param statements le istruzioni, nell'ordine dello script
 * @param errors gli errori di sintassi, con la posizione nello script
 * @param grammar vero se l'analisi viene da una grammatica
 */
public record ScriptFacts(List<StatementFacts> statements, List<SqlSyntaxError> errors, boolean grammar) {
    /** Uno script senza istruzioni. */
    public static final ScriptFacts EMPTY = new ScriptFacts(List.of(), List.of(), false);

    public ScriptFacts {
        statements = List.copyOf(statements);
        errors = List.copyOf(errors);
    }

    /**
     * Un'istruzione dello script.
     *
     * @param statement l'istruzione, con le posizioni nello script
     * @param tables le sorgenti nominate, con le posizioni nello script
     * @param columns i nomi di colonna usati
     */
    public record StatementFacts(SqlStatement statement, List<TableReference> tables, List<ColumnUse> columns) {
        public StatementFacts {
            tables = List.copyOf(tables);
            columns = List.copyOf(columns);
        }
    }

    /**
     * Un nome di colonna nel testo.
     *
     * @param parts le parti del nome, per esempio {@code [o, cliente_id]}
     * @param start la posizione del primo carattere nello script
     * @param end la posizione dopo l'ultimo carattere
     * @param scopes gli ambiti che il nome vede, dal più interno; mai vuoti
     */
    public record ColumnUse(List<String> parts, int start, int end, List<NameScope> scopes) {
        public ColumnUse {
            parts = List.copyOf(parts);
            scopes = List.copyOf(scopes);
        }

        /**
         * Il nome della colonna, l'ultima parte.
         *
         * @return il nome
         */
        public String name() {
            return parts.getLast();
        }
    }

    /**
     * Un ambito dei nomi: le sorgenti di una query, di un {@code UPDATE} o di
     * un {@code DELETE}.
     *
     * @param sources le sorgenti visibili
     * @param usingColumns le colonne di un {@code JOIN ... USING}, che non sono ambigue
     * @param natural vero se c'è un {@code NATURAL JOIN}: le colonne comuni non sono ambigue
     * @param outputAliases gli alias della lista di {@code SELECT}, che {@code ORDER BY} e
     *     alcuni dialetti accettano anche in {@code GROUP BY} e {@code HAVING}
     */
    public record NameScope(List<TableReference> sources, java.util.Set<String> usingColumns, boolean natural,
            java.util.Set<String> outputAliases) {
        public NameScope {
            sources = List.copyOf(sources);
            usingColumns = java.util.Set.copyOf(usingColumns);
            outputAliases = java.util.Set.copyOf(outputAliases);
        }
    }
}
