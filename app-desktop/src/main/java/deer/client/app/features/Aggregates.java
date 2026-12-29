package deer.client.app.features;

import deer.client.app.widgets.ValueFormats;
import deer.client.engine.ValueFormatter;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Le statistiche di un insieme di valori selezionati, come il pannello
 * «Calcola» di DBeaver: conteggio, distinti, NULL, somma, media, minimo e
 * massimo. Somma e media si calcolano in {@link BigDecimal} quando tutti i
 * valori non nulli sono numeri; minimo e massimo valgono anche per testi e
 * date.
 */
public final class Aggregates {
    private static final int AVERAGE_SCALE = 10;

    private Aggregates() {}

    /**
     * Le statistiche.
     *
     * @param count quanti valori, NULL compresi
     * @param nulls quanti NULL
     * @param distinct quanti valori distinti, NULL esclusi
     * @param sum la somma, se tutti i valori non nulli sono numeri (e ce n'è almeno uno)
     * @param average la media dei valori non nulli, alle stesse condizioni, con al più dieci decimali o dieci cifre
     * @param min il minimo dei valori non nulli, se ce ne sono
     * @param max il massimo dei valori non nulli, se ce ne sono
     */
    public record Result(long count, long nulls, long distinct, Optional<BigDecimal> sum,
            Optional<BigDecimal> average, Optional<Object> min, Optional<Object> max) {

        /** Il risultato di nessun valore. */
        public static final Result EMPTY = new Result(0, 0, 0, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty());
    }

    /** Calcola le statistiche dei valori. */
    public static Result compute(List<?> values) {
        long nulls = 0;
        Set<Object> distinct = new HashSet<>();
        BigDecimal sum = BigDecimal.ZERO;
        long numbers = 0;
        boolean allNumeric = true;
        Object min = null;
        Object max = null;
        for (Object v : values) {
            if (v == null) {
                nulls++;
                continue;
            }
            distinct.add(identity(v));
            BigDecimal n = allNumeric ? toDecimal(v) : null;
            if (n == null) {
                allNumeric = false;
            } else {
                sum = sum.add(n);
                numbers++;
            }
            if (min == null || compare(v, min) < 0) {
                min = v;
            }
            if (max == null || compare(v, max) > 0) {
                max = v;
            }
        }
        boolean numeric = allNumeric && numbers > 0;
        // Se non tutti sono numeri, minimo e massimo si rifanno come testo, coerenti tra loro.
        if (!numeric && min != null && !mutuallyComparable(values)) {
            min = null;
            max = null;
            for (Object v : values) {
                if (v == null) {
                    continue;
                }
                if (min == null || text(v).compareTo(text(min)) < 0) {
                    min = v;
                }
                if (max == null || text(v).compareTo(text(max)) > 0) {
                    max = v;
                }
            }
        }
        Optional<BigDecimal> total = numeric ? Optional.of(sum) : Optional.empty();
        Optional<BigDecimal> average = numeric ? Optional.of(average(sum, numbers)) : Optional.empty();
        return new Result(values.size(), nulls, distinct.size(), total, average, Optional.ofNullable(min),
                Optional.ofNullable(max));
    }

    /** Ciò che fa uguali due valori, come per {@code COUNT(DISTINCT)}: il numero, non il suo tipo; i byte, non l'array. */
    private static Object identity(Object v) {
        BigDecimal n = toDecimal(v);
        if (n != null) {
            return n.stripTrailingZeros();
        }
        return switch (v) {
            case byte[] b -> ByteBuffer.wrap(b);
            // Di un binario letto in parte non si sa se il resto è uguale.
            case ValueFormatter.Binary b when b.head().length == b.length() -> ByteBuffer.wrap(b.head());
            default -> v;
        };
    }

    /** Divide arrotondando una volta sola alla scala della media mostrata. */
    private static BigDecimal average(BigDecimal sum, long numbers) {
        BigDecimal divisor = BigDecimal.valueOf(numbers);
        BigDecimal magnitude = sum.abs();
        int scale = AVERAGE_SCALE;
        if (magnitude.signum() != 0 && magnitude.compareTo(divisor.movePointLeft(AVERAGE_SCALE)) < 0) {
            // Le cifre di somma e divisore danno l'esponente del quoziente o quello immediatamente sopra.
            int exponent = magnitude.precision() - magnitude.scale() - divisor.precision();
            if (magnitude.compareTo(divisor.scaleByPowerOfTen(exponent)) < 0) {
                exponent--;
            }
            scale += -exponent - 1;
        }
        return sum.divide(divisor, scale, RoundingMode.HALF_EVEN);
    }

    /** Il numero come {@link BigDecimal}, o {@code null} se non è un numero finito. */
    static BigDecimal toDecimal(Object v) {
        return switch (v) {
            case BigDecimal d -> d;
            case BigInteger i -> new BigDecimal(i);
            case Long l -> BigDecimal.valueOf(l);
            case Integer i -> BigDecimal.valueOf(i);
            case Short s -> BigDecimal.valueOf(s);
            case Byte b -> BigDecimal.valueOf(b);
            case Double d -> d.isNaN() || d.isInfinite() ? null : BigDecimal.valueOf(d);
            case Float f -> f.isNaN() || f.isInfinite() ? null : new BigDecimal(Float.toString(f));
            case Number n -> {
                try {
                    yield new BigDecimal(n.toString());
                } catch (NumberFormatException e) {
                    yield null;
                }
            }
            default -> null;
        };
    }

    /** Confronta due valori: numeri come numeri, testi, date e ore tra loro, il resto come testo. */
    static int compare(Object a, Object b) {
        BigDecimal da = toDecimal(a);
        BigDecimal db = toDecimal(b);
        if (da != null && db != null) {
            return da.compareTo(db);
        }
        Integer same = compareSameType(a, b);
        return same != null ? same : text(a).compareTo(text(b));
    }

    /** Il confronto naturale di due valori dello stesso tipo noto, o {@code null}. */
    private static Integer compareSameType(Object a, Object b) {
        return switch (a) {
            case String x when b instanceof String y -> x.compareTo(y);
            case java.util.Date x when b instanceof java.util.Date y -> x.compareTo(y);
            case LocalDate x when b instanceof LocalDate y -> x.compareTo(y);
            case LocalDateTime x when b instanceof LocalDateTime y -> x.compareTo(y);
            case LocalTime x when b instanceof LocalTime y -> x.compareTo(y);
            case OffsetDateTime x when b instanceof OffsetDateTime y -> x.compareTo(y);
            case OffsetTime x when b instanceof OffsetTime y -> x.compareTo(y);
            case ZonedDateTime x when b instanceof ZonedDateTime y -> x.compareTo(y);
            case Instant x when b instanceof Instant y -> x.compareTo(y);
            case Boolean x when b instanceof Boolean y -> x.compareTo(y);
            case UUID x when b instanceof UUID y -> x.compareTo(y);
            default -> null;
        };
    }

    /** Vero se tutti i valori non nulli si confrontano tra loro con il confronto naturale. */
    private static boolean mutuallyComparable(List<?> values) {
        Object first = null;
        for (Object v : values) {
            if (v == null) {
                continue;
            }
            if (first == null) {
                first = v;
                if (compareSameType(v, v) == null) {
                    return false;
                }
            } else if (compareSameType(first, v) == null) {
                return false;
            }
        }
        return true;
    }

    private static String text(Object v) {
        return v instanceof byte[] b ? ValueFormats.cellText(b, 64) : ValueFormats.toText(v);
    }

    /**
     * Il testo di un valore del risultato: i numeri per esteso e senza zeri
     * inutili, gli altri come nella griglia.
     */
    public static String format(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof BigDecimal d) {
            BigDecimal r = d.stripTrailingZeros();
            return (r.scale() < 0 ? r.setScale(0) : r).toPlainString();
        }
        return text(value);
    }
}
