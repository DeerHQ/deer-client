package deer.client.driver.duckdb;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import java.math.BigInteger;
import java.sql.Array;
import java.sql.Struct;
import java.sql.Types;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * I tipi di DuckDB senza un equivalente JDBC: JSON, UUID, enumerati, interi a 128 bit, liste, mappe, strutture.
 * Il driver rifiuta il loro testo se gli si dice {@link Types#OTHER} («Unknown target type 1111»); senza un tipo
 * lo manda com'è, e DuckDB lo legge nel tipo della colonna.
 */
final class DuckDbTypes {
    /** I nomi e i valori tra virgolette nel nome di un tipo: {@code STRUCT("a b" INTEGER)}, {@code ENUM('x')}. */
    private static final Pattern QUOTED = Pattern.compile("\"[^\"]*\"|'[^']*'");
    /** {@code UNION} e {@code VARIANT} tengono anche il tipo del valore, che nel testo non c'è. */
    private static final Pattern TAGGED = Pattern.compile("\\bUNION\\s*\\(|\\bVARIANT(?=\\s*([,)\\[]|$))",
            Pattern.CASE_INSENSITIVE);

    private DuckDbTypes() {
    }

    /**
     * Vero per i valori annidati: {@code toString()} non mette le virgolette, e {@code ['x', 'y, z']} riletto
     * avrebbe tre elementi. {@code getString} dà lo stesso testo di {@code CAST(… AS VARCHAR)}.
     */
    static boolean readsAsText(Object value) {
        return value instanceof Array || value instanceof Struct || value instanceof Map
                || value.getClass().getSimpleName().equals("JsonNode");
    }

    static String serverText(Object value, ColumnDef column) {
        String type = column.typeName();
        // BIT è una sequenza di bit, non un booleano.
        boolean bits = type.equalsIgnoreCase("BIT");
        boolean own = bits || column.jdbcType() == Types.OTHER || column.jdbcType() == Types.ARRAY
                || column.jdbcType() == Types.STRUCT;
        if (!own) {
            return null;
        }
        if (TAGGED.matcher(QUOTED.matcher(type).replaceAll("_")).find()) {
            throw new ExplainedArgumentException(
                    Explanation.of(DuckDbProblem.MEMBER_NOT_KNOWN, column.name(), type));
        }
        if (value instanceof BigInteger || value instanceof UUID) {
            return value.toString();
        }
        if (!(value instanceof String text) || text.isBlank() && column.jdbcType() != Types.OTHER) {
            return null;
        }
        // TIMESTAMP_S, _MS e _NS: come per TIMESTAMP, l'era in fondo DuckDB la ignorerebbe.
        String special = type.regionMatches(true, 0, "TIMESTAMP_", 0, 10)
                ? DuckDbTemporal.accepted(text.strip(), Types.TIMESTAMP) : null;
        return special != null ? special : text;
    }
}
