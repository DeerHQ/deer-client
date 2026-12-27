package deer.client.driver.postgresql;

import deer.client.db.ColumnDef;
import deer.client.db.SqlNames;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un valore predefinito come lo riscrive PostgreSQL: {@code 'nuovo'} di una colonna {@code varchar} si legge
 * {@code 'nuovo'::character varying}, e {@code -1} di un {@code integer} si legge {@code '-1'::integer}. Il cast al
 * tipo della colonna non cambia il valore, quindi qui si toglie; un cast a un altro tipo resta, e resta il testo
 * tra gli apici.
 */
final class PostgresDefault {
    private static final Pattern CAST = Pattern.compile("('(?:[^']|'')*'|null)\\s*::\\s*(.+)", Pattern.DOTALL);
    private static final Pattern NUMBER = Pattern.compile("'([+-]?\\d+(?:\\.\\d+)?)'");
    private static final Set<String> NUMERIC = Set.of("int2", "int4", "int8", "numeric", "float4", "float8");

    private PostgresDefault() {}

    /** Vero se il predefinito letto della colonna e quello scritto sono lo stesso valore. */
    static boolean same(ColumnDef column, String written) {
        String type = baseType(column.typeName());
        return plain(column.defaultValue(), type).equals(plain(written, type));
    }

    private static String plain(String value, String type) {
        String v = SqlNames.foldCase(value == null ? "" : value.strip());
        Matcher cast = CAST.matcher(v);
        if (cast.matches() && baseType(cast.group(2)).equals(type)) {
            v = cast.group(1);
        }
        Matcher number = NUMBER.matcher(v);
        return NUMERIC.contains(type) && number.matches() ? number.group(1) : v;
    }

    /** Il nome interno di un tipo, che è quello che dà il driver; un cast usa di solito quello dello standard. */
    private static String baseType(String name) {
        String t = name.strip().toLowerCase(Locale.ROOT);
        return switch (t) {
            case "character varying" -> "varchar";
            case "character", "char" -> "bpchar";
            case "smallint", "smallserial" -> "int2";
            case "integer", "int", "serial" -> "int4";
            case "bigint", "bigserial" -> "int8";
            case "decimal" -> "numeric";
            case "real" -> "float4";
            case "double precision" -> "float8";
            case "boolean" -> "bool";
            case "timestamp without time zone" -> "timestamp";
            case "timestamp with time zone" -> "timestamptz";
            case "time without time zone" -> "time";
            case "time with time zone" -> "timetz";
            default -> t;
        };
    }
}
