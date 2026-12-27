package deer.client.transfer;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.HexFormat;

/** Come i valori letti dal driver diventano testo: regole comuni a tutti i formati. */
final class Values {

    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private Values() {}

    /** Il tipo di un valore, per i formati che distinguono numeri, boolean e date. */
    enum Kind {
        NULL,
        NUMBER,
        BOOLEAN,
        TEMPORAL,
        BINARY,
        TEXT
    }

    static Kind kind(Object value) {
        if (value == null) {
            return Kind.NULL;
        }
        if (value instanceof Number n) {
            return finite(n) ? Kind.NUMBER : Kind.TEXT;
        }
        if (value instanceof Boolean) {
            return Kind.BOOLEAN;
        }
        if (value instanceof byte[]) {
            return Kind.BINARY;
        }
        return temporal(value) != null ? Kind.TEMPORAL : Kind.TEXT;
    }

    /** Vero per i numeri che si possono scrivere come numeri: non NaN e non infiniti. */
    static boolean finite(Number n) {
        if (n instanceof Double d) {
            return Double.isFinite(d);
        }
        if (n instanceof Float f) {
            return Float.isFinite(f);
        }
        return true;
    }

    /** Un numero in notazione decimale, senza esponente per BigDecimal. */
    static String number(Number n) {
        if (n instanceof BigDecimal b) {
            return b.toPlainString();
        }
        return n.toString();
    }

    /** Vero per i numeri interi che hanno più cifre di quante un double ne conservi. */
    static boolean tooPreciseForDouble(Number n) {
        String digits;
        if (n instanceof Long || n instanceof BigInteger) {
            digits = n.toString();
        } else if (n instanceof BigDecimal b) {
            digits = b.unscaledValue().abs().toString();
        } else {
            return false;
        }
        digits = digits.startsWith("-") ? digits.substring(1) : digits;
        return digits.length() > 15;
    }

    /** Converte le date di java.sql e java.util nell'equivalente java.time, o {@code null}. */
    static TemporalAccessor temporal(Object value) {
        return switch (value) {
            case java.sql.Timestamp t -> t.toLocalDateTime();
            case java.sql.Date d -> d.toLocalDate();
            case java.sql.Time t -> t.toLocalTime();
            case java.util.Date d -> d.toInstant();
            case LocalDate d -> d;
            case LocalDateTime d -> d;
            case LocalTime d -> d;
            case OffsetDateTime d -> d;
            case OffsetTime d -> d;
            case ZonedDateTime d -> d;
            case Instant d -> d;
            default -> null;
        };
    }

    /** Una data o un orario in ISO 8601, o nel formato scelto se si applica. */
    static String temporalText(TemporalAccessor t, DateTimeFormatter format) {
        if (format != null) {
            try {
                return format.format(t);
            } catch (DateTimeException e) {
                // Il formato chiede campi che il valore non ha: resta ISO 8601.
            }
        }
        return switch (t) {
            case LocalDate d -> DateTimeFormatter.ISO_LOCAL_DATE.format(d);
            case LocalDateTime d -> DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(d);
            case LocalTime d -> DateTimeFormatter.ISO_LOCAL_TIME.format(d);
            case OffsetDateTime d -> DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(d);
            case OffsetTime d -> DateTimeFormatter.ISO_OFFSET_TIME.format(d);
            case ZonedDateTime d -> DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(d);
            case Instant d -> DateTimeFormatter.ISO_INSTANT.format(d);
            default -> t.toString();
        };
    }

    /** Byte in esadecimale maiuscolo, senza prefisso. */
    static String hex(byte[] bytes) {
        return HEX.formatHex(bytes);
    }

    /**
     * Il testo di un valore non nullo, come lo scrivono i formati di testo. I byte sono {@code 0x} e le cifre
     * esadecimali di tutto il valore: la forma che l'importazione rilegge come binario.
     */
    static String text(Object value, DateTimeFormatter format) {
        if (value instanceof String s) {
            return s;
        }
        return switch (kind(value)) {
            case NULL -> "";
            case NUMBER -> number((Number) value);
            case BOOLEAN -> value.toString();
            case TEMPORAL -> temporalText(temporal(value), format);
            case BINARY -> "0x" + HexFormat.of().formatHex((byte[]) value);
            case TEXT -> value.toString();
        };
    }

    /** Vero se XML 1.0 non ammette il carattere: un controllo, un surrogato spaiato, U+FFFE o U+FFFF. */
    static boolean outsideXml(int codePoint) {
        return codePoint < 0x20 && codePoint != '\t' && codePoint != '\n' && codePoint != '\r'
                || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE
                || codePoint == 0xFFFE || codePoint == 0xFFFF;
    }

    /**
     * Toglie i caratteri che XML 1.0 non ammette ({@link #outsideXml}). Solo per gli appunti: un file non perde
     * mai un carattere in silenzio.
     */
    static String xmlSafe(String s) {
        if (s.codePoints().noneMatch(Values::outsideXml)) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length());
        s.codePoints().filter(cp -> !outsideXml(cp)).forEach(out::appendCodePoint);
        return out.toString();
    }
}
