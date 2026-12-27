package deer.client.db;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Types;
import java.time.temporal.ChronoField;
import java.time.temporal.Temporal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Se una colonna tiene un valore com'è, o se il database lo arrotonderebbe senza dirlo. */
public final class ExactValues {
    /** La precisione scritta nel nome del tipo, come in {@code TIMESTAMP(9)} o {@code DateTime64(6, 'UTC')}. */
    private static final Pattern FRACTION = Pattern.compile("\\((\\d{1,2})[,)]");
    /** I decimali di secondo dei motori che non li dichiarano nel catalogo. */
    private static final int MICROSECONDS = 6;
    private static final Pattern PAST_NANOS = Pattern.compile("(:\\d\\d\\.\\d{9})\\d+");

    private ExactValues() {}

    /**
     * La risposta comune di {@link DatabasePlugin#keepsValue}.
     *
     * @param digits le cifre significative che il motore tiene in un numero decimale; {@link Integer#MAX_VALUE}
     *     se le tiene tutte
     * @param booleanIsInteger {@link DatabasePlugin#booleanIsInteger()}
     */
    public static boolean kept(ColumnDef column, Object value, int digits, boolean booleanIsInteger) {
        return switch (value) {
            case null -> true;
            case Number n when column.jdbcType() == Types.BOOLEAN || column.jdbcType() == Types.BIT ->
                    booleanIsInteger || n.doubleValue() == 0 || n.doubleValue() == 1;
            case Long n -> n.intValue() == n || bits(column) >= Long.SIZE;
            case BigInteger i -> i.bitLength() < bits(column) && decimal(column, new BigDecimal(i), digits);
            case BigDecimal d -> decimal(column, d, digits);
            // Un booleano da più di un bit, come BIT(8) in MySQL.
            case byte[] b -> column.jdbcType() != Types.BOOLEAN && column.jdbcType() != Types.BIT;
            case Temporal t when t.isSupported(ChronoField.NANO_OF_SECOND) -> fraction(column,
                    t.get(ChronoField.NANO_OF_SECOND));
            default -> true;
        };
    }

    /** I bit di un tipo intero, segno compreso; per ogni altro tipo non c'è un limite. */
    private static int bits(ColumnDef column) {
        return switch (column.jdbcType()) {
            case Types.SMALLINT, Types.INTEGER -> Integer.SIZE;
            case Types.BIGINT -> Long.SIZE;
            default -> Integer.MAX_VALUE;
        };
    }

    private static boolean decimal(ColumnDef column, BigDecimal value, int digits) {
        return switch (column.jdbcType()) {
            case Types.DECIMAL, Types.NUMERIC -> {
                BigDecimal v = value.stripTrailingZeros();
                // Senza precisione dichiarata il catalogo non dice una scala: valgono solo le cifre del motore.
                yield v.precision() <= digits && (column.size() <= 0 || v.scale() <= Math.max(0, column.scale()));
            }
            case Types.FLOAT, Types.DOUBLE -> {
                double d = value.doubleValue();
                yield Double.isFinite(d) && BigDecimal.valueOf(d).compareTo(value) == 0;
            }
            default -> true;
        };
    }

    /** I decimali di secondo che tiene una colonna di data o di ora. */
    public static int fractionDigits(ColumnDef column) {
        return fractionDigits(column, MICROSECONDS);
    }

    /**
     * Come sopra.
     *
     * @param undeclared i decimali da dire se il nome del tipo non ha la precisione e la scala è zero
     */
    public static int fractionDigits(ColumnDef column, int undeclared) {
        Matcher m = FRACTION.matcher(column.typeName());
        return m.find() ? Integer.parseInt(m.group(1)) : column.scale() > 0 ? column.scale() : undeclared;
    }

    /**
     * Il testo di una data o di un'ora con al più nove decimali, troncati, per chi lo legge con {@code java.time} e
     * non lo riscrive: un grafico, un formato, un controllo.
     */
    public static String upToNanos(String temporal) {
        return PAST_NANOS.matcher(temporal).replaceFirst("$1");
    }

    private static boolean fraction(ColumnDef column, int nanos) {
        if (nanos == 0) {
            return true;
        }
        int digits = switch (column.jdbcType()) {
            case Types.TIME, Types.TIME_WITH_TIMEZONE, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE ->
                    fractionDigits(column);
            default -> 9;
        };
        int unit = 1;
        for (int i = digits; i < 9; i++) {
            unit *= 10;
        }
        return nanos % unit == 0;
    }
}
