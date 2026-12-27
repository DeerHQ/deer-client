package deer.client.app.grid;

import java.util.List;

/**
 * Una regola di colore della griglia: se il valore della colonna soddisfa
 * l'operatore con il valore dato, la cella prende lo sfondo scelto. Le
 * regole valgono per la vista in cui sono state scritte e non si salvano.
 *
 * @param column nome della colonna, come la chiama il risultato
 * @param operator l'operatore; {@link CellFilter.Operator#IN} non si usa
 * @param value il valore con cui confrontare, come testo (ignorato da
 *     {@code IS NULL} e {@code IS NOT NULL})
 * @param color lo sfondo
 */
public record ColorRule(String column, CellFilter.Operator operator, String value, Color color) {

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
    public boolean matches(String columnName, Object cell) {
        if (!column.equals(columnName)) {
            return false;
        }
        return CellFilter.matches(operator, cell, operator.unary() ? null : value, List.of());
    }

    /** Lo sfondo della prima regola che vale per la cella, o {@code null} se nessuna vale. */
    public static Color colorFor(List<ColorRule> rules, String columnName, Object cell) {
        for (ColorRule r : rules) {
            if (r.matches(columnName, cell)) {
                return r.color();
            }
        }
        return null;
    }
}
