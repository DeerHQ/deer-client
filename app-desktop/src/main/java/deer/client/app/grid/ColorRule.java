package deer.client.app.grid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Una regola di colore della griglia: se il valore della colonna soddisfa
 * l'operatore con il valore dato, la cella prende lo sfondo scelto. Le
 * regole valgono per la vista in cui sono state scritte e non si salvano.
 *
 * @param column etichetta e posizione tra le colonne con la stessa etichetta
 * @param operator l'operatore; {@link CellFilter.Operator#IN} non si usa
 * @param value il valore con cui confrontare, come testo (ignorato da
 *     {@code IS NULL} e {@code IS NOT NULL})
 * @param color lo sfondo
 */
public record ColorRule(Column column, CellFilter.Operator operator, String value, Color color) {

    /** Una colonna del risultato. La prima con una certa etichetta ha occorrenza 1. */
    public record Column(String label, int occurrence) {}

    /** Identifica le colonne nell'ordine del risultato, distinguendo le omonime. */
    public static List<Column> columns(List<String> labels) {
        Map<String, Integer> occurrences = new HashMap<>();
        List<Column> columns = new ArrayList<>(labels.size());
        for (String label : labels) {
            columns.add(new Column(label, occurrences.merge(label, 1, Integer::sum)));
        }
        return columns;
    }

    /** Una regola per la prima colonna con questa etichetta. */
    public ColorRule(String label, CellFilter.Operator operator, String value, Color color) {
        this(new Column(label, 1), operator, value, color);
    }

    /** Gli sfondi disponibili: ognuno è una classe di stile che usa i colori del tema. */
    public enum Color {
        /** Verde. */
        GREEN("cell-rule-green"),
        /** Rosso. */
        RED("cell-rule-red"),
        /** Giallo. */
        YELLOW("cell-rule-yellow"),
        /** Blu. */
        BLUE("cell-rule-blue"),
        /** Viola. */
        PURPLE("cell-rule-purple"),
        /** Grigio. */
        GRAY("cell-rule-gray");

        private final String styleClass;

        Color(String styleClass) {
            this.styleClass = styleClass;
        }

        /** La classe di stile della cella, definita in {@code grid.css}. */
        public String styleClass() {
            return styleClass;
        }
    }

    /** Normalizza il valore: mai {@code null}. */
    public ColorRule {
        value = value == null ? "" : value;
        if (operator == CellFilter.Operator.IN) {
            throw new IllegalArgumentException("IN non si usa nelle regole di colore");
        }
    }

    /** Vero se la regola vale per il valore di una cella di questa colonna. */
    private boolean matches(Column column, Object cell) {
        if (!this.column.equals(column)) {
            return false;
        }
        return CellFilter.matches(operator, cell, operator.unary() ? null : value, List.of());
    }

    /** Lo sfondo della prima regola che vale per la cella, o {@code null} se nessuna vale. */
    public static Color colorFor(List<ColorRule> rules, Column column, Object cell) {
        for (ColorRule r : rules) {
            if (r.matches(column, cell)) {
                return r.color();
            }
        }
        return null;
    }

    /** Lo sfondo per la prima colonna con questa etichetta. */
    public static Color colorFor(List<ColorRule> rules, String label, Object cell) {
        return colorFor(rules, new Column(label, 1), cell);
    }
}
