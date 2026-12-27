package deer.client.driver.postgresql;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;

/**
 * Le righe nel formato testo di {@code COPY}: campi divisi da una tabulazione,
 * {@code \N} per {@code NULL}, barra rovesciata davanti ai caratteri che
 * altrimenti direbbero qualcosa.
 *
 * <p>Scrive solo le coppie di valore e colonna che danno lo stesso risultato
 * di un parametro dell'{@code INSERT}. Le altre le rifiuta: per esempio un
 * {@code Double} in una colonna {@code numeric}, che come parametro il server
 * arrotonda a 15 cifre.
 */
final class CopyText {

    /** I tipi di colonna che si sanno scrivere. */
    enum Kind {
        TEXT, INTEGER, NUMERIC, FLOAT4, FLOAT8, BOOLEAN, DATE, TIMESTAMP, TIMESTAMPTZ, LITERAL;

        /** Il tipo dal suo nome in {@code pg_type}, o {@code null} se qui non si scrive. */
        static Kind of(String pgType) {
            return switch (pgType) {
                case "text", "varchar", "bpchar" -> TEXT;
                case "int2", "int4", "int8" -> INTEGER;
                case "numeric" -> NUMERIC;
                case "float4" -> FLOAT4;
                case "float8" -> FLOAT8;
                case "bool" -> BOOLEAN;
                case "date" -> DATE;
                case "timestamp" -> TIMESTAMP;
                case "timestamptz" -> TIMESTAMPTZ;
                // Come parametro il testo parte senza tipo: lo legge il server, come fa COPY.
                case "uuid", "json", "jsonb" -> LITERAL;
                default -> null;
            };
        }
    }

    private byte[] bytes = new byte[1 << 16];
    private int length;

    byte[] bytes() {
        return bytes;
    }

    int length() {
        return length;
    }

    void clear() {
        length = 0;
    }

    /** Aggiunge una riga, o rende falso e lascia tutto com'era se un valore non si può scrivere. */
    boolean row(Kind[] kinds, java.util.List<Object> values) {
        int start = length;
        for (int i = 0; i < kinds.length; i++) {
            if (i > 0) {
                put('\t');
            }
            if (!value(kinds[i], values.get(i))) {
                length = start;
                return false;
            }
        }
        put('\n');
        return true;
    }

    private boolean value(Kind kind, Object v) {
        if (v == null) {
            put('\\');
            put('N');
            return true;
        }
        return switch (kind) {
            case TEXT, LITERAL -> v instanceof String s && escaped(s);
            case INTEGER -> isWhole(v) && plain(v.toString());
            case NUMERIC -> (isWhole(v) || v instanceof BigDecimal) && plain(v.toString());
            case FLOAT8 -> (isWhole(v) || v instanceof BigDecimal || v instanceof Double) && plain(v.toString());
            case FLOAT4 -> switch (v) {
                case BigDecimal d -> plain(d.toString());
                case Float f -> plain(f.toString());
                case Double d -> {
                    float f = d.floatValue();
                    // Fuori dai limiti il server rifiuta: lo dica lui, sul valore vero.
                    boolean lost = Float.isInfinite(f) && !Double.isInfinite(d) || f == 0 && d != 0;
                    yield !lost && plain(Float.toString(f));
                }
                default -> isWhole(v) && plain(v.toString());
            };
            case BOOLEAN -> v instanceof Boolean b && plain(b ? "t" : "f");
            case DATE -> v instanceof LocalDate d && ordinary(d.getYear()) && plain(d.toString());
            case TIMESTAMP -> v instanceof LocalDateTime t && dateTime(t);
            // Senza scostamento l'ora è quella del fuso della sessione, come per un parametro.
            case TIMESTAMPTZ -> v instanceof LocalDateTime t ? dateTime(t)
                    : v instanceof OffsetDateTime o && dateTime(o.toLocalDateTime()) && plain(o.getOffset().getId());
        };
    }

    private static boolean isWhole(Object v) {
        return v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte
                || v instanceof BigInteger;
    }

    /** Anni di quattro cifre: prima e dopo il testo di Java non è quello di PostgreSQL. */
    private static boolean ordinary(int year) {
        return year >= 1 && year <= 9999;
    }

    private boolean dateTime(LocalDateTime t) {
        // Oltre i microsecondi arrotonda il driver, non il server: si lascia a lui.
        return ordinary(t.getYear()) && t.getNano() % 1000 == 0
                && plain(DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(t));
    }

    /** Testo ASCII senza caratteri da proteggere. */
    private boolean plain(String s) {
        room(s.length());
        for (int i = 0; i < s.length(); i++) {
            bytes[length++] = (byte) s.charAt(i);
        }
        return true;
    }

    private boolean escaped(String s) {
        int n = s.length();
        room(2 * n);
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c >= 0x80) {
                return encoded(s, i);
            }
            escape((byte) c);
        }
        return true;
    }

    /** Il resto di un testo dal primo carattere non ASCII. */
    private boolean encoded(String s, int from) {
        byte[] utf8 = s.substring(from).getBytes(StandardCharsets.UTF_8);
        room(2 * utf8.length);
        for (byte b : utf8) {
            escape(b);
        }
        return true;
    }

    private void escape(byte b) {
        switch (b) {
            case '\\' -> two('\\');
            case '\t' -> two('t');
            case '\n' -> two('n');
            case '\r' -> two('r');
            default -> bytes[length++] = b;
        }
    }

    private void two(char c) {
        bytes[length++] = '\\';
        bytes[length++] = (byte) c;
    }

    private void put(char c) {
        room(1);
        bytes[length++] = (byte) c;
    }

    private void room(int more) {
        if (bytes.length - length < more) {
            bytes = Arrays.copyOf(bytes, Math.max(bytes.length * 2, Math.addExact(length, more)));
        }
    }
}
