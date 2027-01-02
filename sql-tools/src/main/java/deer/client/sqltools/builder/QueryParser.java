package deer.client.sqltools.builder;

import deer.client.sql.SqlAnalysis;
import deer.client.sql.SqlAnalyzer;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.TableReference;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import deer.client.sqltools.builder.QueryModel.Aggregate;
import deer.client.sqltools.builder.QueryModel.Column;
import deer.client.sqltools.builder.QueryModel.Condition;
import deer.client.sqltools.builder.QueryModel.Join;
import deer.client.sqltools.builder.QueryModel.JoinType;
import deer.client.sqltools.builder.QueryModel.Operator;
import deer.client.sqltools.builder.QueryModel.Order;
import deer.client.sqltools.builder.QueryModel.Table;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Il contrario di {@link QuerySql}: legge una {@code SELECT} semplice e ne fa
 * un {@link QueryModel}, per riaprirla nel costruttore visuale.
 *
 * <p>Prima la controlla l'analizzatore del dialetto ({@link SqlAnalyzer}, con
 * la grammatica ANTLR dove c'è): con errori di sintassi, CTE o sottoquery nel
 * {@code FROM} la query non si riapre. Poi la legge un riconoscitore prudente
 * che accetta solo ciò che il costruttore sa disegnare: colonne (anche con
 * {@code COUNT}, {@code SUM}, {@code AVG}, {@code MIN}, {@code MAX}), join
 * con condizioni di uguaglianza tra colonne, condizioni di {@code WHERE} e
 * {@code HAVING} con {@code AND}, {@code OR}, parentesi e sottoquery, il {@code GROUP BY} delle colonne non aggregate,
 * {@code ORDER BY} e il limite ({@code LIMIT}, {@code FETCH FIRST},
 * {@code TOP}). Il resto si rifiuta con il motivo.
 *
 * <p>I valori restano quelli scritti: una stringa con un prefisso o con una
 * barra inversa, un numero che non è decimale e simili si tengono come
 * espressione, cioè con il loro testo. Un nome senza virgolette prende le
 * maiuscole che gli dà il dialetto, perché {@link QuerySql} lo quota.
 */
public final class QueryParser {
    private static final Set<String> AGGREGATES = Set.of("COUNT", "SUM", "AVG", "MIN", "MAX");
    private static final Set<String> AFTER_TABLE = Set.of("JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS",
            "WHERE", "GROUP", "ORDER", "LIMIT", "FETCH", "ON", "OFFSET", "HAVING", "UNION", "INTERSECT", "EXCEPT",
            "MINUS", "NATURAL", "OUTER", "USING", "WINDOW", "FOR");
    private static final Set<String> CLAUSE_END = Set.of("AND", "OR", "GROUP", "ORDER", "LIMIT", "FETCH", "OFFSET",
            "HAVING", "UNION", "INTERSECT", "EXCEPT", "MINUS");

    /** Perché una query non si riapre nel costruttore. */
    public enum Problem {
        /** Il testo è vuoto. */
        EMPTY,
        /** Non è una {@code SELECT}. */
        NOT_SELECT,
        /** L'analizzatore del dialetto trova errori di sintassi. */
        SYNTAX,
        /** CTE, sottoquery o funzioni nel {@code FROM}. */
        SUBQUERY,
        /** {@code UNION}, {@code INTERSECT}, {@code EXCEPT}. */
        SET_OPERATION,
        /** {@code OR} o parentesi nelle condizioni. */
        COMPLEX_CONDITION,
        /** {@code HAVING}. */
        HAVING,
        /** Un'espressione al posto di una colonna. */
        EXPRESSION,
        /** Una colonna senza tabella in una query con più tabelle. */
        AMBIGUOUS_COLUMN,
        /** Una tabella scritta senza schema che sta in più schemi: lo dice il catalogo, non {@link #parse}. */
        AMBIGUOUS_TABLE,
        /** Un alias che non è di nessuna tabella. */
        UNKNOWN_TABLE,
        /** Un join non fatto di uguaglianze tra colonne. */
        JOIN_CONDITION,
        /** Un {@code CROSS JOIN} la cui posizione conta, e che il disegno sposterebbe. */
        CROSS_JOIN,
        /** Il {@code GROUP BY} non è quello delle colonne non aggregate. */
        GROUP_BY,
        /** {@code OFFSET}, un limite di zero righe o scritto in un altro modo. */
        LIMIT,
        /** Qualcos'altro che il costruttore non disegna. */
        OTHER
    }

    /**
     * L'esito della lettura.
     *
     * @param model il modello, se la query si riapre
     * @param problem il motivo, se non si riapre
     * @param detail il testo che non si capisce, vuoto se non serve
     */
    public record Result(Optional<QueryModel> model, Problem problem, String detail) {
        static Result ok(QueryModel model) {
            return new Result(Optional.of(model), null, "");
        }

        static Result fail(Problem problem, String detail) {
            return new Result(Optional.empty(), problem, detail == null ? "" : detail);
        }
    }

    /** Il riconoscimento si ferma con un problema. */
    private static final class Unsupported extends Exception {
        private static final long serialVersionUID = 1L;
        final Problem problem;
        final String detail;

        Unsupported(Problem problem, String detail) {
            super(problem.name(), null, false, false);
            this.problem = problem;
            this.detail = detail;
        }
    }

    private final String sql;
    private final SqlFlavor flavor;
    private final List<Token> tokens;
    private int pos;
    private final List<Table> tables = new ArrayList<>();
    private final List<Join> joins = new ArrayList<>();
    private final List<RawColumn> rawColumns = new ArrayList<>();
    private final List<RawCondition> rawConditions = new ArrayList<>();
    private final List<RawRef> groupBy = new ArrayList<>();
    private final List<RawOrder> rawOrder = new ArrayList<>();
    private boolean distinct;
    private int limit;
    private boolean selectStar;
    /** Le posizioni in {@link #tables} delle tabelle scritte con {@code CROSS JOIN}. */
    private final List<Integer> crossed = new ArrayList<>();

    private QueryParser(String sql, SqlFlavor flavor, List<Token> tokens) {
        this.sql = sql;
        this.flavor = flavor;
        this.tokens = tokens;
    }

    /**
     * Per una condizione importata su una colonna che il catalogo riconosce come testo.
     * Un numero scritto senza apici deve restare un numero anche dopo «Da SQL».
     */
    public static Condition onTextColumn(Condition c) {
        if (c.expression() || c.operator().unary()) {
            return c;
        }
        boolean number = c.operator() == Operator.IN
                ? QuerySql.splitList(c.value()).stream().anyMatch(i -> !i.quoted() && QuerySql.isNumber(i.text()))
                : QuerySql.isNumber(c.value());
        return number ? c.withValue(c.value(), true) : c;
    }

    /**
     * Legge la query.
     *
     * @param sql il testo, anche con commenti e punto e virgola finale
     * @param flavor il dialetto
     */
    public static Result parse(String sql, SqlFlavor flavor) {
        if (sql == null || sql.isBlank()) {
            return Result.fail(Problem.EMPTY, "");
        }
        SqlAnalyzer analyzer = SqlAnalyzer.forFlavor(flavor);
        int caret = firstSignificant(sql, flavor);
        SqlAnalysis analysis = analyzer.analyze(sql, caret);
        if (analyzer.hasGrammar() && !analysis.errors().isEmpty()) {
            return Result.fail(Problem.SYNTAX, analysis.errors().getFirst().message());
        }
        for (TableReference t : analysis.tables()) {
            if (t.kind() != TableReference.Kind.TABLE) {
                return Result.fail(Problem.SUBQUERY, t.name());
            }
        }
        List<Token> tokens = new ArrayList<>(new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant)
                .toList());
        while (!tokens.isEmpty() && (tokens.getLast().type() == TokenType.SEMICOLON
                || tokens.getLast().type() == TokenType.SLASH_TERMINATOR)) {
            tokens.removeLast();
        }
        for (Token t : tokens) {
            if (t.type() == TokenType.SEMICOLON) {
                return Result.fail(Problem.OTHER, ";");
            }
        }
        QueryParser p = new QueryParser(sql, flavor, merge(tokens));
        try {
            return Result.ok(p.run());
        } catch (Unsupported e) {
            return Result.fail(e.problem, e.detail);
        }
    }

    private static int firstSignificant(String sql, SqlFlavor flavor) {
        for (Token t : new SqlLexer(flavor).tokenize(sql)) {
            if (t.significant()) {
                return t.start();
            }
        }
        return 0;
    }

    /** Unisce gli operatori di due caratteri scritti attaccati: {@code <>}, {@code <=}, {@code >=}, {@code !=}. */
    private static List<Token> merge(List<Token> in) {
        List<Token> out = new ArrayList<>();
        for (Token t : in) {
            if (!out.isEmpty() && t.type() == TokenType.OPERATOR && out.getLast().type() == TokenType.OPERATOR
                    && out.getLast().end() == t.start()) {
                String two = out.getLast().text() + t.text();
                if (two.equals("<>") || two.equals("<=") || two.equals(">=") || two.equals("!=")) {
                    Token prev = out.removeLast();
                    out.add(new Token(TokenType.OPERATOR, prev.start(), t.end(), two));
                    continue;
                }
            }
            out.add(t);
        }
        return out;
    }

    // ------------------------------------------------------------------ lettura

    private QueryModel run() throws Unsupported {
        if (!word().equals("SELECT")) {
            throw new Unsupported(Problem.NOT_SELECT, text());
        }
        pos++;
        if (word().equals("ALL")) {
            pos++;
        } else if (word().equals("DISTINCT")) {
            distinct = true;
            pos++;
        }
        if (word().equals("TOP")) {
            pos++;
            boolean paren = is("(");
            if (paren) {
                pos++;
            }
            limit = rows("TOP");
            if (paren) {
                expect(")");
            }
            if (word().equals("PERCENT") || word().equals("WITH")) {
                throw new Unsupported(Problem.LIMIT, "TOP " + word());
            }
        }
        selectList();
        expectWord("FROM");
        table();
        joins();
        if (word().equals("WHERE")) {
            pos++;
            conditions(false);
        }
        if (word().equals("GROUP")) {
            pos++;
            expectWord("BY");
            do {
                groupBy.add(ref());
            } while (accept(","));
        }
        if (word().equals("HAVING")) {
            pos++;
            conditions(true);
        }
        if (word().equals("ORDER")) {
            pos++;
            expectWord("BY");
            do {
                rawOrder.add(order());
            } while (accept(","));
        }
        limitClause();
        if (pos < tokens.size()) {
            String w = word();
            if (Set.of("UNION", "INTERSECT", "EXCEPT", "MINUS").contains(w)) {
                throw new Unsupported(Problem.SET_OPERATION, w);
            }
            throw new Unsupported(Problem.OTHER, text());
        }
        return build();
    }

    private void selectList() throws Unsupported {
        if (is("*")) {
            pos++;
            selectStar = true;
            if (is(",")) {
                throw new Unsupported(Problem.OTHER, "*,");
            }
            return;
        }
        do {
            rawColumns.add(selectItem());
        } while (accept(","));
    }

    private RawColumn selectItem() throws Unsupported {
        Aggregate agg = Aggregate.NONE;
        RawRef ref;
        String w = word();
        if (AGGREGATES.contains(w) && peek(1).equals("(")) {
            pos += 2;
            boolean dist = acceptWord("DISTINCT");
            if (accept("*")) {
                if (!w.equals("COUNT") || dist) {
                    throw new Unsupported(Problem.EXPRESSION, w + "(*)");
                }
                ref = new RawRef(null, "*");
                agg = Aggregate.COUNT_ROWS;
            } else {
                ref = aggregateColumn();
                agg = dist ? (w.equals("COUNT") ? Aggregate.COUNT_DISTINCT : null) : Aggregate.valueOf(w);
            }
            expect(")");
            if (agg == null) {
                throw new Unsupported(Problem.EXPRESSION, w + "(DISTINCT …)");
            }
        } else {
            ref = ref();
        }
        String label = "";
        String labelName = "";
        if (acceptWord("AS") || isName() && !CLAUSE_END.contains(word()) && !word().equals("FROM")) {
            // Il titolo resta come scritto. ORDER BY cerca invece il nome che legge il server.
            Token token = current();
            labelName = name();
            label = token.type() == TokenType.QUOTED_IDENTIFIER ? labelName : token.text();
        }
        if (!is(",") && !word().equals("FROM")) {
            throw new Unsupported(Problem.EXPRESSION, text());
        }
        return new RawColumn(ref, agg, label, labelName);
    }

    private void table() throws Unsupported {
        List<String> parts = new ArrayList<>();
        parts.add(name());
        while (is(".")) {
            pos++;
            parts.add(name());
        }
        if (is("(")) {
            throw new Unsupported(Problem.SUBQUERY, parts.getLast());
        }
        if (parts.size() > 2) {
            throw new Unsupported(Problem.OTHER, String.join(".", parts));
        }
        String alias = null;
        if (acceptWord("AS")) {
            alias = name();
        } else if (isName() && !AFTER_TABLE.contains(word())) {
            alias = name();
        }
        String name = parts.getLast();
        String schema = parts.size() == 2 ? parts.getFirst() : null;
        String a = alias == null ? name : alias;
        for (Table t : tables) {
            if (t.alias().equalsIgnoreCase(a)) {
                throw new Unsupported(Problem.OTHER, a);
            }
        }
        tables.add(new Table(a, schema, name, List.of()));
    }

    private void joins() throws Unsupported {
        while (pos < tokens.size()) {
            String w = word();
            JoinType type;
            boolean cross = false;
            switch (w) {
                case "JOIN" -> type = JoinType.INNER;
                case "INNER" -> {
                    pos++;
                    type = JoinType.INNER;
                }
                case "LEFT", "RIGHT", "FULL" -> {
                    pos++;
                    acceptWord("OUTER");
                    type = JoinType.valueOf(w);
                }
                case "CROSS" -> {
                    pos++;
                    type = JoinType.INNER;
                    cross = true;
                }
                case "NATURAL" -> throw new Unsupported(Problem.JOIN_CONDITION, "NATURAL");
                default -> {
                    if (is(",")) {
                        throw new Unsupported(Problem.JOIN_CONDITION, ",");
                    }
                    return;
                }
            }
            expectWord("JOIN");
            table();
            String right = tables.getLast().alias();
            if (cross) {
                crossed.add(tables.size() - 1);
                continue;
            }
            if (word().equals("USING")) {
                throw new Unsupported(Problem.JOIN_CONDITION, "USING");
            }
            expectWord("ON");
            do {
                RawRef a = ref();
                if (!is("=")) {
                    throw new Unsupported(Problem.JOIN_CONDITION, text());
                }
                pos++;
                RawRef b = ref();
                String qa = resolve(a, tables);
                String qb = resolve(b, tables);
                // I lati restano come sono scritti: in SQLite la collazione del confronto è quella della colonna
                // a sinistra. Con la tabella nuova a sinistra il join si legge dall'altra parte.
                if (qa.equals(right) && !qb.equals(right)) {
                    joins.add(new Join(type.flipped(), qa, a.column(), qb, b.column()));
                } else if (qb.equals(right) && !qa.equals(right)) {
                    joins.add(new Join(type, qa, a.column(), qb, b.column()));
                } else {
                    throw new Unsupported(Problem.JOIN_CONDITION, a.column() + " = " + b.column());
                }
            } while (acceptWord("AND"));
            if (word().equals("OR")) {
                throw new Unsupported(Problem.COMPLEX_CONDITION, "OR");
            }
        }
    }

    /** Le condizioni di una clausola, con {@code AND}, {@code OR} e parentesi. */
    private void conditions(boolean having) throws Unsupported {
        int depth = 0;
        boolean or = false;
        boolean more = true;
        while (more) {
            int open = 0;
            int not = -1;
            while (true) {
                if (accept("(")) {
                    open++;
                } else if (not < 0 && word().equals("NOT") && !peek(1).equalsIgnoreCase("EXISTS")) {
                    pos++;
                    not = open;
                } else {
                    break;
                }
            }
            depth += open;
            Aggregate aggregate = Aggregate.NONE;
            RawRef ref;
            String w = word();
            if (having) {
                if (!AGGREGATES.contains(w) || !peek(1).equals("(")) {
                    throw new Unsupported(Problem.HAVING, text());
                }
                pos += 2;
                boolean dist = acceptWord("DISTINCT");
                if (accept("*")) {
                    if (!w.equals("COUNT") || dist) {
                        throw new Unsupported(Problem.HAVING, w + "(*)");
                    }
                    ref = new RawRef(null, "*");
                    aggregate = Aggregate.COUNT_ROWS;
                } else {
                    ref = aggregateColumn();
                    if (dist && !w.equals("COUNT")) {
                        throw new Unsupported(Problem.HAVING, w + "(DISTINCT …)");
                    }
                    aggregate = dist ? Aggregate.COUNT_DISTINCT : Aggregate.valueOf(w);
                }
                expect(")");
            } else if (w.equals("EXISTS") || w.equals("NOT") && peek(1).equalsIgnoreCase("EXISTS")) {
                ref = new RawRef(null, "*");
                aggregate = Aggregate.COUNT_ROWS;
            } else {
                if (w.equals("NOT")) {
                    throw new Unsupported(Problem.COMPLEX_CONDITION, w);
                }
                ref = ref();
            }
            RawCondition c = aggregate == Aggregate.COUNT_ROWS && !having ? exists(ref) : condition(ref);
            int close = 0;
            while (close < depth && accept(")")) {
                close++;
            }
            depth -= close;
            rawConditions.add(new RawCondition(c.ref(), c.operator(), c.value(), c.expression(), aggregate, or, open,
                    close, not));
            or = word().equals("OR");
            more = or || word().equals("AND");
            if (more) {
                pos++;
            }
        }
        if (depth != 0) {
            throw new Unsupported(Problem.COMPLEX_CONDITION, "(");
        }
    }

    /** {@code [NOT] EXISTS (sottoquery)}: la sottoquery resta com'è scritta. */
    private RawCondition exists(RawRef ref) throws Unsupported {
        boolean not = acceptWord("NOT");
        expectWord("EXISTS");
        expect("(");
        int first = pos;
        if (!word().equals("SELECT")) {
            throw new Unsupported(Problem.COMPLEX_CONDITION, "EXISTS");
        }
        for (int depth = 0; pos < tokens.size() && (depth > 0 || !is(")")); pos++) {
            depth += is("(") ? 1 : is(")") ? -1 : 0;
        }
        Token end = tokens.get(pos - 1);
        expect(")");
        return new RawCondition(ref, not ? Operator.NOT_EXISTS : Operator.EXISTS,
                sql.substring(tokens.get(first).start(), end.end()), true);
    }

    private RawCondition condition(RawRef ref) throws Unsupported {
        String w = word();
        if (w.equals("IS")) {
            pos++;
            boolean not = acceptWord("NOT");
            expectWord("NULL");
            return new RawCondition(ref, not ? Operator.IS_NOT_NULL : Operator.IS_NULL, "", false);
        }
        boolean negatedIn = w.equals("NOT") && peek(1).equalsIgnoreCase("IN");
        if (w.equals("NOT") && !negatedIn) {
            pos++;
            expectWord("LIKE");
            return value(ref, Operator.NOT_LIKE);
        }
        if (w.equals("LIKE")) {
            pos++;
            return value(ref, Operator.LIKE);
        }
        if (w.equals("IN") || negatedIn) {
            Operator in = negatedIn ? Operator.NOT_IN : Operator.IN;
            pos += negatedIn ? 2 : 1;
            expect("(");
            int first = pos;
            if (word().equals("SELECT")) {
                // Una sottoquery resta com'è scritta.
                for (int depth = 0; pos < tokens.size() && (depth > 0 || !is(")")); pos++) {
                    depth += is("(") ? 1 : is(")") ? -1 : 0;
                }
                Token end = tokens.get(pos - 1);
                expect(")");
                return new RawCondition(ref, in, sql.substring(tokens.get(first).start(), end.end()), true);
            }
            List<String> values = new ArrayList<>();
            boolean plain = true;
            do {
                Token t = current();
                if (t == null || (t.type() != TokenType.STRING && t.type() != TokenType.NUMBER)) {
                    throw new Unsupported(Problem.EXPRESSION, text());
                }
                values.add(t.text());
                plain &= t.type() == TokenType.STRING ? plainString(t.text()) : QuerySql.isNumber(t.text());
                pos++;
            } while (accept(","));
            Token last = tokens.get(pos - 1);
            expect(")");
            // Il testo tra le parentesi è già com'è scritta una lista nel costruttore, apici compresi.
            return new RawCondition(ref, in, plain ? String.join(", ", values)
                    : sql.substring(tokens.get(first).start(), last.end()), !plain);
        }
        Token op = current();
        Optional<Operator> o = op == null || op.type() != TokenType.OPERATOR ? Optional.empty()
                : Operator.of(op.text());
        if (o.isEmpty() || o.get().unary() || o.get() == Operator.IN
                || o.get() == Operator.NOT_IN || o.get() == Operator.EXISTS || o.get() == Operator.NOT_EXISTS) {
            throw new Unsupported(Problem.EXPRESSION, text());
        }
        pos++;
        return value(ref, o.get());
    }

    /** Il valore dopo l'operatore: una stringa, un numero, o un'espressione fino alla fine della condizione. */
    private RawCondition value(RawRef ref, Operator op) throws Unsupported {
        Token t = current();
        if (t == null) {
            throw new Unsupported(Problem.OTHER, "");
        }
        boolean end = pos + 1 >= tokens.size() || CLAUSE_END.contains(word(tokens.get(pos + 1)))
                || tokens.get(pos + 1).text().equals(")");
        if (end && t.type() == TokenType.STRING) {
            pos++;
            String v = plainString(t.text()) ? unquoteString(t.text()) : "";
            // Una stringa che sembra un numero, o vuota, scritta come valore cambierebbe: si tiene com'è.
            return v.isBlank() || QuerySql.isNumber(v.strip()) ? new RawCondition(ref, op, t.text(), true)
                    : new RawCondition(ref, op, v, false);
        }
        if (end && t.type() == TokenType.NUMBER) {
            pos++;
            return new RawCondition(ref, op, t.text(), !QuerySql.isNumber(t.text()));
        }
        int start = t.start();
        int depth = 0;
        int last = pos;
        while (pos < tokens.size()) {
            Token x = tokens.get(pos);
            if (depth == 0 && x.text().equals(")")) {
                // Chiude un gruppo di condizioni, non fa parte del valore.
                break;
            }
            if (x.text().equals("(")) {
                depth++;
            } else if (x.text().equals(")")) {
                depth--;
            } else if (depth == 0 && CLAUSE_END.contains(word(x))) {
                break;
            }
            last = pos;
            pos++;
        }
        if (depth != 0) {
            throw new Unsupported(Problem.COMPLEX_CONDITION, "(");
        }
        return new RawCondition(ref, op, sql.substring(start, tokens.get(last).end()), true);
    }

    private RawOrder order() throws Unsupported {
        Aggregate agg = Aggregate.NONE;
        RawRef ref;
        String w = word();
        if (AGGREGATES.contains(w) && peek(1).equals("(")) {
            pos += 2;
            if (acceptWord("DISTINCT")) {
                if (!w.equals("COUNT")) {
                    throw new Unsupported(Problem.EXPRESSION, w);
                }
                agg = Aggregate.COUNT_DISTINCT;
            } else {
                agg = Aggregate.valueOf(w);
            }
            if (agg == Aggregate.COUNT && accept("*")) {
                ref = new RawRef(null, "*");
                agg = Aggregate.COUNT_ROWS;
            } else {
                ref = aggregateColumn();
            }
            expect(")");
        } else if (current() != null && current().type() == TokenType.NUMBER) {
            throw new Unsupported(Problem.EXPRESSION, current().text());
        } else {
            ref = ref();
        }
        boolean desc = false;
        if (acceptWord("DESC")) {
            desc = true;
        } else {
            acceptWord("ASC");
        }
        if (word().equals("NULLS")) {
            throw new Unsupported(Problem.OTHER, "NULLS");
        }
        return new RawOrder(ref, agg, desc);
    }

    private void limitClause() throws Unsupported {
        String w = word();
        if (w.equals("LIMIT")) {
            pos++;
            if (limit > 0) {
                throw new Unsupported(Problem.LIMIT, "LIMIT");
            }
            limit = rows("LIMIT");
            if (is(",") || word().equals("OFFSET")) {
                throw new Unsupported(Problem.LIMIT, text());
            }
        } else if (w.equals("FETCH")) {
            pos++;
            if (!acceptWord("FIRST") && !acceptWord("NEXT")) {
                throw new Unsupported(Problem.LIMIT, text());
            }
            limit = rows("FETCH FIRST");
            if (!acceptWord("ROWS") && !acceptWord("ROW")) {
                throw new Unsupported(Problem.LIMIT, text());
            }
            expectWord("ONLY");
        } else if (w.equals("OFFSET")) {
            throw new Unsupported(Problem.LIMIT, "OFFSET");
        }
    }

    // ------------------------------------------------------------------ modello

    private QueryModel build() throws Unsupported {
        if (movesCrossJoin() && (selectStar || joins.stream().anyMatch(j -> j.type() != JoinType.INNER))) {
            throw new Unsupported(Problem.CROSS_JOIN, "CROSS JOIN");
        }
        List<Column> columns = new ArrayList<>();
        for (RawColumn c : rawColumns) {
            String alias = c.aggregate() == Aggregate.COUNT_ROWS ? tables.getFirst().alias() : resolve(c.ref(), tables);
            columns.add(new Column(alias, c.ref().column(), c.aggregate(), c.label()));
        }
        List<Condition> conditions = new ArrayList<>();
        for (RawCondition c : rawConditions) {
            String alias = c.aggregate() == Aggregate.COUNT_ROWS ? tables.getFirst().alias()
                    : resolve(c.ref(), tables);
            conditions.add(new Condition(alias, c.ref().column(), c.operator(), c.value(), c.expression(),
                    c.aggregate(), c.or(), c.open(), c.close(), c.not()));
        }
        boolean aggregated = columns.stream().anyMatch(c -> c.aggregate() != Aggregate.NONE)
                || conditions.stream().anyMatch(c -> c.aggregate() != Aggregate.NONE);
        Set<String> plain = new LinkedHashSet<>();
        columns.stream().filter(c -> c.aggregate() == Aggregate.NONE)
                .forEach(c -> plain.add(key(c.alias(), c.column())));
        Set<String> grouped = new HashSet<>();
        for (RawRef r : groupBy) {
            grouped.add(key(resolve(r, tables), r.column()));
        }
        if (aggregated ? !grouped.equals(plain) : !groupBy.isEmpty()) {
            throw new Unsupported(Problem.GROUP_BY, "GROUP BY");
        }
        List<Order> order = new ArrayList<>();
        for (RawOrder o : rawOrder) {
            Column labelled = labelledColumn(o, columns);
            if (labelled != null) {
                order.add(new QueryModel.Order(labelled.alias(), labelled.column(), labelled.aggregate(),
                        o.descending()));
            } else {
                String alias = o.aggregate() == Aggregate.COUNT_ROWS ? tables.getFirst().alias()
                        : resolve(o.ref(), tables);
                order.add(new QueryModel.Order(alias, o.ref().column(), o.aggregate(), o.descending()));
            }
        }
        if (selectStar) {
            columns.clear();
        }
        return new QueryModel(tables, joins, columns, conditions, order, distinct, limit);
    }

    private Column labelledColumn(RawOrder order, List<Column> columns) {
        if (order.ref().qualifier() != null || order.aggregate() != Aggregate.NONE) {
            return null;
        }
        String name = order.ref().column();
        boolean exact = switch (flavor.name()) {
            case "postgresql", "oracle", "snowflake" -> true;
            default -> false;
        };
        for (int i = 0; i < columns.size(); i++) {
            String label = rawColumns.get(i).labelName();
            if (!label.isEmpty() && (exact ? name.equals(label) : name.equalsIgnoreCase(label))) {
                return columns.get(i);
            }
        }
        return null;
    }

    /**
     * Vero se {@link QuerySql} scriverebbe un {@code CROSS JOIN} più avanti di dov'è. Il disegno non ne tiene
     * la posizione, e {@link QuerySql} scrive prima le tabelle collegate a quelle già scritte. Con soli join
     * interni le righe restano le stesse; con uno esterno no, e con {@code *} cambia l'ordine delle colonne.
     */
    private boolean movesCrossJoin() {
        return crossed.stream().anyMatch(at -> {
            Set<String> before = new HashSet<>();
            tables.subList(0, at).forEach(t -> before.add(t.alias()));
            Set<String> after = new HashSet<>();
            tables.subList(at + 1, tables.size()).forEach(t -> after.add(t.alias()));
            return joins.stream().anyMatch(j -> before.contains(j.leftAlias()) && after.contains(j.rightAlias())
                    || before.contains(j.rightAlias()) && after.contains(j.leftAlias()));
        });
    }

    private static String key(String alias, String column) {
        return alias.toLowerCase(Locale.ROOT) + "." + column.toLowerCase(Locale.ROOT);
    }

    /** L'alias della tabella di una colonna. */
    private static String resolve(RawRef ref, List<Table> tables) throws Unsupported {
        if (ref.qualifier() == null) {
            if (tables.size() == 1) {
                return tables.getFirst().alias();
            }
            throw new Unsupported(Problem.AMBIGUOUS_COLUMN, ref.column());
        }
        for (Table t : tables) {
            if (t.alias().equalsIgnoreCase(ref.qualifier())) {
                return t.alias();
            }
        }
        throw new Unsupported(Problem.UNKNOWN_TABLE, ref.qualifier());
    }

    // ------------------------------------------------------------------ token

    private RawRef aggregateColumn() throws Unsupported {
        RawRef ref = ref();
        if (tokens.get(pos - 1).text().equals("*")) {
            // Il modello ha una rappresentazione solo per l'asterisco senza qualificatore.
            throw new Unsupported(Problem.EXPRESSION, ref.qualifier() + ".*");
        }
        return ref;
    }

    /** Una colonna, eventualmente con la tabella davanti. */
    private RawRef ref() throws Unsupported {
        String first = name();
        if (is(".")) {
            pos++;
            if (is("*")) {
                throw new Unsupported(Problem.OTHER, first + ".*");
            }
            String second = name();
            if (is(".")) {
                throw new Unsupported(Problem.OTHER, first + "." + second);
            }
            if (is("(")) {
                throw new Unsupported(Problem.EXPRESSION, second + "(");
            }
            return new RawRef(first, second);
        }
        if (is("(")) {
            throw new Unsupported(Problem.EXPRESSION, first + "(");
        }
        return new RawRef(null, first);
    }

    private String name() throws Unsupported {
        Token t = current();
        if (t == null || !isName()) {
            throw new Unsupported(t == null ? Problem.OTHER : Problem.EXPRESSION, t == null ? "" : t.text());
        }
        pos++;
        return t.type() == TokenType.QUOTED_IDENTIFIER ? unquoteIdentifier(t.text()) : fold(t.text());
    }

    /** Il nome che il server cerca quando è scritto senza virgolette; com'è dove il dialetto non lo dice. */
    private String fold(String name) {
        return switch (flavor.name()) {
            case "postgresql" -> name.toLowerCase(Locale.ROOT);
            case "oracle", "snowflake" -> name.toUpperCase(Locale.ROOT);
            default -> name;
        };
    }

    private boolean isName() {
        Token t = current();
        if (t == null) {
            return false;
        }
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER
                || t.type() == TokenType.KEYWORD && !deer.client.sql.SqlKeywords.isKeyword(t.text());
    }

    /** Il numero di righe di un limite. Zero nel modello vuol dire «nessun limite»: non si può disegnare. */
    private int rows(String clause) throws Unsupported {
        int rows = number();
        if (rows == 0) {
            throw new Unsupported(Problem.LIMIT, clause + " 0");
        }
        return rows;
    }

    private int number() throws Unsupported {
        Token t = current();
        if (t == null || t.type() != TokenType.NUMBER) {
            throw new Unsupported(Problem.LIMIT, t == null ? "" : t.text());
        }
        pos++;
        try {
            return Integer.parseInt(t.text());
        } catch (NumberFormatException e) {
            throw new Unsupported(Problem.LIMIT, t.text());
        }
    }

    private Token current() {
        return pos < tokens.size() ? tokens.get(pos) : null;
    }

    private String text() {
        Token t = current();
        return t == null ? "" : t.text();
    }

    private String word() {
        Token t = current();
        return t == null ? "" : word(t);
    }

    private static String word(Token t) {
        return t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER ? t.text().toUpperCase(Locale.ROOT)
                : "";
    }

    private String peek(int ahead) {
        return pos + ahead < tokens.size() ? tokens.get(pos + ahead).text() : "";
    }

    private boolean is(String symbol) {
        Token t = current();
        return t != null && t.type() == TokenType.OPERATOR && t.text().equals(symbol);
    }

    private boolean accept(String symbol) {
        if (is(symbol)) {
            pos++;
            return true;
        }
        return false;
    }

    private boolean acceptWord(String w) {
        if (word().equals(w)) {
            pos++;
            return true;
        }
        return false;
    }

    private void expect(String symbol) throws Unsupported {
        if (!accept(symbol)) {
            throw new Unsupported(Problem.OTHER, text());
        }
    }

    private void expectWord(String w) throws Unsupported {
        if (!acceptWord(w)) {
            throw new Unsupported(Problem.OTHER, text());
        }
    }

    /** Vero per una stringa tra apici senza prefisso né barre inverse, che in ogni dialetto vale il suo testo. */
    private static boolean plainString(String text) {
        return text.startsWith("'") && text.indexOf('\\') < 0;
    }

    static String unquoteString(String text) {
        if (text.length() >= 2 && text.startsWith("'") && text.endsWith("'")) {
            return text.substring(1, text.length() - 1).replace("''", "'");
        }
        return text;
    }

    static String unquoteIdentifier(String text) {
        if (text.length() >= 2) {
            char open = text.charAt(0);
            char close = text.charAt(text.length() - 1);
            if (open == '"' && close == '"' || open == '`' && close == '`') {
                String q = String.valueOf(open);
                return text.substring(1, text.length() - 1).replace(q + q, q);
            }
            if (open == '[' && close == ']') {
                return text.substring(1, text.length() - 1);
            }
        }
        return text;
    }

    private record RawRef(String qualifier, String column) {}

    private record RawColumn(RawRef ref, Aggregate aggregate, String label, String labelName) {}

    private record RawCondition(RawRef ref, Operator operator, String value, boolean expression, Aggregate aggregate,
            boolean or, int open, int close, int not) {
        RawCondition(RawRef ref, Operator operator, String value, boolean expression) {
            this(ref, operator, value, expression, Aggregate.NONE, false, 0, 0, -1);
        }
    }

    private record RawOrder(RawRef ref, Aggregate aggregate, boolean descending) {}
}
