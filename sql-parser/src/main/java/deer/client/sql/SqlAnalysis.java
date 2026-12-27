package deer.client.sql;

import java.util.List;

/**
 * Il risultato di {@link SqlAnalyzer#analyze(String, int)}.
 *
 * @param statement l'istruzione sotto il cursore, con le posizioni nello script;
 *     vuota (testo vuoto, inizio e fine al cursore) se il cursore non è in un'istruzione
 * @param kind che cosa fa l'istruzione
 * @param tables le tabelle nominate dall'istruzione, con gli alias, le CTE e le tabelle derivate
 * @param completion che cosa ci si aspetta al cursore
 * @param errors gli errori di sintassi dell'istruzione; vuoti senza grammatica
 */
public record SqlAnalysis(SqlStatement statement, StatementKind kind, List<TableReference> tables,
        CompletionContext completion, List<SqlSyntaxError> errors) {
    public SqlAnalysis {
        tables = List.copyOf(tables);
        errors = List.copyOf(errors);
    }
}
