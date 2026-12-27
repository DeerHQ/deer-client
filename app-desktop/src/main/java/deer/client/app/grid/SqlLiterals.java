package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.db.DatabasePlugin;
import deer.client.engine.ValueFormatter;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.HexFormat;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Letterali SQL standard per i valori della griglia, da scrivere dentro una
 * condizione o un'istruzione generata. Le stringhe hanno gli apici
 * raddoppiati; i numeri si controllano e si scrivono solo se sono numeri
 * finiti; date e ore si scrivono solo da oggetti data e ora, nella forma
 * {@code DATE '…'}, {@code TIME '…'}, {@code TIMESTAMP '…'}. Ciò che non si
 * può scrivere in modo sicuro, come un binario troncato, è un errore.
 */
public final class SqlLiterals {
    private SqlLiterals() {}

    /** Quota un identificatore con le virgolette doppie dello standard, raddoppiando quelle interne. */
    public static final UnaryOperator<String> STANDARD_QUOTER = name -> "\"" + name.replace("\"", "\"\"") + "\"";

    /** Scrive le stringhe come letterali dello standard: {@link #string(String)}. */
    public static final BiFunction<String, Integer, String> STANDARD_STRINGS = (text, jdbcType) -> string(text);

    /**
     * Come un motore scrive i valori che non tutti scrivono allo stesso modo.
     *
     * @param strings una stringa, dato il tipo {@link Types} della colonna
     * @param booleans un booleano: dove {@code TRUE} non è una parola del linguaggio, come in SQL Server,
     *     il server lo legge come il nome di una colonna
     */
    public record Dialect(BiFunction<String, Integer, String> strings, Function<Boolean, String> booleans) {
        /** Lo standard: apici raddoppiati, {@code TRUE} e {@code FALSE}. */
        public static final Dialect STANDARD = new Dialect(STANDARD_STRINGS, b -> b ? "TRUE" : "FALSE");

        /** I letterali di un database vero: conosce gli escape del motore e come legge date e booleani. */
        public static Dialect of(DatabasePlugin plugin) {
            return new Dialect(plugin::shownTextLiteral, b -> plugin.valueLiteral(b, Types.BOOLEAN));
        }
    }

    /**
     * Il letterale di un valore, con le stringhe dello standard.
     *
     * @throws IllegalArgumentException se il valore non si può scrivere come letterale sicuro
     */
    public static String literal(Object value) {
        return literal(value, SqlLiterals::string, Dialect.STANDARD.booleans());
    }

    private static String literal(Object value, UnaryOperator<String> strings,
            Function<Boolean, String> booleans) {
        return switch (value) {
            case null -> "NULL";
            case Boolean b -> booleans.apply(b);
            case Number n -> number(n);
            case byte[] bytes -> "X'" + HexFormat.of().formatHex(bytes) + "'";
            case ValueFormatter.Binary b -> {
                if (b.length() > b.head().length) {
                    throw new IllegalArgumentException(I18n.t("grid.sql.truncatedBinary"));
                }
                yield "X'" + HexFormat.of().formatHex(b.head()) + "'";
            }
            case ValueFormatter.Lob l -> throw new IllegalArgumentException(I18n.t("grid.sql.notRead"));
            case java.sql.Timestamp ts -> "TIMESTAMP '" + timestamp(ts.toLocalDateTime()) + "'";
            case java.sql.Date d -> "DATE '" + d.toLocalDate() + "'";
            case java.sql.Time t -> "TIME '" + t.toLocalTime() + "'";
            case LocalDate d -> "DATE '" + d + "'";
            case LocalTime t -> "TIME '" + t + "'";
            case OffsetTime t -> "TIME '" + t + "'";
            case LocalDateTime ts -> "TIMESTAMP '" + timestamp(ts) + "'";
            case OffsetDateTime ts -> "TIMESTAMP '" + ts.toString().replace('T', ' ') + "'";
            case java.time.Instant i -> "TIMESTAMP '" + i.toString().replace('T', ' ').replace("Z", "+00:00") + "'";
            default -> {
                if (ValueFormatter.isPreview(value)) {
                    throw new IllegalArgumentException(I18n.t("grid.sql.truncatedText"));
                }
                yield strings.apply(value.toString());
            }
        };
    }

    /**
     * Il letterale di un valore destinato a una colonna del tipo JDBC dato: una
     * stringa che è un numero valido, per una colonna numerica, si scrive come
     * numero; il resto come {@link #literal(Object)}.
     */
    public static String literal(Object value, int jdbcType) {
        return literal(value, jdbcType, Dialect.STANDARD);
    }

    /**
     * Come {@link #literal(Object, int)}, con stringhe e booleani scritti come vuole il motore.
     */
    public static String literal(Object value, int jdbcType, Dialect dialect) {
        if (value instanceof String s && GridValues.isNumericType(jdbcType)) {
            BigDecimal n = GridValues.number(s);
            if (n != null) {
                return n.toString();
            }
        }
        return literal(value, text -> dialect.strings().apply(text, jdbcType), dialect.booleans());
    }

    /**
     * Una stringa tra apici, con gli apici interni raddoppiati: il letterale
     * dello standard. Per un database vero si usa quello del suo plugin.
     */
    public static String string(String text) {
        return "'" + text.replace("'", "''") + "'";
    }

    private static String number(Number n) {
        if (n instanceof BigDecimal b) {
            return b.toPlainString();
        }
        BigDecimal checked = GridValues.number(n);
        if (checked == null) {
            throw new IllegalArgumentException(I18n.t("grid.sql.notFinite", String.valueOf(n)));
        }
        // Il testo è già controllato: solo cifre, segno, punto ed esponente.
        return n.toString();
    }

    private static String timestamp(LocalDateTime ts) {
        return ts.toLocalDate() + " " + ts.toLocalTime();
    }
}
