package deer.client.app.grid;

import deer.client.db.ColumnInfo;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * Applica le {@link ConditionalFormat formattazioni condizionali} alle
 * celle: tiene minimo e massimo di ogni colonna formattata, calcolati sulle
 * righe caricate, e per un valore dice lo stile della cella e l'icona.
 */
public final class ConditionalFormats {
    /** Trasparenza dei colori: il testo resta leggibile nel tema chiaro e in quello scuro. */
    static final double ALPHA = 0.45;

    private final BiFunction<List<Object>, Integer, Object> valueAt;
    private List<ConditionalFormat> formats = List.of();
    private final Map<String, Range> ranges = new HashMap<>();

    /** Gli estremi con tutte le cifre: in un {@code double} due interi a 64 bit vicini sono lo stesso. */
    private record Range(BigDecimal low, BigDecimal high) {
        /** L'intervallo allargato ai numeri di una colonna; {@code null} se non ce ne sono, né prima né adesso. */
        static Range widened(Range known, List<? extends List<Object>> rows, int column,
                BiFunction<List<Object>, Integer, Object> valueAt) {
            BigDecimal lo = known == null ? null : known.low;
            BigDecimal hi = known == null ? null : known.high;
            for (List<Object> row : rows) {
                BigDecimal n = exact(valueAt.apply(row, column));
                if (n != null) {
                    lo = lo == null || n.compareTo(lo) < 0 ? n : lo;
                    hi = hi == null || n.compareTo(hi) > 0 ? n : hi;
                }
            }
            return lo == null ? null : new Range(lo, hi);
        }

        boolean sameAs(Range other) {
            return other != null && low.compareTo(other.low) == 0 && high.compareTo(other.high) == 0;
        }

        /** Dove cade il numero, da 0 (il minimo) a 1 (il massimo); 1 se sono tutti uguali. */
        double position(BigDecimal n) {
            if (high.compareTo(low) == 0) {
                return 1;
            }
            double t = n.subtract(low, MathContext.DECIMAL128).divide(high.subtract(low, MathContext.DECIMAL128),
                    MathContext.DECIMAL64).doubleValue();
            return Math.max(0, Math.min(1, t));
        }
    }

    private static BigDecimal exact(Object v) {
        return v instanceof Boolean ? null : GridValues.number(v);
    }

    public ConditionalFormats() {
        this((row, index) -> index < row.size() ? row.get(index) : null);
    }

    /** Legge i valori effettivi della griglia, anche quando una modifica è ancora in sospeso. */
    public ConditionalFormats(BiFunction<List<Object>, Integer, Object> valueAt) {
        this.valueAt = valueAt;
    }

    /** L'icona di una cella. */
    public enum IconLevel {
        /** Il terzo più basso. */
        LOW,
        /** Il terzo centrale. */
        MIDDLE,
        /** Il terzo più alto. */
        HIGH
    }

    /**
     * Come si mostra una cella.
     *
     * @param style lo stile CSS in linea per lo sfondo, vuoto se nessuno
     * @param icon l'icona, {@code null} se nessuna
     * @param iconColor il colore dell'icona, {@code #rrggbb}
     */
    public record Look(String style, IconLevel icon, String iconColor) {
        /** Nessuna formattazione. */
        public static final Look NONE = new Look("", null, null);
    }

    /** Le formattazioni attive. */
    public List<ConditionalFormat> formats() {
        return formats;
    }

    /** Cambia le formattazioni; gli intervalli si ricalcolano con {@link #update}. */
    public void setFormats(List<ConditionalFormat> formats) {
        this.formats = formats == null ? List.of() : List.copyOf(formats);
    }

    /** Vero se non c'è nessuna formattazione. */
    public boolean isEmpty() {
        return formats.isEmpty();
    }

    /** Ricalcola minimo e massimo delle colonne formattate sulle righe date. */
    public void update(List<ColumnInfo> columns, List<List<Object>> rows) {
        ranges.clear();
        extend(columns, rows);
    }

    /**
     * Allarga minimo e massimo con righe arrivate in fondo a quelle già viste,
     * senza rileggere le altre.
     *
     * @return vero se un intervallo è cambiato: le celle già disegnate vanno ridisegnate
     */
    public boolean extend(List<ColumnInfo> columns, List<? extends List<Object>> added) {
        if (formats.isEmpty()) {
            return false;
        }
        boolean changed = false;
        Set<String> done = new HashSet<>();
        for (ConditionalFormat f : formats) {
            int index = -1;
            for (int i = 0; i < columns.size(); i++) {
                if (columns.get(i).label().equals(f.column())) {
                    index = i;
                    break;
                }
            }
            if (index < 0 || !done.add(f.column())) {
                continue;
            }
            Range known = ranges.get(f.column());
            Range r = Range.widened(known, added, index, valueAt);
            if (r != null && !r.sameAs(known)) {
                ranges.put(f.column(), r);
                changed = true;
            }
        }
        return changed;
    }

    /** L'intervallo calcolato di una colonna, {@code null} se non ha numeri. */
    public double[] range(String column) {
        Range r = ranges.get(column);
        return r == null ? null : new double[] {r.low().doubleValue(), r.high().doubleValue()};
    }

    /** Come mostrare il valore di una cella della colonna: la prima formattazione di sfondo e la prima icona. */
    public Look look(String column, Object value) {
        if (formats.isEmpty()) {
            return Look.NONE;
        }
        Range r = ranges.get(column);
        BigDecimal v = exact(value);
        if (r == null || v == null) {
            return Look.NONE;
        }
        double t = r.position(v);
        String style = "";
        IconLevel icon = null;
        String iconColor = null;
        for (ConditionalFormat f : formats) {
            if (!f.column().equals(column)) {
                continue;
            }
            switch (f.kind()) {
                case DATA_BAR -> {
                    if (style.isEmpty()) {
                        style = dataBar(f.low(), t);
                    }
                }
                case TWO_COLOR_SCALE -> {
                    if (style.isEmpty()) {
                        style = background(mix(f.low(), f.high(), t));
                    }
                }
                case THREE_COLOR_SCALE -> {
                    if (style.isEmpty()) {
                        style = background(t < 0.5 ? mix(f.low(), f.middle(), t * 2) : mix(f.middle(), f.high(),
                                (t - 0.5) * 2));
                    }
                }
                case ICONS -> {
                    if (icon == null) {
                        icon = t < 1.0 / 3 ? IconLevel.LOW : t < 2.0 / 3 ? IconLevel.MIDDLE : IconLevel.HIGH;
                        iconColor = switch (icon) {
                            case LOW -> f.low();
                            case MIDDLE -> f.middle();
                            case HIGH -> f.high();
                        };
                    }
                }
            }
        }
        return new Look(style, icon, iconColor);
    }

    /** Il colore a metà strada {@code t} tra due colori. */
    static int[] mix(String a, String b, double t) {
        int[] x = ConditionalFormat.rgb(a);
        int[] y = ConditionalFormat.rgb(b);
        int[] out = new int[3];
        for (int i = 0; i < 3; i++) {
            out[i] = (int) Math.round(x[i] + (y[i] - x[i]) * t);
        }
        return out;
    }

    private static String rgba(int[] c) {
        return String.format(Locale.ROOT, "rgba(%d,%d,%d,%.2f)", c[0], c[1], c[2], ALPHA);
    }

    private static String background(int[] c) {
        return "-fx-background-color: " + rgba(c) + ";";
    }

    /** Una barra da sinistra lunga {@code t} della cella; almeno un filo per il minimo. */
    private static String dataBar(String color, double t) {
        double pct = Math.max(2, t * 100);
        String c = rgba(ConditionalFormat.rgb(color));
        return String.format(Locale.ROOT, "-fx-background-color: linear-gradient(to right, %s 0%%, %s %.1f%%, "
                + "transparent %.1f%%, transparent 100%%);", c, c, pct, pct);
    }
}
