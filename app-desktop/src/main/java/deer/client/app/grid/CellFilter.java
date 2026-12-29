package deer.client.app.grid;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Un filtro scelto dal menu di una cella: una colonna, un operatore e i
 * valori della cella (o delle celle selezionate, per {@code IN}). Si
 * traduce in una condizione SQL con {@link #toSql(UnaryOperator)} oppure si
 * applica alle righe caricate con {@link #test(List)}.
 *
 * @param column nome della colonna, come la chiama il risultato
 * @param columnIndex posizione della colonna nella riga
 * @param jdbcType tipo {@link java.sql.Types} della colonna
 * @param operator l'operatore
 * @param values i valori: uno per gli operatori di confronto, nessuno per
 *     {@code IS NULL} e {@code IS NOT NULL}, uno o più per {@code IN}
 * @param likeColumn l'espressione SQL del motore per cercare il testo, o {@code null} per usare la colonna
 */
public record CellFilter(String column, int columnIndex, int jdbcType, Operator operator, List<Object> values,
        String likeColumn) {

    /** Gli operatori del filtro. */
    public enum Operator {
        /** {@code = valore}; con {@code NULL} diventa {@code IS NULL}. */
        EQUAL("="),
        /** {@code <> valore}; con {@code NULL} diventa {@code IS NOT NULL}. */
        NOT_EQUAL("<>"),
        /** {@code > valore}. */
        GREATER(">"),
        /** {@code < valore}. */
        LESS("<"),
        /** {@code >= valore}. */
        GREATER_OR_EQUAL(">="),
        /** {@code <= valore}. */
        LESS_OR_EQUAL("<="),
        /** {@code IS NULL}. */
        IS_NULL("IS NULL"),
        /** {@code IS NOT NULL}. */
        IS_NOT_NULL("IS NOT NULL"),
        /** {@code LIKE '%valore%'}. */
        CONTAINS("LIKE"),
        /** {@code IN (valori)}. */
        IN("IN");

        private final String sql;

        Operator(String sql) {
            this.sql = sql;
        }

        /** L'operatore come si scrive in SQL. */
        public String sql() {
            return sql;
        }

        /** Il simbolo da mostrare nei menu. */
        public String symbol() {
            return switch (this) {
                case NOT_EQUAL -> "≠";
                case GREATER_OR_EQUAL -> "≥";
                case LESS_OR_EQUAL -> "≤";
                default -> sql;
            };
        }

        /** Vero se l'operatore non usa un valore. */
        public boolean unary() {
            return this == IS_NULL || this == IS_NOT_NULL;
        }
    }

    /** Il carattere di escape per {@code LIKE}: lo stesso in ogni database, senza barre rovesciate. */
    static final char LIKE_ESCAPE = '!';

    /** Copia i valori, che possono contenere {@code null}. */
    public CellFilter {
        values = Collections.unmodifiableList(new ArrayList<>(values == null ? List.of() : values));
    }

    public CellFilter(String column, int columnIndex, int jdbcType, Operator operator, List<Object> values) {
        this(column, columnIndex, jdbcType, operator, values, null);
    }

    /**
     * La condizione SQL, con l'identificatore quotato da {@code quoter} e i
     * valori come letterali sicuri ({@link SqlLiterals}).
     *
     * @throws IllegalArgumentException se un valore non si può scrivere come letterale
     */
    public String toSql(UnaryOperator<String> quoter) {
        return toSql(quoter, SqlLiterals.Dialect.STANDARD);
    }

    /**
     * La condizione SQL per un database vero, con i valori scritti come
     * vuole il motore ({@link SqlLiterals.Dialect#of}).
     *
     * @throws IllegalArgumentException se un valore non si può scrivere come letterale
     */
    public String toSql(UnaryOperator<String> quoter, SqlLiterals.Dialect dialect) {
        String col = quoter.apply(column);
        Object first = values.isEmpty() ? null : values.getFirst();
        return switch (operator) {
            case IS_NULL, IS_NOT_NULL -> col + " " + operator.sql();
            case EQUAL -> first == null ? col + " IS NULL" : col + " = " + SqlLiterals.literal(first, jdbcType, dialect);
            case NOT_EQUAL -> first == null ? col + " IS NOT NULL"
                    : col + " <> " + SqlLiterals.literal(first, jdbcType, dialect);
            case GREATER, LESS, GREATER_OR_EQUAL, LESS_OR_EQUAL -> {
                if (first == null) {
                    throw new IllegalArgumentException("confronto con NULL");
                }
                yield col + " " + operator.sql() + " " + SqlLiterals.literal(first, jdbcType, dialect);
            }
            case CONTAINS -> like(likeColumn == null ? col : likeColumn, first == null ? "" : GridValues.text(first),
                    dialect);
            case IN -> in(col, dialect);
        };
    }

    private static String like(String col, String text, SqlLiterals.Dialect dialect) {
        StringBuilder pattern = new StringBuilder();
        boolean escaped = false;
        for (char c : text.toCharArray()) {
            if (c == '%' || c == '_' || c == LIKE_ESCAPE) {
                pattern.append(LIKE_ESCAPE);
                escaped = true;
            }
            pattern.append(c);
        }
        String sql = col + " LIKE " + dialect.strings().apply("%" + pattern + "%", java.sql.Types.VARCHAR);
        return escaped ? sql + " ESCAPE '" + LIKE_ESCAPE + "'" : sql;
    }

    private String in(String col, SqlLiterals.Dialect dialect) {
        List<String> literals = new ArrayList<>();
        boolean withNull = false;
        for (Object v : distinct(values)) {
            if (v == null) {
                withNull = true;
            } else {
                literals.add(SqlLiterals.literal(v, jdbcType, dialect));
            }
        }
        if (literals.isEmpty()) {
            return col + " IS NULL";
        }
        String in = col + " IN (" + String.join(", ", literals) + ")";
        return withNull ? "(" + in + " OR " + col + " IS NULL)" : in;
    }

    /** I valori senza ripetizioni, nell'ordine in cui compaiono. */
    static List<Object> distinct(List<Object> values) {
        List<Object> out = new ArrayList<>();
        for (Object v : values) {
            if (out.stream().noneMatch(o -> GridValues.same(o, v))) {
                out.add(v);
            }
        }
        return out;
    }

    /** Vero se la riga caricata soddisfa il filtro. */
    public boolean test(List<Object> row) {
        Object cell = columnIndex >= 0 && columnIndex < row.size() ? row.get(columnIndex) : null;
        Object first = values.isEmpty() ? null : values.getFirst();
        return matches(operator, cell, first, values);
    }

    /**
     * Vero se il valore di una cella soddisfa l'operatore con l'operando dato,
     * con i confronti di {@link GridValues}. Per {@code IN} conta {@code all}.
     */
    static boolean matches(Operator operator, Object cell, Object operand, List<Object> all) {
        return switch (operator) {
            case IS_NULL -> cell == null;
            case IS_NOT_NULL -> cell != null;
            case EQUAL -> GridValues.same(cell, operand);
            case NOT_EQUAL -> operand == null ? cell != null : cell != null && !GridValues.same(cell, operand);
            case GREATER -> cell != null && operand != null && GridValues.compare(cell, operand) > 0;
            case LESS -> cell != null && operand != null && GridValues.compare(cell, operand) < 0;
            case GREATER_OR_EQUAL -> cell != null && operand != null && GridValues.compare(cell, operand) >= 0;
            case LESS_OR_EQUAL -> cell != null && operand != null && GridValues.compare(cell, operand) <= 0;
            case CONTAINS -> cell != null && GridValues.lower(cell).contains(GridValues.lower(operand));
            case IN -> all.stream().anyMatch(v -> GridValues.same(cell, v));
        };
    }

    /** Più filtri insieme, uniti da {@code AND}; vuoto se non ce n'è nessuno. */
    public static String and(List<CellFilter> filters, UnaryOperator<String> quoter) {
        return and(filters, quoter, SqlLiterals.Dialect.STANDARD);
    }

    /** Come {@link #and(List, UnaryOperator)}, con i valori scritti come vuole il motore. */
    public static String and(List<CellFilter> filters, UnaryOperator<String> quoter,
            SqlLiterals.Dialect dialect) {
        List<String> parts = new ArrayList<>();
        for (CellFilter f : filters) {
            // Ogni condizione è un solo predicato, o una disgiunzione già tra parentesi.
            parts.add(f.toSql(quoter, dialect));
        }
        return String.join(" AND ", parts);
    }
}
