package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.engine.DataEditor;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Una modifica in blocco delle celle selezionate: un valore, {@code NULL} o
 * il predefinito, trova e sostituisci (anche con un'espressione regolare),
 * prefisso e suffisso, oppure un'operazione aritmetica sui numeri. Il
 * risultato è il testo da scrivere nella cella, come se l'utente l'avesse
 * scritto: passa dalle modifiche in sospeso e dal loro SQL.
 *
 * @param kind il genere di modifica
 * @param text il valore per {@link Kind#SET}, il testo cercato per {@link Kind#REPLACE}
 * @param replacement il testo nuovo per {@link Kind#REPLACE}
 * @param regex vero se {@code text} è un'espressione regolare
 * @param ignoreCase vero per cercare senza distinguere maiuscole e minuscole
 * @param prefix il prefisso per {@link Kind#AFFIX}
 * @param suffix il suffisso per {@link Kind#AFFIX}
 * @param operator l'operazione per {@link Kind#ARITHMETIC}
 * @param operand il secondo operando per {@link Kind#ARITHMETIC}
 */
public record BulkEdit(Kind kind, String text, String replacement, boolean regex, boolean ignoreCase, String prefix,
        String suffix, Operator operator, BigDecimal operand) {

    /** Il genere di modifica. */
    public enum Kind {
        /** Scrive lo stesso valore in ogni cella. */
        SET,
        /** Imposta {@code NULL}. */
        NULL,
        /** Imposta il valore predefinito della colonna. */
        DEFAULT,
        /** Trova e sostituisci nel testo della cella. */
        REPLACE,
        /** Aggiunge prefisso e suffisso. */
        AFFIX,
        /** Un'operazione aritmetica sui valori numerici. */
        ARITHMETIC
    }

    /** L'operazione aritmetica. */
    public enum Operator {
        ADD("+"), SUBTRACT("−"), MULTIPLY("×"), DIVIDE("÷");

        private final String symbol;

        Operator(String symbol) {
            this.symbol = symbol;
        }

        public String symbol() {
            return symbol;
        }
    }

    /** Cifre fino alle quali un quoziente si tiene com'è: quelle di un {@code DECIMAL} lungo. */
    private static final int EXACT_DIGITS = 38;

    /**
     * L'esito su una cella.
     *
     * @param changed vero se la cella cambia
     * @param text il testo nuovo, {@code null} per NULL o {@link DataEditor#DEFAULT_MARKER} per il predefinito;
     *     significativo solo se {@code changed}
     */
    public record Outcome(boolean changed, Object text) {
        static final Outcome SAME = new Outcome(false, null);
    }

    /** Normalizza i testi mancanti. */
    public BulkEdit {
        text = text == null ? "" : text;
        replacement = replacement == null ? "" : replacement;
        prefix = prefix == null ? "" : prefix;
        suffix = suffix == null ? "" : suffix;
    }

    /** Scrive {@code value} in ogni cella. */
    public static BulkEdit set(String value) {
        return new BulkEdit(Kind.SET, value, "", false, false, "", "", null, null);
    }

    /** Un genere senza parametri: {@link Kind#NULL} o {@link Kind#DEFAULT}. */
    public static BulkEdit of(Kind kind) {
        return new BulkEdit(kind, "", "", false, false, "", "", null, null);
    }

    /** Trova e sostituisci. */
    public static BulkEdit replace(String find, String replacement, boolean regex, boolean ignoreCase) {
        return new BulkEdit(Kind.REPLACE, find, replacement, regex, ignoreCase, "", "", null, null);
    }

    /** Prefisso e suffisso. */
    public static BulkEdit affix(String prefix, String suffix) {
        return new BulkEdit(Kind.AFFIX, "", "", false, false, prefix, suffix, null, null);
    }

    /** Un'operazione aritmetica. */
    public static BulkEdit arithmetic(Operator operator, BigDecimal operand) {
        return new BulkEdit(Kind.ARITHMETIC, "", "", false, false, "", "", operator, operand);
    }

    /**
     * Controlla i parametri prima di applicare: l'espressione regolare, la
     * divisione per zero, l'operando che manca.
     *
     * @throws IllegalArgumentException con un messaggio da mostrare
     */
    public void validate() {
        switch (kind) {
            case REPLACE -> {
                if (text.isEmpty()) {
                    throw new IllegalArgumentException(I18n.t("grid.bulk.emptySearch"));
                }
                if (regex) {
                    try {
                        pattern();
                    } catch (PatternSyntaxException e) {
                        throw new IllegalArgumentException(I18n.t("grid.bulk.badRegex", e.getDescription()), e);
                    }
                }
            }
            case ARITHMETIC -> {
                if (operator == null || operand == null) {
                    throw new IllegalArgumentException("Manca l'operando");
                }
                if (operator == Operator.DIVIDE && operand.signum() == 0) {
                    throw new IllegalArgumentException(I18n.t("grid.bulk.divideByZero"));
                }
            }
            default -> {
                // Niente da controllare.
            }
        }
    }

    private Pattern pattern() {
        int flags = ignoreCase ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0;
        return regex ? Pattern.compile(text, flags) : Pattern.compile(Pattern.quote(text), flags);
    }

    /**
     * Applica la modifica al valore mostrato di una cella. Trova e
     * sostituisci, prefisso e aritmetica lasciano stare i {@code NULL};
     * l'aritmetica lascia stare anche i valori che non sono numeri.
     */
    public Outcome apply(Object current) {
        String now = current == null ? null : GridValues.text(current);
        Object next = switch (kind) {
            case SET -> text;
            case NULL -> null;
            case DEFAULT -> DataEditor.DEFAULT_MARKER;
            case REPLACE -> {
                if (now == null) {
                    yield now;
                }
                Matcher m = pattern().matcher(now);
                yield m.find() ? m.replaceAll(regex ? replacement : Matcher.quoteReplacement(replacement)) : now;
            }
            case AFFIX -> now == null ? null : prefix + now + suffix;
            case ARITHMETIC -> arithmetic(current, now);
        };
        boolean same = next == null ? now == null : next.equals(now);
        return same ? Outcome.SAME : new Outcome(true, next);
    }

    private String arithmetic(Object current, String now) {
        BigDecimal v = current instanceof Number || current instanceof String ? GridValues.number(current) : null;
        if (v == null) {
            return now;
        }
        BigDecimal r = switch (operator) {
            case ADD -> v.add(operand);
            case SUBTRACT -> v.subtract(operand);
            case MULTIPLY -> v.multiply(operand);
            case DIVIDE -> quotient(v, operand);
        };
        return r.stripTrailingZeros().toPlainString();
    }

    /**
     * Il quoziente esatto se sta in {@link #EXACT_DIGITS} cifre. Se no è arrotondato, a 16 cifre o a quelle della
     * parte intera più sei decimali: le unità di un intero lungo non si perdono mai.
     */
    private static BigDecimal quotient(BigDecimal v, BigDecimal operand) {
        int whole = v.precision() - v.scale() - (operand.precision() - operand.scale()) + 1;
        int rounded = Math.max(MathContext.DECIMAL64.getPrecision(), whole + 6);
        try {
            BigDecimal exact = v.divide(operand).stripTrailingZeros();
            if (exact.precision() <= Math.max(EXACT_DIGITS, rounded)) {
                return exact;
            }
        } catch (ArithmeticException e) {
            // Un quoziente periodico non ha una forma esatta.
        }
        return v.divide(operand, new MathContext(rounded, RoundingMode.HALF_EVEN));
    }

    /** Come mostrare la modifica in breve, nella conferma. */
    public String describe() {
        return switch (kind) {
            case SET -> "= " + text;
            case NULL -> "= NULL";
            case DEFAULT -> "= DEFAULT";
            case REPLACE -> text + " → " + replacement + (regex ? " (regex)" : "");
            case AFFIX -> prefix + "…" + suffix;
            case ARITHMETIC -> operator.symbol() + " " + operand.toPlainString();
        };
    }
}
