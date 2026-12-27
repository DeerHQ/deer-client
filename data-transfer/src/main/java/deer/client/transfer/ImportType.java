package deer.client.transfer;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Il tipo di una colonna da importare, e come il suo testo diventa un valore da inserire.
 *
 * <p>Il testo dei tipi diversi da {@link #TEXT} si legge senza spazi iniziali e finali, e vuoto
 * è sempre NULL.
 */
public enum ImportType {
    /** Numero intero: diventa {@link Long}, o {@link BigDecimal} se non ci sta. */
    INTEGER("BIGINT"),
    /** Numero decimale, con il punto o con la virgola: diventa {@link BigDecimal}. */
    DECIMAL("DECIMAL"),
    /**
     * Vero o falso: {@code true/false}, {@code t/f}, {@code yes/no}, {@code y/n}, {@code sì/si/no},
     * {@code vero/falso}, {@code 1/0}, senza distinzione di maiuscole. Diventa {@link Boolean}.
     */
    BOOLEAN("BOOLEAN"),
    /** Data {@code yyyy-MM-dd} o {@code dd/MM/yyyy}: diventa {@link LocalDate}. */
    DATE("DATE"),
    /**
     * Data e ora ISO 8601 (con {@code T} o con uno spazio, secondi e frazioni facoltativi) o
     * {@code dd/MM/yyyy HH:mm[:ss]}: diventa {@link LocalDateTime}, o {@link OffsetDateTime} se ha
     * un fuso.
     */
    TIMESTAMP("TIMESTAMP"),
    /**
     * Un array nella forma di PostgreSQL, {@code {a,"b,c"}}: un array JSON, {@code ["a","b,c"]}, si
     * riscrive così, e ogni altro testo resta com'è, da leggere al server.
     */
    ARRAY("TEXT"),
    /** Testo, così com'è. */
    TEXT("TEXT");

    private static final Pattern INTEGER_TEXT = Pattern.compile("[+-]?\\d+");
    private static final Pattern DECIMAL_TEXT = Pattern.compile("[+-]?(\\d+([.,]\\d*)?|[.,]\\d+)([eE][+-]?\\d+)?");
    private static final Pattern ISO_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern EU_DATE = Pattern.compile("\\d{1,2}/\\d{1,2}/\\d{4}");
    private static final Pattern EU_TIMESTAMP = Pattern.compile("\\d{1,2}/\\d{1,2}/\\d{4} \\d{1,2}:\\d{2}(:\\d{2})?");
    private static final Pattern ISO_TIMESTAMP = Pattern.compile("\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}.*");
    private static final Pattern OFFSET = Pattern.compile(".*(Z|[+-]\\d{2}:?\\d{2})$");
    private static final DateTimeFormatter EU_DATE_FORMAT = DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter EU_TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("d/M/uuuu H:mm[:ss]").withResolverStyle(ResolverStyle.STRICT);
    private static final Set<String> TRUE = Set.of("true", "t", "yes", "y", "sì", "si", "vero", "1");
    private static final Set<String> FALSE = Set.of("false", "f", "no", "n", "falso", "0");

    private final String sqlName;

    ImportType(String sqlName) {
        this.sqlName = sqlName;
    }

    /**
     * Nome SQL standard del tipo, per {@code CREATE TABLE} quando il chiamante non ne dà un
     * altro.
     *
     * @return per esempio {@code BIGINT}
     */
    public String sqlName() {
        return sqlName;
    }

    /**
     * Converte il testo di un campo.
     *
     * @param text il testo, non {@code null}
     * @return il valore, o {@code null} se il testo è vuoto (per {@link #TEXT}: mai)
     * @throws IllegalArgumentException se il testo non è un valore di questo tipo
     */
    public Object parse(String text) {
        if (this == TEXT) {
            return text;
        }
        String s = text.strip();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return switch (this) {
                case INTEGER -> integer(s);
                case DECIMAL -> decimal(s);
                case BOOLEAN -> bool(s);
                case DATE -> date(s);
                case TIMESTAMP -> timestamp(s);
                case ARRAY -> s.startsWith("[") ? JsonArrayText.toBraces(s) : text;
                case TEXT -> text;
            };
        } catch (DateTimeParseException e) {
            // Solo date e ore si leggono con java.time.
            throw new ExplainedArgumentException(Explanation.of(
                    this == DATE ? TransferProblem.WRONG_DATE : TransferProblem.WRONG_TIMESTAMP, e.getParsedString()),
                            e);
        }
    }

    /** Il motivo per cui un testo non è un valore di questo tipo; {@link #ARRAY} e {@link #TEXT} non ne hanno. */
    Explanation.Code mismatch() {
        return switch (this) {
            case INTEGER -> TransferProblem.NOT_INTEGER;
            case DECIMAL -> TransferProblem.NOT_NUMBER;
            case BOOLEAN -> TransferProblem.NOT_BOOLEAN;
            case DATE -> TransferProblem.NOT_DATE;
            case TIMESTAMP -> TransferProblem.NOT_TIMESTAMP;
            case ARRAY, TEXT -> throw new AssertionError("un testo si converte sempre");
        };
    }

    private Object integer(String s) {
        if (!INTEGER_TEXT.matcher(s).matches()) {
            throw new ExplainedArgumentException(Explanation.of(TransferProblem.NOT_INTEGER));
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return new BigDecimal(s);
        }
    }

    private static BigDecimal decimal(String s) {
        if (!DECIMAL_TEXT.matcher(s).matches()) {
            throw new ExplainedArgumentException(Explanation.of(TransferProblem.NOT_NUMBER));
        }
        return new BigDecimal(s.replace(',', '.'));
    }

    private static Boolean bool(String s) {
        String lower = s.toLowerCase(Locale.ROOT);
        if (TRUE.contains(lower)) {
            return Boolean.TRUE;
        }
        if (FALSE.contains(lower)) {
            return Boolean.FALSE;
        }
        throw new ExplainedArgumentException(Explanation.of(TransferProblem.NOT_BOOLEAN));
    }

    private static LocalDate date(String s) {
        if (ISO_DATE.matcher(s).matches()) {
            return LocalDate.parse(s);
        }
        if (EU_DATE.matcher(s).matches()) {
            return LocalDate.parse(s, EU_DATE_FORMAT);
        }
        throw new ExplainedArgumentException(Explanation.of(TransferProblem.NOT_DATE));
    }

    private static Object timestamp(String s) {
        if (ISO_TIMESTAMP.matcher(s).matches()) {
            String iso = s.charAt(10) == ' ' ? s.substring(0, 10) + 'T' + s.substring(11) : s;
            if (OFFSET.matcher(iso).matches()) {
                return OffsetDateTime.parse(iso);
            }
            return LocalDateTime.parse(iso);
        }
        if (EU_TIMESTAMP.matcher(s).matches()) {
            return LocalDateTime.parse(s, EU_TIMESTAMP_FORMAT);
        }
        if (ISO_DATE.matcher(s).matches() || EU_DATE.matcher(s).matches()) {
            return date(s).atStartOfDay();
        }
        throw new ExplainedArgumentException(Explanation.of(TransferProblem.NOT_TIMESTAMP));
    }

    /** Vero se il testo, non vuoto, è un valore di questo tipo. */
    boolean accepts(String text) {
        try {
            parse(text);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
