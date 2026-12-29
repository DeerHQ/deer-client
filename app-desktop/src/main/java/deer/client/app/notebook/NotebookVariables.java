package deer.client.app.notebook;

import deer.client.app.I18n;
import deer.client.app.grid.GridValues;
import deer.client.app.grid.SqlLiterals;
import deer.client.engine.ValueFormatter;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.TokenType;
import java.math.BigDecimal;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Le variabili fra celle: {@code ${cella.colonna}} nell'SQL di una cella
 * diventa il valore della colonna nella prima riga del risultato della
 * cella con quel nome. Il valore entra come letterale SQL: un numero com'è,
 * un testo tra apici (con gli apici raddoppiati), {@code NULL} per un valore
 * nullo. Per questo la variabile si scrive senza apici intorno:
 * {@code WHERE nome = ${top.nome}}.
 *
 * <p>Nei testi tra apici, nei nomi tra virgolette e nei commenti {@code ${…}} è
 * testo come il resto: non si sostituisce e non chiede nessuna cella.
 *
 * <p>Per un valore mascherato o abbreviato nel file occorre rieseguire la cella
 * di origine, così il valore completo arriva dal database. Uno troppo lungo, di cui anche il
 * database dà solo l'inizio, non si usa: la cella si ferma e lo dice.
 */
public final class NotebookVariables {
    /** {@code ${nome.colonna}}. */
    public static final Pattern VARIABLE = Pattern.compile("\\$\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\.\\s*"
            + "([^}]+?)\\s*}");

    private NotebookVariables() {}

    /**
     * La prima riga di una cella.
     *
     * @param columns i nomi delle colonne
     * @param jdbcTypes i tipi JDBC, nello stesso ordine
     * @param values i valori della prima riga; testi se vengono dal file
     * @param masked i nomi delle colonne mascherate (il valore non è quello vero)
     * @param fromFile vero per la riga salvata, che può contenere anteprime dei testi lunghi
     */
    public record FirstRow(List<String> columns, List<Integer> jdbcTypes, List<Object> values, Set<String> masked,
            boolean fromFile) {
        public FirstRow {
            columns = List.copyOf(columns);
            jdbcTypes = List.copyOf(jdbcTypes);
            values = java.util.Collections.unmodifiableList(new ArrayList<>(values));
            masked = Set.copyOf(masked);
        }

        /** La prima riga letta dal database: un valore letto in parte lo riconosce {@link ValueFormatter#isPreview}. */
        public FirstRow(List<String> columns, List<Integer> jdbcTypes, List<Object> values, Set<String> masked) {
            this(columns, jdbcTypes, values, masked, false);
        }

        /** La prima riga salvata nel file, se il risultato ne ha una. */
        public static Optional<FirstRow> of(Notebook.Result result) {
            if (result == null || result.error() != null || result.rows().isEmpty()) {
                return Optional.empty();
            }
            List<String> names = result.columns().stream().map(Notebook.Column::name).toList();
            List<Integer> types = result.columns().stream().map(Notebook.Column::jdbcType).toList();
            Set<String> masked = new LinkedHashSet<>();
            names.stream().filter(result::isMasked).forEach(masked::add);
            return Optional.of(new FirstRow(names, types, new ArrayList<>(result.rows().getFirst()), masked, true));
        }
    }

    /** Una variabile che non si può risolvere: il messaggio dice quale e perché. */
    public static final class VariableException extends Exception {
        private static final long serialVersionUID = 1L;

        public VariableException(String message) {
            super(message);
        }
    }

    /** I nomi delle celle citate nelle variabili del testo, anche nei commenti, nell'ordine, senza doppioni. */
    public static List<String> references(String sql) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = VARIABLE.matcher(sql == null ? "" : sql);
        while (m.find()) {
            out.add(m.group(1));
        }
        return List.copyOf(out);
    }

    /**
     * L'SQL con le variabili sostituite.
     *
     * @param sql il testo della cella
     * @param self il nome della cella stessa: una cella non legge sé stessa
     * @param rows dà la prima riga della cella col nome chiesto, se c'è
     * @throws VariableException se mancano la cella, la riga o la colonna, o il valore è mascherato o abbreviato
     */
    public static String substitute(String sql, String self, Function<String, Optional<FirstRow>> rows)
            throws VariableException {
        return substitute(sql, self, rows, SqlLiterals.Dialect.STANDARD, SqlFlavor.STANDARD);
    }

    /**
     * Come sopra, per il motore della cella.
     *
     * @param dialect come si scrivono i booleani: non tutti hanno {@code TRUE}
     * @param flavor come si riconoscono testi, nomi tra virgolette e commenti
     */
    public static String substitute(String sql, String self, Function<String, Optional<FirstRow>> rows,
            SqlLiterals.Dialect dialect, SqlFlavor flavor) throws VariableException {
        Matcher m = VARIABLE.matcher(sql);
        SqlLexer lexer = new SqlLexer(flavor);
        SqlLexer.Cursor token = lexer.cursor(sql, 0);
        StringBuilder out = new StringBuilder();
        int copied = 0;
        int from = 0;
        while (m.find(from)) {
            while (token.end() <= m.start() && token.next()) {
                // Il token in cui comincia la variabile dice se è codice.
            }
            if (!code(token.type())) {
                from = token.end();
                continue;
            }
            String cell = m.group(1);
            String column = m.group(2);
            // Come è scritta nella cella: le graffe non possono stare nel testo di un messaggio.
            String variable = "${" + cell + "." + column + "}";
            if (self != null && cell.equalsIgnoreCase(self)) {
                throw new VariableException(I18n.t("notebook.var.self", cell, variable));
            }
            FirstRow row = rows.apply(cell)
                    .orElseThrow(() -> new VariableException(I18n.t("notebook.var.noRow", variable, cell)));
            int index = indexOf(row.columns(), column);
            if (index < 0) {
                throw new VariableException(I18n.t("notebook.var.noColumn", cell, column,
                        String.join(", ", row.columns())));
            }
            String name = row.columns().get(index);
            if (row.masked().stream().anyMatch(x -> x.equalsIgnoreCase(name))) {
                throw new VariableException(I18n.t("notebook.var.masked", variable, cell));
            }
            int type = index < row.jdbcTypes().size() ? row.jdbcTypes().get(index) : Types.OTHER;
            Object value = index < row.values().size() ? row.values().get(index) : null;
            if (row.fromFile()) {
                value = reopened(value, type);
            }
            if (row.fromFile() && value instanceof String text && NotebookResults.isPreview(text)) {
                throw new VariableException(I18n.t("notebook.var.preview", variable, cell));
            }
            if (binary(row, value, type)) {
                throw new VariableException(I18n.t("notebook.var.binary", variable));
            }
            if (!row.fromFile() && ValueFormatter.isPreview(value)) {
                throw new VariableException(I18n.t("notebook.var.partial", variable));
            }
            out.append(sql, copied, m.start()).append(value instanceof Boolean b ? dialect.booleans().apply(b)
                    : literal(value, type));
            copied = m.end();
            from = copied;
            // Un apice nel nome della colonna non apre un testo: si riparte da dopo la variabile.
            token = lexer.cursor(sql, from);
        }
        return out.append(sql, copied, sql.length()).toString();
    }

    /** Nel file ogni valore è un testo: un booleano torna tale, o il motore lo leggerebbe come una stringa. */
    private static Object reopened(Object value, int jdbcType) {
        if (value instanceof String s && (jdbcType == Types.BOOLEAN || jdbcType == Types.BIT)
                && (s.equals("true") || s.equals("false"))) {
            return Boolean.valueOf(s);
        }
        return value;
    }

    /** Vero per un binario letto dal database, e per il suo testo {@code 0x…} riletto dal file. */
    private static boolean binary(FirstRow row, Object value, int jdbcType) {
        return value instanceof byte[] || value instanceof ValueFormatter.Binary
                || value instanceof ValueFormatter.Lob lob && lob.binary()
                || row.fromFile() && value != null && GridValues.isBinaryType(jdbcType);
    }

    private static boolean code(TokenType type) {
        return type != TokenType.STRING && type != TokenType.QUOTED_IDENTIFIER && type != TokenType.COMMENT;
    }

    private static int indexOf(List<String> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).equals(name)) {
                return i;
            }
        }
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).equalsIgnoreCase(name)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Il valore come letterale SQL: numeri come sono, booleani come
     * {@code TRUE}/{@code FALSE}, tutto il resto come testo tra apici.
     * Un testo di una colonna numerica che è un numero entra come numero.
     */
    public static String literal(Object value, int jdbcType) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof Boolean b) {
            return b ? "TRUE" : "FALSE";
        }
        if (value instanceof Number n) {
            BigDecimal d = number(n.toString());
            if (d != null) {
                return d.toPlainString();
            }
        }
        if (value instanceof String s && numericType(jdbcType)) {
            BigDecimal d = number(s.strip());
            if (d != null) {
                return d.toPlainString();
            }
        }
        if (value instanceof byte[]) {
            throw new IllegalArgumentException("valore binario");
        }
        return "'" + value.toString().replace("'", "''") + "'";
    }

    private static BigDecimal number(String s) {
        if (s.isEmpty() || !s.matches("[-+]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][-+]?\\d+)?")) {
            return null;
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean numericType(int t) {
        return switch (t) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.DECIMAL, Types.NUMERIC,
                    Types.REAL, Types.FLOAT, Types.DOUBLE -> true;
            default -> false;
        };
    }
}
