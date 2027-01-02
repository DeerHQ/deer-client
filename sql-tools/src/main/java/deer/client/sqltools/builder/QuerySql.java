package deer.client.sqltools.builder;

import deer.client.sqltools.builder.QueryModel.Aggregate;
import deer.client.sqltools.builder.QueryModel.Column;
import deer.client.sqltools.builder.QueryModel.Condition;
import deer.client.sqltools.builder.QueryModel.Join;
import deer.client.sqltools.builder.QueryModel.JoinType;
import deer.client.sqltools.builder.QueryModel.Operator;
import deer.client.sqltools.builder.QueryModel.Order;
import deer.client.sqltools.builder.QueryModel.Table;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Scrive l'SQL di un {@link QueryModel} nel dialetto dato.
 *
 * <ul>
 *   <li>I nomi di tabelle e colonne si quotano sempre con il dialetto: il
 *       catalogo li dà come sono, maiuscole comprese.</li>
 *   <li>Gli alias delle tabelle si scrivono così come sono se sono parole
 *       semplici, altrimenti quotati.</li>
 *   <li>Le tabelle si uniscono nell'ordine del disegno: ogni tabella si
 *       collega con i suoi join a quelle già scritte; una tabella senza
 *       collegamenti entra con {@code CROSS JOIN}.</li>
 *   <li>Con un'aggregazione il {@code GROUP BY} contiene tutte le altre
 *       colonne scelte.</li>
 *   <li>Il limite si scrive con {@link QueryDialect#limit}.</li>
 * </ul>
 */
public final class QuerySql {
    private static final Pattern SIMPLE = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern NUMBER = Pattern.compile("[-+]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][-+]?\\d+)?");
    private static final String INDENT = "    ";

    private QuerySql() {}

    /** L'SQL della query; con nessuna tabella, un testo vuoto. */
    public static String generate(QueryModel model, QueryDialect dialect) {
        return generate(model, dialect, c -> false);
    }

    /** Per le colonne di testo riconosciute dal catalogo anche un codice come 00186 è una stringa. */
    public static String generate(QueryModel model, QueryDialect dialect, Predicate<Condition> textColumn) {
        if (model.tables().isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("SELECT");
        if (model.distinct()) {
            sb.append(" DISTINCT");
        }
        List<Column> columns = model.columns().stream().filter(c -> model.table(c.alias()).isPresent()).toList();
        if (columns.isEmpty()) {
            sb.append(" *");
        } else {
            for (int i = 0; i < columns.size(); i++) {
                Column c = columns.get(i);
                sb.append(i == 0 ? "\n" + INDENT : ",\n" + INDENT).append(column(c.alias(), c.column(), c.aggregate(),
                        dialect));
                if (!c.label().isEmpty()) {
                    sb.append(" AS ").append(dialect.quote(c.label()));
                }
            }
        }
        sb.append("\nFROM ");
        from(model, dialect, sb);
        List<Condition> conditions = model.conditions().stream().filter(c -> model.table(c.alias()).isPresent())
                .toList();
        clause(sb, "WHERE", conditions.stream().filter(c -> c.aggregate() == Aggregate.NONE).toList(), dialect,
                textColumn);
        if (model.aggregated()) {
            List<String> group = columns.stream().filter(c -> c.aggregate() == Aggregate.NONE)
                    .map(c -> column(c.alias(), c.column(), Aggregate.NONE, dialect)).distinct().toList();
            if (!group.isEmpty()) {
                sb.append("\nGROUP BY ").append(String.join(", ", group));
            }
        }
        clause(sb, "HAVING", conditions.stream().filter(c -> c.aggregate() != Aggregate.NONE).toList(), dialect,
                textColumn);
        List<Order> order = model.orderBy().stream().filter(o -> model.table(o.alias()).isPresent()).toList();
        if (!order.isEmpty()) {
            sb.append("\nORDER BY ").append(String.join(", ", order.stream()
                    .map(o -> column(o.alias(), o.column(), o.aggregate(), dialect) + (o.descending() ? " DESC" : ""))
                    .toList()));
        }
        return dialect.limit(sb.toString(), model.limit());
    }

    /** Una clausola di condizioni; le parentesi che non tornano si pareggiano, e si vede nell'SQL. */
    private static void clause(StringBuilder sb, String keyword, List<Condition> conditions, QueryDialect dialect,
            Predicate<Condition> textColumn) {
        int depth = 0;
        for (int i = 0; i < conditions.size(); i++) {
            Condition c = conditions.get(i);
            sb.append(i == 0 ? "\n" + keyword + " " : "\n" + INDENT + (c.or() ? "OR " : "AND "));
            int opened = Math.max(0, c.open());
            if (c.not() < 0) {
                sb.append("(".repeat(opened));
            } else {
                int before = Math.min(c.not(), opened);
                sb.append("(".repeat(before)).append("NOT ").append("(".repeat(opened - before));
            }
            depth += Math.max(0, c.open());
            sb.append(condition(c, dialect, textColumn.test(c)));
            int close = Math.min(depth, Math.max(0, c.close()));
            sb.append(")".repeat(close));
            depth -= close;
        }
        sb.append(")".repeat(depth));
    }

    /** Il valore da scrivere in una colonna con {@code INSERT} o {@code UPDATE}. */
    public record Assignment(String column, String value, boolean expression, boolean text) {
        private String sql(QueryDialect dialect) {
            return text && !expression ? dialect.stringLiteral(value) : QuerySql.value(value, expression, dialect);
        }
    }

    /** {@code INSERT} nella sola tabella del disegno. */
    public static String insert(QueryModel model, List<Assignment> values, QueryDialect dialect) {
        Table t = model.tables().getFirst();
        return "INSERT INTO " + dialect.qualified(t.schema(), t.name()) + " ("
                + String.join(", ", values.stream().map(v -> dialect.quote(v.column())).toList()) + ")\nVALUES ("
                + String.join(", ", values.stream().map(v -> v.sql(dialect)).toList()) + ")";
    }

    /** {@code UPDATE} della sola tabella del disegno, con le sue condizioni. */
    public static String update(QueryModel model, List<Assignment> values, QueryDialect dialect,
            Predicate<Condition> textColumn) {
        Table t = model.tables().getFirst();
        StringBuilder sb = new StringBuilder("UPDATE ").append(dialect.qualified(t.schema(), t.name()))
                .append("\nSET ").append(String.join(",\n" + INDENT, values.stream()
                        .map(v -> dialect.quote(v.column()) + " = " + v.sql(dialect)).toList()));
        where(sb, model, dialect, textColumn);
        return sb.toString();
    }

    /** {@code DELETE} dalla sola tabella del disegno, con le sue condizioni. */
    public static String delete(QueryModel model, QueryDialect dialect, Predicate<Condition> textColumn) {
        Table t = model.tables().getFirst();
        StringBuilder sb = new StringBuilder("DELETE FROM ").append(dialect.qualified(t.schema(), t.name()));
        where(sb, model, dialect, textColumn);
        return sb.toString();
    }

    /** Quante righe toccano adesso {@code UPDATE} e {@code DELETE}. */
    public static String count(QueryModel model, QueryDialect dialect, Predicate<Condition> textColumn) {
        Table t = model.tables().getFirst();
        StringBuilder sb = new StringBuilder("SELECT COUNT(*) FROM ").append(dialect.qualified(t.schema(), t.name()));
        where(sb, model, dialect, textColumn);
        return sb.toString();
    }

    private static void where(StringBuilder sb, QueryModel model, QueryDialect dialect,
            Predicate<Condition> textColumn) {
        List<Condition> unqualified = model.conditions().stream()
                .filter(c -> c.aggregate() == Aggregate.NONE)
                .map(c -> new Condition("", c.column(), c.operator(), c.value(), c.expression(), c.aggregate(),
                        c.or(), c.open(), c.close(), c.not())).toList();
        // Il tipo della colonna si chiede con l'alias vero.
        String alias = model.tables().getFirst().alias();
        clause(sb, "WHERE", unqualified, dialect, c -> textColumn.test(new Condition(alias, c.column(), c.operator(),
                c.value(), c.expression())));
    }

    private static void from(QueryModel model, QueryDialect dialect, StringBuilder sb) {
        sb.append(table(model.tables().getFirst(), dialect));
        for (var step : model.joinSteps()) {
            String next = table(step.table(), dialect);
            if (step.on().isEmpty()) {
                sb.append("\n").append(INDENT).append("CROSS JOIN ").append(next);
            } else {
                Join head = step.on().getFirst();
                // Il tipo è scritto da sinistra a destra: la tabella nuova è a destra.
                JoinType type = step.orient(head, head.type());
                List<String> parts = new ArrayList<>();
                for (Join j : step.on()) {
                    parts.add(column(j.leftAlias(), j.leftColumn(), Aggregate.NONE, dialect) + " = "
                            + column(j.rightAlias(), j.rightColumn(), Aggregate.NONE, dialect));
                }
                sb.append("\n").append(INDENT).append(type.sql()).append(' ').append(next)
                        .append(" ON ").append(String.join(" AND ", parts));
            }
        }
    }

    private static String table(Table t, QueryDialect dialect) {
        String name = dialect.qualified(t.schema(), t.name());
        // «"Lista"» senza alias non basta: le colonne si scrivono «Lista."id"», e PostgreSQL legge «lista».
        return t.alias().equals(t.name()) && (t.schema() == null || t.schema().isBlank())
                && t.alias().equals(t.alias().toLowerCase(Locale.ROOT)) ? name
                : name + " " + alias(t.alias(), dialect);
    }

    /** L'alias di una tabella: com'è se è una parola semplice e non una parola chiave, altrimenti quotato. */
    public static String alias(String alias, QueryDialect dialect) {
        return SIMPLE.matcher(alias).matches() && !deer.client.sql.SqlKeywords.isKeyword(alias) ? alias
                : dialect.quote(alias);
    }

    private static String column(String alias, String column, Aggregate aggregate, QueryDialect dialect) {
        // Senza alias nelle istruzioni di modifica, che non ne hanno uno.
        return aggregate.apply((alias.isEmpty() ? "" : alias(alias, dialect) + ".") + dialect.quote(column));
    }

    private static String condition(Condition c, QueryDialect dialect, boolean text) {
        String left = column(c.alias(), c.column(), c.aggregate(), dialect);
        Operator op = c.operator();
        if (op.unary()) {
            return left + " " + op.sql();
        }
        if (op == Operator.EXISTS || op == Operator.NOT_EXISTS) {
            return op.sql() + " (" + value(c.value(), true, dialect) + ")";
        }
        if (op == Operator.IN || op == Operator.NOT_IN) {
            if (c.expression()) {
                return left + " " + op.sql() + " (" + value(c.value(), true, dialect) + ")";
            }
            List<String> values = new ArrayList<>();
            for (Item item : splitList(c.value())) {
                values.add(text || item.quoted() ? dialect.stringLiteral(item.text())
                        : value(item.text(), false, dialect));
            }
            return left + " " + op.sql() + " (" + String.join(", ", values) + ")";
        }
        String right = text && !c.expression() ? dialect.stringLiteral(c.value())
                : value(c.value(), c.expression(), dialect);
        return left + " " + op.sql() + " " + right;
    }

    /**
     * Un valore: un'espressione così com'è; un numero com'è; il resto come
     * stringa del dialetto. Un valore vuoto è la stringa vuota.
     */
    static String value(String value, boolean expression, QueryDialect dialect) {
        if (expression) {
            return value.isBlank() ? "NULL" : value.strip();
        }
        String v = value.strip();
        if (isNumber(v)) {
            return v;
        }
        return dialect.stringLiteral(value);
    }

    /** Vero per un numero decimale, che si scrive senza apici. */
    static boolean isNumber(String text) {
        return NUMBER.matcher(text).matches();
    }

    /**
     * Un valore di una lista.
     *
     * @param text il valore, senza gli apici attorno
     * @param quoted vero se era tra apici: è una stringa, anche se sembra un numero o ha spazi ai bordi
     */
    record Item(String text, boolean quoted) {}

    /** I valori di una lista separata da virgole; le virgole di un valore tra apici restano nel valore. */
    static List<Item> splitList(String text) {
        List<Item> out = new ArrayList<>();
        int i = 0;
        while (i <= text.length()) {
            int start = i;
            while (start < text.length() && Character.isWhitespace(text.charAt(start))) {
                start++;
            }
            int close = closingQuote(text, start);
            int comma = text.indexOf(',', close < 0 ? i : close);
            int end = comma < 0 ? text.length() : comma;
            if (close >= 0 && text.substring(close, end).isBlank()) {
                out.add(new Item(text.substring(start + 1, close - 1).replace("''", "'"), true));
            } else {
                out.add(new Item(text.substring(i, end).strip(), false));
            }
            i = end + 1;
        }
        // Una virgola in fondo non aggiunge un valore, e un testo vuoto non ne ha.
        if (!out.getLast().quoted() && out.getLast().text().isEmpty()) {
            out.removeLast();
        }
        return out;
    }

    /** La posizione dopo l'apice che chiude il valore cominciato a {@code open}; -1 se non è tra apici. */
    private static int closingQuote(String text, int open) {
        if (open >= text.length() || text.charAt(open) != '\'') {
            return -1;
        }
        for (int i = open + 1; i < text.length(); i++) {
            if (text.charAt(i) == '\'') {
                if (i + 1 < text.length() && text.charAt(i + 1) == '\'') {
                    i++;
                } else {
                    return i + 1;
                }
            }
        }
        return -1;
    }
}
