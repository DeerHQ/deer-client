package deer.client.app.grid;

import deer.client.db.Aggregation;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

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
            case AVG -> numbers == 0 ? null : average(sum, numbers);
            case MIN -> min;
            case MAX -> max;
        };
    }

    /**
     * La media: sedici cifre, e di più se non bastano per tutta la parte intera e per i decimali dei valori. Contare
     * le sole cifre darebbe a due {@code BIGINT} una media più piccola del minimo.
     */
    static BigDecimal average(BigDecimal sum, long numbers) {
        BigDecimal n = BigDecimal.valueOf(numbers);
        int whole = Math.max(0, sum.precision() - sum.scale() - n.precision() + 1);
        int digits = Math.max(MathContext.DECIMAL64.getPrecision(), whole + Math.max(6, sum.scale() + 4));
        return sum.divide(n, new MathContext(digits, RoundingMode.HALF_EVEN));
    }

    /** Il risultato come {@code double}, o {@code null} se non è un numero. */
    public Double doubleResult() {
        return AnalysisValues.number(result());
    }
}
