package deer.client.sqltools.builder;

import java.util.function.BiFunction;
import java.util.function.UnaryOperator;

/**
 * Le parti del dialetto SQL che servono al costruttore visuale di query:
 * come si quotano i nomi, come si scrive una stringa e come si limita il
 * numero di righe. L'applicazione la costruisce dal plugin del database
 * ({@code DatabasePlugin::quoteIdentifier}, {@code ::stringLiteral},
 * {@code ::limitRows}), così il modulo resta senza motori.
 */
public interface QueryDialect {

    /** L'identificatore tra virgolette, con le virgolette interne raddoppiate. */
    String quote(String identifier);

    /** Un letterale stringa, apici compresi. */
    String stringLiteral(String text);

    /**
     * La {@code SELECT} con al più {@code limit} righe.
     *
     * @param limit zero o meno per nessun limite
     */
    String limit(String select, int limit);

    /** Il nome della tabella, con lo schema se c'è. */
    default String qualified(String schema, String table) {
        return schema == null || schema.isBlank() ? quote(table) : quote(schema) + "." + quote(table);
    }

    /** Un dialetto dalle sue tre funzioni. */
    static QueryDialect of(UnaryOperator<String> quoter, UnaryOperator<String> strings,
            BiFunction<String, Integer, String> limiter) {
        return new QueryDialect() {
            @Override
            public String quote(String identifier) {
                return quoter.apply(identifier);
            }

            @Override
            public String stringLiteral(String text) {
                return strings.apply(text);
            }

            @Override
            public String limit(String select, int limit) {
                return limiter.apply(select, limit);
            }
        };
    }

    /** Il dialetto dello standard: virgolette doppie, apici raddoppiati, {@code FETCH FIRST n ROWS ONLY}. */
    static QueryDialect standard() {
        return of(s -> "\"" + s.replace("\"", "\"\"") + "\"", s -> "'" + s.replace("'", "''") + "'",
                (sql, n) -> n <= 0 ? sql : sql + "\nFETCH FIRST " + n + " ROWS ONLY");
    }
}
