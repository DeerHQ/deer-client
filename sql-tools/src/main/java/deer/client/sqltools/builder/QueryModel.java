package deer.client.sqltools.builder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Una query come la disegna il costruttore visuale: tabelle con un alias,
 * join tra colonne, colonne scelte (anche con una funzione di aggregazione),
 * condizioni di {@code WHERE} e {@code HAVING} (con {@code AND}, {@code OR} e parentesi), ordinamento e limite.
 * Il {@code GROUP BY} non si scrive: quando una colonna ha un'aggregazione,
 * si raggruppa per tutte le altre colonne scelte. Il modello non cambia: ogni
 * modifica ne crea uno nuovo.
 *
 * @param tables le tabelle, nell'ordine in cui sono state messe nel disegno
 * @param joins i collegamenti tra colonne
 * @param columns le colonne scelte, in ordine; vuote per {@code SELECT *}
 * @param conditions le condizioni del {@code WHERE}
 * @param orderBy l'ordinamento
 * @param distinct vero per {@code SELECT DISTINCT}
 * @param limit righe massime, zero o meno per nessun limite
 */
public record QueryModel(List<Table> tables, List<Join> joins, List<Column> columns, List<Condition> conditions,
        List<Order> orderBy, boolean distinct, int limit) {

    /** Copia le liste. */
    public QueryModel {
        tables = List.copyOf(tables);
        joins = List.copyOf(joins);
        columns = List.copyOf(columns);
        conditions = List.copyOf(conditions);
        orderBy = List.copyOf(orderBy);
    }

    /** Il modello vuoto. */
    public static QueryModel empty() {
        return new QueryModel(List.of(), List.of(), List.of(), List.of(), List.of(), false, 0);
    }

    /**
     * Una tabella del disegno.
     *
     * @param alias l'alias, unico nel modello
     * @param schema lo schema, o {@code null}
     * @param name il nome della tabella
     * @param columnNames le colonne note, dal catalogo; vuote se non si conoscono ancora
     */
    public record Table(String alias, String schema, String name, List<String> columnNames) {
        /** Controlla alias e nome, copia le colonne. */
        public Table {
            Objects.requireNonNull(alias, "alias");
            Objects.requireNonNull(name, "name");
            columnNames = columnNames == null ? List.of() : List.copyOf(columnNames);
        }

        /** La stessa tabella con le colonne lette dal catalogo. */
        public Table withColumns(List<String> names) {
            return new Table(alias, schema, name, names);
        }
    }

    /** Il tipo di un join. */
    public enum JoinType {
        INNER("INNER JOIN"), LEFT("LEFT JOIN"), RIGHT("RIGHT JOIN"), FULL("FULL OUTER JOIN");

        private final String sql;

        JoinType(String sql) {
            this.sql = sql;
        }

        /** Le parole SQL del join. */
        public String sql() {
            return sql;
        }

        /** Il join visto dall'altra parte: sinistro e destro si scambiano. */
        public JoinType flipped() {
            return switch (this) {
                case LEFT -> RIGHT;
                case RIGHT -> LEFT;
                default -> this;
            };
        }
    }

    /**
     * Un collegamento tra una colonna di una tabella e una dell'altra. Più
     * collegamenti tra le stesse due tabelle si uniscono con {@code AND}
     * nella stessa condizione {@code ON}, con il tipo del primo.
     *
     * @param type il tipo, letto da sinistra a destra
     * @param leftAlias la tabella di sinistra
     * @param leftColumn la colonna di sinistra
     * @param rightAlias la tabella di destra
     * @param rightColumn la colonna di destra
     */
    public record Join(JoinType type, String leftAlias, String leftColumn, String rightAlias, String rightColumn) {
        /** Controlla i campi. */
        public Join {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(leftAlias, "leftAlias");
            Objects.requireNonNull(leftColumn, "leftColumn");
            Objects.requireNonNull(rightAlias, "rightAlias");
            Objects.requireNonNull(rightColumn, "rightColumn");
        }

        /** Vero se il collegamento tocca la tabella con questo alias. */
        public boolean touches(String alias) {
            return leftAlias.equals(alias) || rightAlias.equals(alias);
        }

        /** Lo stesso collegamento con un altro tipo. */
        public Join withType(JoinType newType) {
            return new Join(newType, leftAlias, leftColumn, rightAlias, rightColumn);
        }
    }

    /** Una tabella aggiunta al FROM e le uguaglianze della sua clausola ON. */
    record JoinStep(Table table, List<Join> on) {
        /** Scambia sinistra e destra se la linea è orientata al contrario del JOIN nell'SQL. */
        JoinType orient(Join line, JoinType type) {
            return line.rightAlias().equals(table.alias()) ? type : type.flipped();
        }
    }

    /** Una funzione di aggregazione. */
    public enum Aggregate {
        NONE, COUNT, COUNT_DISTINCT, SUM, AVG, MIN, MAX, COUNT_ROWS;

        /** L'espressione con la funzione applicata a {@code expression}. */
        public String apply(String expression) {
            return switch (this) {
                case NONE -> expression;
                case COUNT_DISTINCT -> "COUNT(DISTINCT " + expression + ")";
                case COUNT_ROWS -> "COUNT(*)";
                default -> name() + "(" + expression + ")";
            };
        }
    }

    /**
     * Una colonna scelta.
     *
     * @param alias la tabella
     * @param column il nome della colonna, o il segnaposto {@code *} per {@link Aggregate#COUNT_ROWS}
     * @param aggregate la funzione, {@link Aggregate#NONE} per nessuna
     * @param label l'etichetta nel risultato ({@code AS}), vuota se non c'è
     */
    public record Column(String alias, String column, Aggregate aggregate, String label) {
        /** Normalizza i campi. */
        public Column {
            Objects.requireNonNull(alias, "alias");
            Objects.requireNonNull(column, "column");
            aggregate = aggregate == null ? Aggregate.NONE : aggregate;
            label = label == null ? "" : label.strip();
        }

        /** Una colonna senza funzione né etichetta. */
        public static Column of(String alias, String column) {
            return new Column(alias, column, Aggregate.NONE, "");
        }
    }

    /** Un operatore di confronto del {@code WHERE}. */
    public enum Operator {
        EQ("="), NE("<>"), LT("<"), LE("<="), GT(">"), GE(">="), LIKE("LIKE"), NOT_LIKE("NOT LIKE"), IN("IN"),
        NOT_IN("NOT IN"), EXISTS("EXISTS"), NOT_EXISTS("NOT EXISTS"),
        IS_NULL("IS NULL"), IS_NOT_NULL("IS NOT NULL");

        private final String sql;

        Operator(String sql) {
            this.sql = sql;
        }

        /** Come si scrive. */
        public String sql() {
            return sql;
        }

        /** Vero se l'operatore non vuole un valore. */
        public boolean unary() {
            return this == IS_NULL || this == IS_NOT_NULL;
        }

        /** L'operatore scritto così, se c'è. */
        public static Optional<Operator> of(String sql) {
            String s = sql.strip().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
            if (s.equals("!=")) {
                return Optional.of(NE);
            }
            for (Operator o : values()) {
                if (o.sql.equals(s)) {
                    return Optional.of(o);
                }
            }
            return Optional.empty();
        }
    }

    /**
     * Una condizione: colonna, operatore e valore. Le condizioni si leggono in
     * fila, legate da {@code AND} o {@code OR}, con le parentesi aperte prima e
     * chiuse dopo ciascuna: così si scrive qualunque annidamento.
     *
     * @param alias la tabella
     * @param column la colonna, o {@code *} per {@link Aggregate#COUNT_ROWS}
     * @param operator l'operatore
     * @param value il valore come l'ha scritto l'utente; per {@code IN} i valori separati da virgole
     * @param expression vero se il valore è un'espressione SQL (anche una sottoquery) da scrivere così com'è;
     *     falso per un valore, che per una colonna di testo si scrive sempre come stringa, altrimenti
     *     come numero se lo è
     * @param aggregate la funzione: diversa da {@link Aggregate#NONE} la condizione va nell'{@code HAVING}
     * @param or vero se si lega alla precedente con {@code OR}
     * @param open parentesi aperte prima
     * @param close parentesi chiuse dopo
     * @param not dove sta un {@code NOT}: dopo quante delle parentesi aperte prima; negativo se non c'è
     */
    public record Condition(String alias, String column, Operator operator, String value, boolean expression,
            Aggregate aggregate, boolean or, int open, int close, int not) {
        /** Senza {@code NOT}. */
        public Condition(String alias, String column, Operator operator, String value, boolean expression,
                Aggregate aggregate, boolean or, int open, int close) {
            this(alias, column, operator, value, expression, aggregate, or, open, close, -1);
        }

        /** Normalizza i campi. */
        public Condition {
            Objects.requireNonNull(alias, "alias");
            Objects.requireNonNull(column, "column");
            Objects.requireNonNull(operator, "operator");
            value = value == null ? "" : value;
            aggregate = aggregate == null ? Aggregate.NONE : aggregate;
        }

        /** Una condizione semplice del {@code WHERE}, unita con {@code AND}. */
        public Condition(String alias, String column, Operator operator, String value, boolean expression) {
            this(alias, column, operator, value, expression, Aggregate.NONE, false, 0, 0);
        }

        /** La stessa condizione con un altro valore. */
        public Condition withValue(String newValue, boolean isExpression) {
            return new Condition(alias, column, operator, newValue, isExpression, aggregate, or, open, close, not);
        }

        /** La stessa condizione con altre parentesi. */
        public Condition withParentheses(int opened, int closed) {
            return new Condition(alias, column, operator, value, expression, aggregate, or, opened, closed, not);
        }

        /** La stessa condizione con il {@code NOT} altrove, o senza. */
        public Condition withNot(int position) {
            return new Condition(alias, column, operator, value, expression, aggregate, or, open, close, position);
        }
    }

    /** Le condizioni senza quelle da togliere: le loro parentesi passano alle vicine, i gruppi restano. */
    public static List<Condition> without(List<Condition> conditions, Predicate<Condition> drop) {
        List<Condition> out = new ArrayList<>();
        int carried = 0;
        int carriedNot = -1;
        for (Condition c : conditions) {
            boolean having = c.aggregate() != Aggregate.NONE;
            if (!drop.test(c)) {
                int not = carriedNot >= 0 ? carriedNot : c.not() < 0 ? -1 : c.not() + carried;
                out.add(c.withParentheses(c.open() + carried, c.close()).withNot(not));
                carried = 0;
                carriedNot = -1;
                continue;
            }
            int net = c.open() - c.close();
            if (net > 0) {
                // Il NOT di un gruppo che continua passa con le sue parentesi.
                if (c.not() >= 0 && c.not() < net && carriedNot < 0) {
                    carriedNot = carried + c.not();
                }
                carried += net;
            } else if (net < 0) {
                int closed = -net;
                int unused = Math.min(closed, carried);
                carried -= unused;
                closed -= unused;
                for (int i = out.size() - 1; i >= 0 && closed > 0; i--) {
                    if ((out.get(i).aggregate() != Aggregate.NONE) == having) {
                        Condition last = out.get(i);
                        out.set(i, last.withParentheses(last.open(), last.close() + closed));
                        closed = 0;
                    }
                }
            }
        }
        return out;
    }

    /**
     * Un criterio di ordinamento.
     *
     * @param alias la tabella
     * @param column il nome della colonna, o il segnaposto {@code *} per {@link Aggregate#COUNT_ROWS}
     * @param aggregate la funzione applicata, {@link Aggregate#NONE} per nessuna
     * @param descending vero per {@code DESC}
     */
    public record Order(String alias, String column, Aggregate aggregate, boolean descending) {
        /** Normalizza i campi. */
        public Order {
            Objects.requireNonNull(alias, "alias");
            Objects.requireNonNull(column, "column");
            aggregate = aggregate == null ? Aggregate.NONE : aggregate;
        }
    }

    /** La tabella con questo alias, se c'è. */
    public Optional<Table> table(String alias) {
        return tables.stream().filter(t -> t.alias().equals(alias)).findFirst();
    }

    /** Vero se almeno una colonna scelta ha una funzione di aggregazione. */
    public boolean aggregated() {
        return columns.stream().anyMatch(c -> c.aggregate() != Aggregate.NONE)
                || conditions.stream().anyMatch(c -> c.aggregate() != Aggregate.NONE);
    }

    /**
     * Un alias libero per una tabella: le iniziali delle parole del nome, in
     * minuscolo, con un numero se servono più alias uguali.
     */
    public String freeAlias(String tableName) {
        StringBuilder base = new StringBuilder();
        for (String part : tableName.split("[^A-Za-z0-9]+")) {
            if (!part.isEmpty() && Character.isLetter(part.charAt(0))) {
                base.append(Character.toLowerCase(part.charAt(0)));
            }
        }
        String b = base.isEmpty() ? "t" : base.toString();
        String candidate = b;
        int n = 1;
        while (table(candidate).isPresent() || deer.client.sql.SqlKeywords.isReservedAlias(candidate)) {
            n++;
            candidate = b + n;
        }
        return candidate;
    }

    /** Il modello con una tabella in più. */
    public QueryModel withTable(Table table) {
        List<Table> list = new ArrayList<>(tables);
        list.add(table);
        return new QueryModel(list, joins, columns, conditions, orderBy, distinct, limit);
    }

    /** Il modello con la tabella aggiornata (stesso alias). */
    public QueryModel replaceTable(Table table) {
        return new QueryModel(tables.stream().map(t -> t.alias().equals(table.alias()) ? table : t).toList(), joins,
                columns, conditions, orderBy, distinct, limit);
    }

    /** Il modello senza la tabella, i suoi collegamenti, le sue colonne, condizioni e ordinamenti. */
    public QueryModel withoutTable(String alias) {
        return new QueryModel(tables.stream().filter(t -> !t.alias().equals(alias)).toList(),
                joins.stream().filter(j -> !j.touches(alias)).toList(),
                columns.stream().filter(c -> !c.alias().equals(alias)).toList(),
                without(conditions, c -> c.alias().equals(alias)),
                orderBy.stream().filter(o -> !o.alias().equals(alias)).toList(), distinct, limit);
    }

    /** Il modello con altri collegamenti. */
    public QueryModel withJoins(List<Join> newJoins) {
        return new QueryModel(tables, newJoins, columns, conditions, orderBy, distinct, limit);
    }

    /** Cambia il tipo del JOIN che contiene la linea scelta, nel verso di quella linea. */
    public QueryModel withJoinType(Join selected, JoinType type) {
        for (JoinStep step : joinSteps()) {
            if (step.on().contains(selected)) {
                JoinType sqlType = step.orient(selected, type);
                return withJoins(joins.stream().map(j -> step.on().contains(j)
                        ? j.withType(step.orient(j, sqlType)) : j).toList());
            }
        }
        return this;
    }

    /** Ordina le tabelle dopo la prima e raccoglie i collegamenti che entrano in ciascun JOIN. */
    List<JoinStep> joinSteps() {
        if (tables.isEmpty()) {
            return List.of();
        }
        Set<String> placed = new HashSet<>();
        placed.add(tables.getFirst().alias());
        List<Join> pending = new ArrayList<>(joins);
        List<Table> waiting = new ArrayList<>(tables.subList(1, tables.size()));
        List<JoinStep> steps = new ArrayList<>();
        while (!waiting.isEmpty()) {
            // Prima la prossima tabella collegata a quelle già scritte.
            Table next = waiting.stream().filter(t -> pending.stream().anyMatch(j -> links(j, t.alias(), placed)))
                    .findFirst().orElseGet(waiting::getFirst);
            List<Join> on = pending.stream().filter(j -> links(j, next.alias(), placed)).toList();
            steps.add(new JoinStep(next, on));
            pending.removeAll(on);
            placed.add(next.alias());
            waiting.remove(next);
        }
        return steps;
    }

    private static boolean links(Join j, String alias, Set<String> placed) {
        return j.leftAlias().equals(alias) && placed.contains(j.rightAlias())
                || j.rightAlias().equals(alias) && placed.contains(j.leftAlias());
    }

    /** Il modello con altre colonne scelte. */
    public QueryModel withColumns(List<Column> newColumns) {
        return new QueryModel(tables, joins, newColumns, conditions, orderBy, distinct, limit);
    }

    /** Il modello con altre condizioni. */
    public QueryModel withConditions(List<Condition> newConditions) {
        return new QueryModel(tables, joins, columns, newConditions, orderBy, distinct, limit);
    }

    /** Il modello con un altro ordinamento. */
    public QueryModel withOrderBy(List<Order> newOrder) {
        return new QueryModel(tables, joins, columns, conditions, newOrder, distinct, limit);
    }

    /** Il modello con o senza {@code DISTINCT}. */
    public QueryModel withDistinct(boolean on) {
        return new QueryModel(tables, joins, columns, conditions, orderBy, on, limit);
    }

    /** Il modello con un altro limite. */
    public QueryModel withLimit(int rows) {
        return new QueryModel(tables, joins, columns, conditions, orderBy, distinct, rows);
    }
}
