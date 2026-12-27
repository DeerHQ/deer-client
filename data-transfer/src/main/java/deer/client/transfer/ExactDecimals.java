package deer.client.transfer;

import deer.client.db.ColumnInfo;
import java.math.BigDecimal;
import java.sql.Types;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Una colonna di numeri esatti mentre la si copia in un motore locale: tiene
 * il conto delle cifre che servono, così il tipo finale non arrotonda niente. Con precisione e scala d'origine
 * i valori vanno subito in quel tipo; se non si sanno, o un valore non ci sta (SQLite non le fa rispettare),
 * passano come testo e il tipo si sceglie alla fine.
 */
final class ExactDecimals {
    /** Precisione e scala. */
    record Size(int precision, int scale) {}

    private static final Pattern IN_NAME = Pattern.compile("\\(\\s*(\\d{1,6})\\s*(?:,\\s*(-?\\d{1,6})\\s*)?\\)");
    /** Un double tiene qualunque numero con queste cifre significative, se l'esponente non è estremo. */
    private static final int DOUBLE_DIGITS = 15;

    private Size type;
    private boolean values;
    private boolean numbers = true;
    private boolean doubles = true;
    private int integerDigits;
    private int scale;
    private int neededScale;

    /** @param type il tipo della colonna, o {@code null} se i valori passano come testo */
    ExactDecimals(Size type) {
        this.type = type;
    }

    static boolean isExact(ColumnInfo c) {
        return c.jdbcType() == Types.DECIMAL || c.jdbcType() == Types.NUMERIC;
    }

    /**
     * Precisione e scala d'origine, dai metadati o dal nome del tipo, con la
     * scala fra zero e la precisione: un {@code numeric(3,-2)} ha 5 cifre
     * intere e un {@code numeric(2,4)} ha 4 decimali.
     *
     * @return {@code null} se non si sanno
     */
    static Size declared(ColumnInfo c) {
        int precision = c.precision();
        int scale = c.scale();
        if (precision <= 0) {
            Matcher m = IN_NAME.matcher(c.typeName() == null ? "" : c.typeName());
            if (!m.find()) {
                return null;
            }
            precision = Integer.parseInt(m.group(1));
            scale = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        }
        if (precision <= 0) {
            return null;
        }
        return scale < 0 ? new Size(precision - scale, 0) : new Size(Math.max(precision, scale), scale);
    }

    /** Vero se i valori passano come testo e il tipo si sceglie alla fine. */
    boolean asText() {
        return type == null;
    }

    /** Vero se il valore entra senza perdere cifre nel tipo della colonna. */
    boolean fits(Object value) {
        if (type == null) {
            return true;
        }
        BigDecimal d = number(value);
        return d != null && (within(d) || within(d.stripTrailingZeros()));
    }

    private boolean within(BigDecimal d) {
        return d.scale() <= type.scale() && d.precision() - d.scale() <= type.precision() - type.scale();
    }

    /** Da qui in poi i valori passano come testo; quelli già scritti avevano al massimo le cifre del tipo. */
    void relax() {
        integerDigits = type.precision() - type.scale();
        scale = type.scale();
        neededScale = type.scale();
        doubles = type.precision() <= DOUBLE_DIGITS;
        values = true;
        type = null;
    }

    /** Il testo esatto di un valore di una colonna che passa come testo, contando le sue cifre. */
    String text(Object value) {
        values = true;
        BigDecimal d = number(value);
        if (d == null) {
            numbers = false;
            String s = value.toString();
            doubles &= value instanceof Double || value instanceof Float || s.equals("NaN") || s.equals("Infinity")
                    || s.equals("-Infinity");
            return s;
        }
        BigDecimal stripped = d.signum() == 0 ? BigDecimal.ZERO : d.stripTrailingZeros();
        integerDigits = Math.max(integerDigits, stripped.precision() - stripped.scale());
        scale = Math.max(scale, d.scale());
        neededScale = Math.max(neededScale, stripped.scale());
        if (doubles && (stripped.precision() > DOUBLE_DIGITS || Math.abs(stripped.scale()) > 300)) {
            double near = stripped.doubleValue();
            doubles = !Double.isInfinite(near) && new BigDecimal(Double.toString(near)).compareTo(stripped) == 0;
        }
        return d.toPlainString();
    }

    /**
     * Precisione e scala che tengono tutti i valori passati come testo, senza
     * gli zeri finali se con quelli non ci stanno.
     *
     * @param max la precisione più grande del motore
     * @return {@code null} se non esistono, o se qualche valore non è un numero finito
     */
    Size exact(int max) {
        if (!values || !numbers) {
            return null;
        }
        for (int s : new int[] {scale, neededScale}) {
            int digits = Math.max(1, integerDigits + s);
            if (digits <= max) {
                // Due misure sole: la stessa query copiata domani ha di solito lo stesso tipo.
                return new Size(digits <= 18 && max >= 18 ? 18 : max, s);
            }
        }
        return null;
    }

    /** Vero se ogni valore è uguale a come lo riscrive un double, o se non ce n'è nessuno. */
    boolean fitsDouble() {
        return doubles;
    }

    private static BigDecimal number(Object value) {
        return switch (value) {
            case BigDecimal d -> d;
            case java.math.BigInteger b -> new BigDecimal(b);
            case Long l -> BigDecimal.valueOf(l);
            case Integer i -> BigDecimal.valueOf(i);
            default -> {
                try {
                    yield new BigDecimal(value.toString().strip());
                } catch (NumberFormatException e) {
                    yield null;
                }
            }
        };
    }
}
