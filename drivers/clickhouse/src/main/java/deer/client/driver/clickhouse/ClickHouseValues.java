package deer.client.driver.clickhouse;

import java.math.BigDecimal;
import java.net.InetAddress;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;

/**
 * Le tuple come le scrive e le rilegge ClickHouse, {@code (1,'sì')}. Il driver le dà come array Java, e di
 * quelli {@code getString} restituisce solo il nome della classe. Dentro una tupla un {@code Array} è invece una
 * {@link Collection}, e una {@code Map} una {@link Map}.
 */
final class ClickHouseValues {
    private static final DateTimeFormatter SECONDS = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-MM-dd HH:mm:ss").appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
            .toFormatter(Locale.ROOT);

    private ClickHouseValues() {}

    /** Il testo di una tupla, o di una mappa che ne contiene; {@code null} per gli altri valori. */
    static String text(Object value) {
        if (!value.getClass().isArray() && !(value instanceof Map<?, ?> m && hasTuple(m))
                || value instanceof byte[]) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        write(out, value);
        return out.toString();
    }

    /** Un array JDBC con gli elementi nel formato del server. */
    static String array(Object elements, int depth) {
        StringBuilder out = new StringBuilder();
        list(out, elements, '[', ']', depth);
        return out.toString();
    }

    private static boolean hasTuple(Object value) {
        return switch (value) {
            case null -> false;
            case byte[] b -> false;
            case Map<?, ?> m -> m.values().stream().anyMatch(ClickHouseValues::hasTuple);
            case Collection<?> c -> c.stream().anyMatch(ClickHouseValues::hasTuple);
            default -> value.getClass().isArray();
        };
    }

    private static void write(StringBuilder out, Object value) {
        switch (value) {
            case null -> out.append("NULL");
            case Map<?, ?> m -> {
                char before = '{';
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    out.append(before);
                    write(out, e.getKey());
                    out.append(':');
                    write(out, e.getValue());
                    before = ',';
                }
                out.append(m.isEmpty() ? "{}" : "}");
            }
            case Collection<?> c -> list(out, c.toArray(), '[', ']');
            case Double d -> number(out, d);
            case Float f -> number(out, f);
            case BigDecimal d -> out.append(d.toPlainString());
            case Number n -> out.append(n);
            case Boolean b -> out.append(b);
            case ZonedDateTime t -> quoted(out, SECONDS.format(t));
            case OffsetDateTime t -> quoted(out, SECONDS.format(t));
            case LocalDateTime t -> quoted(out, SECONDS.format(t));
            case InetAddress a -> quoted(out, a.getHostAddress());
            // Un intervallo ClickHouse lo scrive con il solo numero, senza l'unità: qui resta come lo dà il driver.
            case Period p -> quoted(out, p.toString());
            case Duration d -> quoted(out, d.toString());
            default -> {
                Class<?> item = value.getClass().getComponentType();
                if (item == null) {
                    quoted(out, value.toString());
                } else if (item.isArray()) {
                    // Ring e Polygon: un array di punti o di anelli.
                    list(out, value, '[', ']');
                } else {
                    list(out, value, '(', ')');
                }
            }
        }
    }

    private static void list(StringBuilder out, Object items, char open, char close) {
        list(out, items, open, close, 0);
    }

    private static void list(StringBuilder out, Object items, char open, char close, int arrayDepth) {
        out.append(open);
        int length = java.lang.reflect.Array.getLength(items);
        for (int i = 0; i < length; i++) {
            if (i > 0) {
                out.append(',');
            }
            Object item = java.lang.reflect.Array.get(items, i);
            if (arrayDepth > 1 && item != null) {
                list(out, item instanceof Collection<?> values ? values.toArray() : item, '[', ']', arrayDepth - 1);
            } else {
                write(out, item);
            }
        }
        out.append(close);
    }

    private static void number(StringBuilder out, Number n) {
        double d = n.doubleValue();
        if (Double.isNaN(d)) {
            out.append("nan");
        } else if (Double.isInfinite(d)) {
            out.append(d < 0 ? "-inf" : "inf");
        } else {
            String s = n.toString();
            out.append(s.endsWith(".0") ? s.substring(0, s.length() - 2) : s);
        }
    }

    private static void quoted(StringBuilder out, String text) {
        out.append('\'');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '\'' -> out.append("\\'");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\0' -> out.append("\\0");
                default -> out.append(c);
            }
        }
        out.append('\'');
    }
}
