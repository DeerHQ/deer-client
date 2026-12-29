package deer.client.analysis.quality;

import java.math.BigDecimal;
import java.util.function.UnaryOperator;

/**
 * La lettura che controlla una regola, in SQL comune a tutti i motori: i nomi
 * passano dal quoting del plugin, i numeri dell'intervallo si riscrivono come
 * numeri. Espressioni regolari e date non hanno una sintassi comune: quelle
 * regole leggono i valori e li confronta {@link QualityRunner}.
 */
public final class QualitySql {
    private QualitySql() {}

    /**
     * La query della regola.
     * <ul>
     * <li>NOT_NULL, RANGE, FOREIGN_KEY: una riga con il numero delle righe che violano;</li>
     * <li>UNIQUE: una riga con il numero dei valori ripetuti;</li>
     * <li>REGEX: i valori diversi non nulli della colonna;</li>
     * <li>FRESHNESS: una riga con il massimo della colonna;</li>
     * <li>CUSTOM_SQL: la query dell'utente, le cui righe sono le violazioni.</li>
     * </ul>
     *
     * @param quote il quoting degli identificatori del motore
     */
    public static String of(QualityRule rule, UnaryOperator<String> quote) {
        return of(rule, quote, UnaryOperator.identity());
    }

    static String of(QualityRule rule, UnaryOperator<String> quote, UnaryOperator<String> distinctText) {
        String table = qualified(rule.schema(), rule.table(), quote) + " a";
        // SQLite può leggere un nome tra doppi apici come testo se la colonna manca.
        String column = rule.column().isEmpty() ? "" : "a." + quote.apply(rule.column());
        return switch (rule.kind()) {
            case NOT_NULL -> "SELECT COUNT(*) FROM " + table + " WHERE " + column + " IS NULL";
            case UNIQUE -> "SELECT COUNT(*) FROM (SELECT " + column + " FROM " + table + " WHERE " + column
                    + " IS NOT NULL GROUP BY " + column + " HAVING COUNT(*) > 1) d";
            case RANGE -> {
                String low = rule.min().isEmpty() ? "" : column + " < " + new BigDecimal(rule.min()).toPlainString();
                String high = rule.max().isEmpty() ? "" : column + " > " + new BigDecimal(rule.max()).toPlainString();
                yield "SELECT COUNT(*) FROM " + table + " WHERE " + low + (low.isEmpty() || high.isEmpty() ? ""
                        : " OR ") + high;
            }
            case REGEX -> "SELECT DISTINCT " + distinctText.apply(column) + " FROM " + table + " WHERE "
                    + column + " IS NOT NULL";
            case FOREIGN_KEY -> "SELECT COUNT(*) FROM " + table + " WHERE " + column
                    + " IS NOT NULL AND NOT EXISTS (SELECT 1 FROM " + qualified(rule.refSchema(), rule.refTable(),
                            quote) + " b WHERE b." + quote.apply(rule.refColumn()) + " = " + column + ")";
            case FRESHNESS -> "SELECT MAX(" + column + ") FROM " + table;
            case CUSTOM_SQL -> rule.sql();
        };
    }

    /**
     * Le date diverse di una regola di freschezza, dalla più grande per il database. Di un testo il {@code MAX} è
     * l'ultimo in ordine alfabetico, non il più recente: {@code 10:00+03:00} viene prima di {@code 08:30Z}.
     */
    static String dates(QualityRule rule, UnaryOperator<String> quote) {
        String column = "a." + quote.apply(rule.column());
        return "SELECT DISTINCT " + column + " FROM " + qualified(rule.schema(), rule.table(), quote) + " a WHERE "
                + column + " IS NOT NULL ORDER BY " + column + " DESC";
    }

    /** I due massimi Unix, uno per unità, calcolati insieme dal database. */
    static String epochMaxima(QualityRule rule, UnaryOperator<String> quote, long threshold) {
        String column = quote.apply(rule.column());
        String milliseconds = column + " <= -" + threshold + " OR " + column + " >= " + threshold;
        return "SELECT MAX(CASE WHEN " + milliseconds + " THEN " + column + " END), MAX(CASE WHEN "
                + column + " > -" + threshold + " AND " + column + " < " + threshold + " THEN " + column
                + " END) FROM " + qualified(rule.schema(), rule.table(), quote);
    }

    private static String qualified(String schema, String table, UnaryOperator<String> quote) {
        if (table.isEmpty()) {
            return "";
        }
        return schema.isEmpty() ? quote.apply(table) : quote.apply(schema) + "." + quote.apply(table);
    }
}
