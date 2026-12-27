package deer.client.app.grid;

import deer.client.db.Aggregation;
import java.math.BigDecimal;
import java.math.MathContext;

/**
 * Accumula i valori di un gruppo per una funzione di aggregazione, come
 * farebbe il database: {@code COUNT} conta i valori non {@code NULL},
 * {@code SUM} e {@code AVG} usano solo i numeri, {@code MIN} e {@code MAX}
 * confrontano con l'ordine della griglia ({@link GridValues#ORDER}).
 */
public final class Accumulator {
    private final Aggregation function;
    private long count;
    private long numbers;
    private BigDecimal sum;
    private Object min;
    private Object max;

    /** Un accumulatore vuoto per la funzione. */
    public Accumulator(Aggregation function) {
        this.function = function;
    }

    /** Aggiunge un valore; {@code NULL} non conta. */
    public void add(Object value) {
        if (value == null) {
            return;
        }
        count++;
        BigDecimal n = value instanceof Boolean ? null : GridValues.number(value);
        if (n != null) {
            numbers++;
            sum = sum == null ? n : sum.add(n);
        }
        if (min == null || GridValues.compare(value, min) < 0) {
            min = value;
        }
        if (max == null || GridValues.compare(value, max) > 0) {
            max = value;
        }
    }

    /** Il risultato: un numero per {@code COUNT}, {@code SUM} e {@code AVG}, il valore per {@code MIN} e {@code MAX}. */
    public Object result() {
        return switch (function) {
            case COUNT -> count;
            case SUM -> sum;
            case AVG -> numbers == 0 ? null : sum.divide(BigDecimal.valueOf(numbers), MathContext.DECIMAL64);
            case MIN -> min;
            case MAX -> max;
        };
    }

    /** Il risultato come {@code double}, o {@code null} se non è un numero. */
    public Double doubleResult() {
        return AnalysisValues.number(result());
    }
}
