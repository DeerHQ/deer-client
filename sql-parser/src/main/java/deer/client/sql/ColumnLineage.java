package deer.client.sql;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;

/**
 * Il lineage delle colonne di uno script: quali colonne alimentano quali.
 *
 * <p>Si legge l'albero della grammatica ANTLR4 del dialetto (ADR 0005) e per
 * ogni istruzione che scrive qualcosa si segue ogni colonna scritta fino alle
 * colonne delle tabelle da cui viene, attraverso alias, sottoquery, CTE,
 * operazioni insiemistiche e {@code *}:
 *
 * <ul>
 *   <li>{@code CREATE VIEW} e {@code CREATE TABLE ... AS}: le colonne della vista o della tabella;
 *   <li>{@code INSERT ... SELECT}, {@code UPDATE ... SET}, {@code MERGE}: le colonne della tabella scritta;
 *   <li>una query da sola: le colonne lette dal contenitore, cioè lo script o la procedura.
 * </ul>
 *
 * <p>Le colonne di {@code WHERE}, {@code JOIN}, {@code GROUP BY},
 * {@code HAVING} e, quando c'è un limite, {@code ORDER BY} non danno un
 * valore ma decidono le righe: sono archi {@link Use#FILTER} verso l'oggetto
 * intero. Nei blocchi procedurali si
 * seguono anche le variabili riempite con {@code SELECT ... INTO}, con
 * un'assegnazione o con un cursore; l'SQL dinamico non si legge.
 *
 * <p>Un dialetto senza grammatica si legge con quella più vicina: il
 * risultato è il meglio che si capisce, e gli errori di sintassi dicono dove
 * la lettura si è persa.
 */
public final class ColumnLineage {
    /** Il nome della colonna che sta per «tutte le colonne», quando l'elenco non si conosce. */
    public static final String ALL = "*";

    private ColumnLineage() {}

    /**
     * Una colonna di un oggetto, o l'oggetto intero.
     *
     * @param schema lo schema come è scritto, o {@code null}
     * @param object la tabella, la vista o il contenitore; vuoto per il risultato di una query senza contenitore
     * @param column la colonna; vuota per l'oggetto intero
     */
    public record Column(String schema, String object, String column) {
        /** Normalizza i testi mancanti. */
        public Column {
            object = object == null ? "" : object;
            column = column == null ? "" : column;
        }

        /**
         * Vero se indica l'oggetto intero e non una sua colonna.
         *
         * @return vero senza colonna
         */
        public boolean wholeObject() {
            return column.isEmpty();
        }

        /** Le maiuscole della colonna contano: in una tabella possono esserci {@code prezzo} e {@code "Prezzo"}. */
        String key() {
            return (schema == null ? "" : schema.toLowerCase(Locale.ROOT)) + "\u0000" + object.toLowerCase(Locale.ROOT)
                    + "\u0000" + column;
        }
    }

    /** Come una colonna entra in un'altra. */
    public enum Use {
        /** Il valore viene da lì, da solo o dentro un'espressione. */
        VALUE,
        /** Decide quali righe ci sono: condizioni, join, raggruppamenti. */
        FILTER
    }

    /**
     * Un arco del lineage.
     *
     * @param from la colonna d'origine
     * @param to la colonna alimentata, o l'oggetto intero
     * @param use come
     * @param line la riga dello script (da 1) dell'istruzione che lo dice
     */
    public record Edge(Column from, Column to, Use use, int line) {}

    /**
     * Chi contiene lo script, quando non lo dice il testo.
     *
     * @param schema lo schema, o {@code null}
     * @param name il nome della vista, della procedura o del file
     * @param relation vero per una vista di cui si ha solo la query: le colonne della query sono le sue
     */
    public record Container(String schema, String name, boolean relation) {}

    /** Le colonne degli oggetti che lo script non crea da sé. */
    @FunctionalInterface
    public interface Catalog {
        /** Un catalogo che non sa niente. */
        Catalog NONE = (schema, object) -> List.of();

        /**
         * Le colonne di una tabella o di una vista, nell'ordine.
         *
         * @param schema lo schema scritto nel testo, o {@code null}
         * @param object il nome
         * @return le colonne; vuote se l'oggetto non si conosce
         */
        List<String> columns(String schema, String object);
    }

    /**
     * Il lineage di uno script.
     *
     * @param edges gli archi, nell'ordine dello script, senza doppioni
     * @param errors gli errori di sintassi incontrati
     */
    public record Result(List<Edge> edges, List<SqlSyntaxError> errors) {
        /** Copia le liste. */
        public Result {
            edges = List.copyOf(edges);
            errors = List.copyOf(errors);
        }
    }

    /**
     * Legge il lineage di uno script.
     *
     * @param flavor il dialetto
     * @param script il testo: uno script, o il sorgente di una vista, di una procedura o di un trigger
     * @param catalog le colonne degli oggetti del database, per {@code *} e per i nomi senza qualificatore
     * @param container chi contiene lo script, o {@code null}
     * @return gli archi trovati; mai {@code null}
     */
    public static Result of(SqlFlavor flavor, String script, Catalog catalog, Container container) {
        if (script == null || script.isBlank()) {
            return new Result(List.of(), List.of());
        }
        Reader reader = new Reader(analyzer(flavor), flavor, script, catalog == null ? Catalog.NONE : catalog, container);
        return reader.read();
    }

    /** L'analizzatore con la grammatica del dialetto, o di quello più vicino. */
    private static AntlrSqlAnalyzer analyzer(SqlFlavor flavor) {
        if (SqlAnalyzer.forFlavor(flavor) instanceof AntlrSqlAnalyzer a) {
            return a;
        }
        SqlFlavor near = flavor.backtickIdentifiers() ? SqlFlavor.SQLITE : flavor.slashTerminator() ? SqlFlavor.ORACLE
                : SqlFlavor.POSTGRESQL;
        return (AntlrSqlAnalyzer) SqlAnalyzer.forFlavor(near);
    }

    // --- Modello interno ----------------------------------------------------------------------

    /** Una colonna restituita da una query, con le colonne da cui viene. */
    private static final class Out {
        final String name;
        final Set<Column> values = new LinkedHashSet<>();
        /** Vero se un join con {@code USING} o {@code NATURAL} ne ha fatta una sola da due. */
        boolean merged;

        Out(String name) {
            this.name = name;
        }
    }

    /** Ciò che una query restituisce. */
    private static final class Relation {
        final List<Out> columns = new ArrayList<>();
        final Set<Column> filters = new LinkedHashSet<>();
        /** Le tabelle prese con {@code *} di cui non si conoscono le colonne. */
        final List<Source> open = new ArrayList<>();
        /** Per una SELECT, le sorgenti che vede anche il suo {@code ORDER BY}. */
        List<Source> sources = List.of();
        /** Vero se di ogni gruppo di righe resta la prima, come con {@code DISTINCT ON}. */
        boolean firstOfGroup;

        Out column(String... spellings) {
            for (String name : spellings) {
                for (Out o : columns) {
                    if (name.equals(o.name)) {
                        return o;
                    }
                }
            }
            for (Out o : columns) {
                if (o.name != null && o.name.equalsIgnoreCase(spellings[0])) {
                    return o;
                }
            }
            return null;
        }

        Set<Column> allValues() {
            Set<Column> all = new LinkedHashSet<>();
            columns.forEach(o -> all.addAll(o.values));
            return all;
        }
    }

    /** Una sorgente nel FROM: una tabella del catalogo o il risultato di una query. */
    private static final class Source {
        final String schema;
        final String name;
        final String alias;
        final Relation relation;
        final List<String> known;

        Source(String schema, String name, String alias, Relation relation, List<String> known) {
            this.schema = schema;
            this.name = name;
            this.alias = alias;
            this.relation = relation;
            this.known = known;
        }

        boolean matches(String schemaPart, String qualifier) {
            if (alias != null) {
                return alias.equalsIgnoreCase(qualifier);
            }
            return name.equalsIgnoreCase(qualifier) && (schemaPart == null || schema == null
                    || schema.equalsIgnoreCase(schemaPart));
        }
    }

    /** Il risultato della ricerca di una colonna in una sorgente. */
    private record Hit(Set<Column> columns, boolean sure) {}

    private static final class Reader {
        private final AntlrSqlAnalyzer a;
        private final GrammarFacts grammar;
        private final SqlFlavor flavor;
        private final String script;
        private final Catalog catalog;
        private final Container container;
        private final Map<String, List<String>> created = new HashMap<>();
        private final Map<String, Edge> edges = new LinkedHashMap<>();
        /** Le sorgenti nate da ogni nodo del FROM, per rileggere i join dopo averle trovate. */
        private final Map<ParserRuleContext, Source> placed = new IdentityHashMap<>();
        private final boolean mergedStaysInPlace;
        /** Come si è scritta la prima volta ogni colonna di una tabella di cui non si conoscono le colonne. */
        private final Map<String, String> spelled = new HashMap<>();
        private final List<SqlSyntaxError> errors = new ArrayList<>();
        private Set<String> locals = Set.of();
        private Map<String, Set<Column>> variables = new HashMap<>();
        /** Ciò che ogni variabile può aver preso nel ciclo o nel blocco che si sta leggendo, o {@code null} fuori. */
        private Map<String, Set<Column>> written;
        /** Falso in un pezzo di PL/pgSQL che sta in un ramo: ciò che la variabile aveva prima può restare. */
        private boolean always = true;
        private Map<String, Relation> cursors = new HashMap<>();
        private final List<Source> rows = new ArrayList<>();
        private boolean containerDefined;
        private int pieceOffset;

        Reader(AntlrSqlAnalyzer analyzer, SqlFlavor flavor, String script, Catalog catalog, Container container) {
            this.a = analyzer;
            // SQLite lascia la colonna di USING dov'è a sinistra; lo standard la porta davanti a tutte.
            this.mergedStaysInPlace = SqlFlavor.SQLITE.name().equals(flavor.name());
            this.flavor = flavor;
            this.grammar = new GrammarFacts(analyzer);
            this.script = script;
            this.catalog = catalog;
            this.container = container;
        }

        Result read() {
            grammar.pieces(script, new GrammarFacts.PieceSink() {
                @Override
                public void accept(String text, int offset, Set<String> outerLocals, boolean top) {
                    accept(text, offset, outerLocals, top, true);
                }

                @Override
                public void accept(String text, int offset, Set<String> outerLocals, boolean top, boolean certain) {
                    always = certain;
                    piece(text, offset, outerLocals, top);
                }
            });
            // Se una colonna dà già il valore, dire che fa anche da condizione non aggiunge niente.
            List<Edge> out = new ArrayList<>();
            for (Edge e : edges.values()) {
                if (e.use() == Use.FILTER && edges.containsKey(key(e.from(), e.to(), Use.VALUE))) {
                    continue;
                }
                out.add(e);
            }
            return new Result(out, errors);
        }

        private void piece(String text, int offset, Set<String> outerLocals, boolean top) {
            if (top) {
                variables = new HashMap<>();
                cursors = new HashMap<>();
                rows.clear();
            }
            written = null;
            try {
                ParserRuleContext tree = grammar.parse(text, offset, errors);
                Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                names.addAll(outerLocals);
                grammar.locals(tree, names);
                locals = names;
                pieceOffset = offset;
                walk(tree);
            } catch (RuntimeException e) {
                // Un'istruzione che non si riesce a leggere non ferma le altre.
                errors.add(new SqlSyntaxError(offset, String.valueOf(e.getMessage())));
            }
        }

        // --- Istruzioni ---------------------------------------------------------------------------

        private void walk(ParserRuleContext node) {
            switch (a.rule(node)) {
                case "createView" -> createView(node);
                case "createTable" -> createTable(node);
                case "sqliteTrigger" -> sqliteTrigger(node);
                case "insertStatement" -> insert(node, Map.of());
                case "updateStatement" -> update(node, Map.of());
                case "deleteStatement" -> delete(node, Map.of());
                case "mergeStatement" -> merge(node);
                case "query" -> read(node);
                case "declareItem" -> {
                    ParserRuleContext query = a.child(node, "query");
                    List<String> name = a.names(a.child(node, "newName"));
                    if (query != null && !name.isEmpty()) {
                        cursors.put(lower(name.getFirst()), query(query, Map.of(), List.of()));
                    } else {
                        assign(name, a.child(node, "expr"), true);
                        children(node);
                    }
                }
                case "procedureDeclaration", "functionDeclaration" -> {
                    Map<String, Set<Column>> outerVariables = variables;
                    Map<String, Relation> outerCursors = cursors;
                    variables = new HashMap<>(outerVariables);
                    cursors = new HashMap<>(outerCursors);
                    children(node);
                    variables = outerVariables;
                    cursors = outerCursors;
                }
                case "loopStatement" -> loop(node);
                case "ifStatement" -> branches(node, false);
                // Un CASE senza ELSE in cui nessun ramo va bene è un errore: non si va avanti.
                case "caseStatement" -> branches(node, true);
                case "proceduralBody" -> body(node);
                case "assignmentStatement" -> {
                    ParserRuleContext target = a.child(node, "qualifiedName");
                    List<ParserRuleContext> exprs = a.children(node, "expr");
                    if (target != null && !exprs.isEmpty()) {
                        // v(i) := ... cambia un elemento: gli altri tengono ciò che avevano.
                        assign(a.names(target), exprs.getLast(), !hasTokenChild(a, node, "LPAREN"));
                    }
                }
                case "proceduralStatementBody" -> {
                    if (hasTokenChild(a, node, "FETCH")) {
                        fetch(node);
                    } else {
                        children(node);
                    }
                }
                default -> children(node);
            }
        }

        private void children(ParserRuleContext node) {
            for (int i = 0; i < node.getChildCount(); i++) {
                if (node.getChild(i) instanceof ParserRuleContext c) {
                    walk(c);
                }
            }
        }

        private void sqliteTrigger(ParserRuleContext node) {
            List<String> target = a.names(a.child(node, "tableName"));
            ParserRuleContext event = a.child(node, "triggerEvent");
            if (target.isEmpty() || event == null) {
                children(node);
                return;
            }
            String schema = schema(target);
            String table = target.getLast();
            List<String> columns = columnsOf(schema, table);
            int outerRows = rows.size();
            if (!hasTokenChild(a, event, "DELETE")) {
                rows.add(new Source(schema, table, "NEW", null, columns));
            }
            if (!hasTokenChild(a, event, "INSERT")) {
                rows.add(new Source(schema, table, "OLD", null, columns));
            }
            try {
                children(node);
            } finally {
                rows.subList(outerRows, rows.size()).clear();
            }
        }

        /** {@code FOR r IN (query)} o {@code FOR r IN cursore}: nel ciclo {@code r.colonna} viene dalla query. */
        private void loop(ParserRuleContext node) {
            ParserRuleContext range = a.child(node, "forRange");
            List<String> name = a.names(a.child(node, "newName"));
            Source row = null;
            if (range != null && !name.isEmpty()) {
                ParserRuleContext query = a.child(range, "query");
                Relation relation = null;
                if (query != null) {
                    relation = query(query, Map.of(), List.of());
                    reads(relation, query);
                } else {
                    List<String> cursor = a.names(a.child(range, "qualifiedName"));
                    relation = cursor.size() == 1 ? cursors.get(lower(cursor.getFirst())) : null;
                }
                if (relation != null) {
                    row = new Source(null, name.getFirst(), name.getFirst(), relation, List.of());
                    rows.add(row);
                }
            }
            // Il ciclo può non girare, fermarsi a metà o ricominciare: a ogni giro una variabile può avere ciò
            // che aveva prima o ciò che il ciclo le ha dato. Si rilegge finché non si aggiunge più niente.
            Map<String, Set<Column>> before = variables;
            Map<String, Set<Column>> start;
            Map<String, Set<Column>> end = before;
            do {
                start = end;
                variables = new HashMap<>(start);
                end = new HashMap<>(start);
                join(end, during(() -> a.children(node, "proceduralStatement").forEach(this::walk)));
            } while (!end.equals(start));
            variables = end;
            if (row != null) {
                rows.remove(row);
            }
        }

        /** {@code FETCH cursore INTO a, b}: le variabili prendono le colonne del cursore, per posizione. */
        private void fetch(ParserRuleContext node) {
            List<String> cursor = a.names(a.child(node, "qualifiedName"));
            Relation relation = cursor.size() == 1 ? cursors.get(lower(cursor.getFirst())) : null;
            ParserRuleContext into = a.child(node, "intoClause");
            if (relation != null && into != null) {
                into(into, relation);
            }
        }

        /** Le variabili di un {@code INTO} prendono le colonne della query, per posizione. */
        private void into(ParserRuleContext into, Relation relation) {
            List<ParserRuleContext> targets = a.children(into, "intoTarget");
            for (int i = 0; i < targets.size(); i++) {
                List<String> name = a.names(targets.get(i));
                if (name.size() != 1) {
                    continue;
                }
                Set<Column> origins = targets.size() == 1 && relation.columns.size() != 1 ? relation.allValues()
                        : i < relation.columns.size() ? relation.columns.get(i).values : Set.of();
                write(name.getFirst(), origins, true);
            }
        }

        /**
         * Una variabile prende un valore: le origini di prima non contano più, se tutta la variabile cambia.
         *
         * @param whole falso se ne cambia solo una parte
         */
        private void write(String name, Set<Column> origins, boolean whole) {
            Set<Column> now = new LinkedHashSet<>();
            if (!whole || !always) {
                now.addAll(variables.getOrDefault(lower(name), Set.of()));
            }
            now.addAll(origins);
            variables.put(lower(name), now);
            if (written != null) {
                join(written, Map.of(lower(name), now));
            }
        }

        /** Aggiunge a {@code into} le origini di {@code from}: la variabile può averle prese da una strada o dall'altra. */
        private static void join(Map<String, Set<Column>> into, Map<String, Set<Column>> from) {
            from.forEach((name, origins) -> into.merge(name, origins, (one, other) -> {
                Set<Column> both = new LinkedHashSet<>(one);
                both.addAll(other);
                return both;
            }));
        }

        /** Tutto ciò che le variabili prendono mentre si legge un pezzo, anche se poi viene sostituito. */
        private Map<String, Set<Column>> during(Runnable reading) {
            Map<String, Set<Column>> outer = written;
            Map<String, Set<Column>> mine = new HashMap<>();
            written = mine;
            try {
                reading.run();
            } finally {
                written = outer;
            }
            if (outer != null) {
                join(outer, mine);
            }
            return mine;
        }

        /**
         * {@code IF} e {@code CASE}: ogni ramo parte da ciò che c'era prima, e dopo vale ciò che ha lasciato uno
         * qualunque di loro.
         *
         * @param exhaustive vero se un ramo si esegue sempre
         */
        private void branches(ParserRuleContext node, boolean exhaustive) {
            Map<String, Set<Column>> before = variables;
            Map<String, Set<Column>> after = new HashMap<>();
            boolean inside = false;
            boolean certain = exhaustive;
            for (int i = 0; i < node.getChildCount(); i++) {
                ParseTree child = node.getChild(i);
                if (child instanceof ParserRuleContext c) {
                    walk(c);
                } else if (child instanceof TerminalNode t) {
                    String token = a.vocabulary.getSymbolicName(t.getSymbol().getType());
                    if ("THEN".equals(token) || "ELSE".equals(token)) {
                        if (inside) {
                            join(after, variables);
                        }
                        variables = new HashMap<>(before);
                        inside = true;
                        certain |= "ELSE".equals(token);
                    }
                }
            }
            if (inside) {
                join(after, variables);
            }
            if (!certain) {
                join(after, before);
            }
            variables = after;
        }

        /** Un blocco: chi gestisce un'eccezione trova le variabili come le ha lasciate l'istruzione che si è fermata. */
        private void body(ParserRuleContext node) {
            List<ParserRuleContext> handlers = a.children(node, "exceptionHandler");
            if (handlers.isEmpty()) {
                children(node);
                return;
            }
            Map<String, Set<Column>> start = new HashMap<>(variables);
            join(start, during(() -> a.children(node, "proceduralStatement").forEach(this::walk)));
            Map<String, Set<Column>> after = new HashMap<>(variables);
            for (ParserRuleContext handler : handlers) {
                variables = new HashMap<>(start);
                children(handler);
                join(after, variables);
            }
            variables = after;
        }

        private void assign(List<String> name, ParserRuleContext expr, boolean whole) {
            if (name.size() != 1 || expr == null) {
                return;
            }
            Set<Column> values = new LinkedHashSet<>();
            expression(expr, List.of(), Map.of(), values, values);
            write(name.getFirst(), values, whole);
        }

        private void createView(ParserRuleContext node) {
            List<String> name = a.names(a.child(node, "newTableName"));
            ParserRuleContext query = a.child(node, "query");
            if (name.isEmpty() || query == null) {
                return;
            }
            Relation relation = query(query, Map.of(), List.of());
            List<String> aliases = new ArrayList<>();
            ParserRuleContext list = a.child(node, "columnAliasList");
            if (list != null) {
                a.children(list, "newName").forEach(n -> aliases.addAll(a.names(n)));
            }
            defines(schema(name), name.getLast(), aliases, relation, node);
        }

        private void createTable(ParserRuleContext node) {
            List<String> name = a.names(a.child(node, "newTableName"));
            if (name.isEmpty()) {
                return;
            }
            List<String> columns = new ArrayList<>();
            for (ParserRuleContext element : a.children(node, "tableElement")) {
                ParserRuleContext definition = a.child(element, "columnDefinition");
                if (definition != null) {
                    columns.addAll(a.names(a.child(definition, "newColumnName")));
                }
            }
            ParserRuleContext query = a.child(node, "query");
            if (query == null) {
                if (!columns.isEmpty()) {
                    created.put(lower(name.getLast()), List.copyOf(columns));
                }
                return;
            }
            defines(schema(name), name.getLast(), columns, query(query, Map.of(), List.of()), node);
        }

        /** Una vista o una tabella nata da una query: le sue colonne vengono da quelle della query. */
        private void defines(String schema, String name, List<String> given, Relation relation, ParserRuleContext at) {
            boolean positional = relation.open.isEmpty();
            List<String> names = new ArrayList<>(given);
            if (names.size() != relation.columns.size() && positional) {
                names = new ArrayList<>(catalog.columns(schema, name));
            }
            if (names.size() != relation.columns.size() || !positional) {
                names = new ArrayList<>();
                for (int i = 0; i < relation.columns.size(); i++) {
                    String n = relation.columns.get(i).name;
                    names.add(n == null ? "#" + (i + 1) : n);
                }
            }
            int line = line(at);
            for (int i = 0; i < relation.columns.size(); i++) {
                Column to = new Column(schema, name, names.get(i));
                for (Column from : relation.columns.get(i).values) {
                    emit(from, to, Use.VALUE, line);
                }
            }
            Column whole = new Column(schema, name, "");
            relation.filters.forEach(f -> emit(f, whole, Use.FILTER, line));
            if (positional) {
                created.put(lower(name), List.copyOf(names));
            }
        }

        /** Una query da sola: le colonne che il contenitore legge, o le colonne di una vista data solo come query. */
        private void read(ParserRuleContext query) {
            Relation relation = query(query, Map.of(), List.of());
            if (container != null && container.relation() && !containerDefined) {
                containerDefined = true;
                defines(container.schema(), container.name(), List.of(), relation, query);
                return;
            }
            reads(relation, query);
        }

        private void reads(Relation relation, ParserRuleContext at) {
            int line = line(at);
            if (container != null && container.relation()) {
                return;
            }
            Column whole = container == null ? new Column(null, "", "") : new Column(container.schema(),
                    container.name(), "");
            relation.allValues().forEach(v -> emit(v, whole, Use.VALUE, line));
            relation.filters.forEach(f -> emit(f, whole, Use.FILTER, line));
        }

        private void insert(ParserRuleContext node, Map<String, Relation> outer) {
            Map<String, Relation> env = with(a.child(node, "withClause"), outer, List.of());
            List<String> name = a.names(a.child(node, "tableName"));
            ParserRuleContext source = a.child(node, "insertSource");
            ParserRuleContext query = source == null ? null : a.child(source, "query");
            if (name.isEmpty() || query == null) {
                return;
            }
            String schema = schema(name);
            String table = name.getLast();
            Relation relation = query(query, env, List.of());
            List<String> columns = new ArrayList<>();
            ParserRuleContext list = a.child(node, "insertColumns");
            if (list != null) {
                Source target = new Source(schema, table, null, null, columnsOf(schema, table));
                for (ParserRuleContext n : a.children(list, "columnName")) {
                    a.names(n).forEach(c -> columns.add(canonical(target, c, quoted(n))));
                }
            } else {
                columns.addAll(columnsOf(schema, table));
            }
            int line = line(node);
            Column whole = new Column(schema, table, "");
            if (columns.isEmpty() || !relation.open.isEmpty()) {
                // Senza l'elenco delle colonne non si sa quale valore va dove: si dice solo che va nella tabella.
                relation.allValues().forEach(v -> emit(v, whole, Use.VALUE, line));
            } else {
                for (int i = 0; i < Math.min(columns.size(), relation.columns.size()); i++) {
                    Column to = new Column(schema, table, columns.get(i));
                    for (Column from : relation.columns.get(i).values) {
                        emit(from, to, Use.VALUE, line);
                    }
                }
            }
            relation.filters.forEach(f -> emit(f, whole, Use.FILTER, line));
        }

        private void update(ParserRuleContext node, Map<String, Relation> outer) {
            Map<String, Relation> env = with(a.child(node, "withClause"), outer, List.of());
            Source target = target(node);
            if (target == null) {
                return;
            }
            List<Source> sources = new ArrayList<>();
            sources.add(target);
            Set<Column> filters = new LinkedHashSet<>();
            ParserRuleContext from = a.child(node, "fromClause");
            if (from != null) {
                from(from, sources, env, List.of(), filters);
            }
            List<List<Source>> scopes = List.of(sources);
            int line = line(node);
            for (ParserRuleContext assignment : a.children(node, "assignment")) {
                assignment(assignment, target, scopes, env, filters, line);
            }
            ParserRuleContext where = a.child(node, "whereClause");
            if (where != null) {
                expression(where, scopes, env, filters, filters);
            }
            Column whole = new Column(target.schema, target.name, "");
            filters.forEach(f -> emit(f, whole, Use.FILTER, line));
        }

        private void assignment(ParserRuleContext assignment, Source target, List<List<Source>> scopes,
                Map<String, Relation> env, Set<Column> filters, int line) {
            List<ParserRuleContext> refs = a.children(assignment, "columnRef");
            ParserRuleContext expr = a.child(assignment, "expr");
            if (refs.isEmpty() || expr == null) {
                return;
            }
            List<Set<Column>> byPosition = new ArrayList<>();
            if (refs.size() > 1) {
                ParserRuleContext primary = expr.getChildCount() == 1 ? a.child(expr, "primary") : null;
                ParserRuleContext query = primary == null ? null : a.child(primary, "query");
                List<ParserRuleContext> items = primary == null ? List.of() : a.children(primary, "expr");
                if (query != null) {
                    Relation relation = query(query, env, scopes);
                    filters.addAll(relation.filters);
                    if (relation.columns.size() == refs.size()) {
                        relation.columns.forEach(o -> byPosition.add(o.values));
                    }
                } else if (items.size() == refs.size()) {
                    for (ParserRuleContext item : items) {
                        Set<Column> values = new LinkedHashSet<>();
                        expression(item, scopes, env, values, filters);
                        byPosition.add(values);
                    }
                }
            }
            Set<Column> all = new LinkedHashSet<>();
            if (byPosition.isEmpty()) {
                expression(expr, scopes, env, all, filters);
            }
            for (int i = 0; i < refs.size(); i++) {
                List<String> parts = a.names(refs.get(i));
                if (parts.isEmpty()) {
                    continue;
                }
                Column to = new Column(target.schema, target.name, canonical(target, parts.getLast(), quoted(refs.get(i))));
                for (Column from : byPosition.isEmpty() ? all : byPosition.get(i)) {
                    emit(from, to, Use.VALUE, line);
                }
            }
        }

        private void delete(ParserRuleContext node, Map<String, Relation> outer) {
            Map<String, Relation> env = with(a.child(node, "withClause"), outer, List.of());
            Source target = target(node);
            if (target == null) {
                return;
            }
            List<Source> sources = new ArrayList<>();
            sources.add(target);
            Set<Column> filters = new LinkedHashSet<>();
            for (ParserRuleContext using : a.children(node, "tableSource")) {
                from(using, sources, env, List.of(), filters);
            }
            ParserRuleContext where = a.child(node, "whereClause");
            if (where != null) {
                expression(where, List.of(sources), env, filters, filters);
            }
            int line = line(node);
            Column whole = new Column(target.schema, target.name, "");
            filters.forEach(f -> emit(f, whole, Use.FILTER, line));
        }

        private void merge(ParserRuleContext node) {
            Map<String, Relation> env = with(a.child(node, "withClause"), Map.of(), List.of());
            Source target = target(node);
            if (target == null) {
                return;
            }
            List<Source> sources = new ArrayList<>();
            sources.add(target);
            Set<Column> filters = new LinkedHashSet<>();
            ParserRuleContext using = a.child(node, "tablePrimary");
            if (using != null) {
                primary(using, sources, env, List.of(), filters);
            }
            List<List<Source>> scopes = List.of(sources);
            ParserRuleContext on = a.child(node, "expr");
            if (on != null) {
                expression(on, scopes, env, filters, filters);
            }
            int line = line(node);
            for (ParserRuleContext action : a.children(node, "mergeAction")) {
                ParserRuleContext condition = a.child(action, "expr");
                if (condition != null) {
                    expression(condition, scopes, env, filters, filters);
                }
                ParserRuleContext operation = a.child(action, "mergeOperation");
                if (operation == null) {
                    continue;
                }
                for (ParserRuleContext assignment : a.children(operation, "assignment")) {
                    assignment(assignment, target, scopes, env, filters, line);
                }
                for (ParserRuleContext where : a.children(operation, "whereClause")) {
                    expression(where, scopes, env, filters, filters);
                }
                ParserRuleContext row = a.child(operation, "valuesRow");
                if (row != null) {
                    List<String> columns = new ArrayList<>();
                    ParserRuleContext list = a.child(operation, "insertColumns");
                    if (list != null) {
                        for (ParserRuleContext n : a.children(list, "columnName")) {
                            a.names(n).forEach(c -> columns.add(canonical(target, c, quoted(n))));
                        }
                    } else {
                        columns.addAll(target.known);
                    }
                    List<ParserRuleContext> items = a.children(row, "valuesItem");
                    for (int i = 0; i < Math.min(columns.size(), items.size()); i++) {
                        Set<Column> values = new LinkedHashSet<>();
                        expression(items.get(i), scopes, env, values, filters);
                        Column to = new Column(target.schema, target.name, columns.get(i));
                        values.forEach(v -> emit(v, to, Use.VALUE, line));
                    }
                }
            }
            Column whole = new Column(target.schema, target.name, "");
            filters.forEach(f -> emit(f, whole, Use.FILTER, line));
        }

        /** La tabella scritta da un UPDATE, DELETE o MERGE. */
        private Source target(ParserRuleContext statement) {
            List<String> name = a.names(a.child(statement, "tableName"));
            if (name.isEmpty()) {
                return null;
            }
            String schema = schema(name);
            return new Source(schema, name.getLast(), alias(a.child(statement, "tableAlias")), null,
                    columnsOf(schema, name.getLast()));
        }

        // --- Query --------------------------------------------------------------------------------

        private Relation query(ParserRuleContext query, Map<String, Relation> outerEnv, List<List<Source>> outer) {
            Map<String, Relation> env = with(a.child(query, "withClause"), outerEnv, outer);
            ParserRuleContext expression = a.child(query, "queryExpression");
            Relation result = new Relation();
            if (expression == null) {
                return result;
            }
            List<ParserRuleContext> operators = a.children(expression, "setOperator");
            boolean first = true;
            boolean excluded = false;
            Relation only = null;
            int next = 0;
            for (ParserRuleContext term : a.children(expression, "queryTerm")) {
                Relation r = term(term, env, outer);
                if (first) {
                    result.columns.addAll(r.columns);
                    only = r;
                    first = false;
                } else {
                    only = null;
                    excluded = excludes(next < operators.size() ? operators.get(next) : null, excluded);
                    next++;
                    if (excluded) {
                        // Il termine toglie righe e non dà valori: le sue colonne sono condizioni.
                        result.filters.addAll(r.allValues());
                        result.filters.addAll(r.filters);
                        continue;
                    }
                    for (int i = 0; i < Math.min(result.columns.size(), r.columns.size()); i++) {
                        result.columns.get(i).values.addAll(r.columns.get(i).values);
                    }
                }
                result.filters.addAll(r.filters);
                result.open.addAll(r.open);
            }
            ordered(query, result, only, env, outer);
            return result;
        }

        /**
         * Con un limite, o con {@code DISTINCT ON}, l'ordine decide quali righe restano: le sue colonne sono
         * condizioni. Senza, cambia solo la disposizione delle righe e non si guarda.
         */
        private void ordered(ParserRuleContext query, Relation result, Relation only, Map<String, Relation> env,
                List<List<Source>> outer) {
            ParserRuleContext limit = a.child(query, "limitClause");
            List<List<Source>> scopes = new ArrayList<>();
            if (only != null) {
                scopes.add(only.sources);
            }
            // Dopo le sorgenti, i nomi che la query dà alle sue colonne: gli unici che vede l'ORDER BY di una UNION.
            Relation names = new Relation();
            names.columns.addAll(result.columns);
            scopes.add(List.of(new Source(null, "", null, names, List.of())));
            scopes.addAll(outer);
            if (limit != null) {
                expression(limit, outer, env, result.filters, result.filters);
            }
            ParserRuleContext order = a.child(query, "orderByClause");
            if (order == null || limit == null && (only == null || !only.firstOfGroup)) {
                return;
            }
            for (ParserRuleContext item : a.children(order, "orderItem")) {
                ParserRuleContext expr = a.child(item, "expr");
                if (expr == null) {
                    continue;
                }
                String name = bareColumn(expr);
                Out out = name != null && a.names(expr).size() == 1 ? result.column(name) : position(expr, result);
                if (out != null) {
                    result.filters.addAll(out.values);
                } else {
                    expression(expr, scopes, env, result.filters, result.filters);
                }
            }
        }

        /** La colonna indicata per posizione, come in {@code ORDER BY 2}, o {@code null}. */
        private static Out position(ParserRuleContext expr, Relation result) {
            String text = expr.getText();
            if (!text.matches("[0-9]{1,4}")) {
                return null;
            }
            int at = Integer.parseInt(text);
            return at >= 1 && at <= result.columns.size() ? result.columns.get(at - 1) : null;
        }

        /**
         * Vero se il termine dopo questo operatore decide solo quali righe restano: quello di {@code EXCEPT} e
         * {@code MINUS}, e quelli di {@code INTERSECT} che lo seguono, che si uniscono a lui prima della differenza.
         */
        private boolean excludes(ParserRuleContext operator, boolean before) {
            if (operator == null) {
                return false;
            }
            return hasTokenChild(a, operator, "EXCEPT") || hasTokenChild(a, operator, "MINUS")
                    || before && hasTokenChild(a, operator, "INTERSECT");
        }

        private Map<String, Relation> with(ParserRuleContext with, Map<String, Relation> outerEnv,
                List<List<Source>> outer) {
            if (with == null) {
                return outerEnv;
            }
            Map<String, Relation> env = new HashMap<>(outerEnv);
            for (ParserRuleContext cte : a.children(with, "cte")) {
                List<String> name = a.names(a.child(cte, "cteName"));
                ParserRuleContext body = a.child(cte, "cteBody");
                if (name.isEmpty() || body == null) {
                    continue;
                }
                List<String> aliases = new ArrayList<>();
                ParserRuleContext list = a.child(cte, "columnAliasList");
                if (list != null) {
                    a.children(list, "newName").forEach(n -> aliases.addAll(a.names(n)));
                }
                ParserRuleContext query = a.child(body, "query");
                Relation relation = new Relation();
                if (query != null) {
                    // Una CTE ricorsiva si vede da sé con i nomi delle sue colonne, senza origini in più.
                    Relation self = new Relation();
                    aliases.forEach(n -> self.columns.add(new Out(n)));
                    env.put(lower(name.getFirst()), self);
                    relation = renamed(query(query, env, outer), aliases);
                } else {
                    for (int i = 0; i < body.getChildCount(); i++) {
                        if (body.getChild(i) instanceof ParserRuleContext c) {
                            switch (a.rule(c)) {
                                case "insertStatement" -> insert(c, env);
                                case "updateStatement" -> update(c, env);
                                case "deleteStatement" -> delete(c, env);
                                default -> {
                                }
                            }
                        }
                    }
                }
                env.put(lower(name.getFirst()), relation);
            }
            return env;
        }

        private static Relation renamed(Relation relation, List<String> names) {
            if (names.isEmpty() || names.size() != relation.columns.size()) {
                return relation;
            }
            Relation out = new Relation();
            for (int i = 0; i < names.size(); i++) {
                Out o = new Out(names.get(i));
                o.values.addAll(relation.columns.get(i).values);
                out.columns.add(o);
            }
            out.filters.addAll(relation.filters);
            return out;
        }

        private Relation term(ParserRuleContext term, Map<String, Relation> env, List<List<Source>> outer) {
            ParserRuleContext spec = a.child(term, "querySpecification");
            if (spec != null) {
                return specification(spec, env, outer);
            }
            ParserRuleContext nested = a.child(term, "query");
            if (nested != null) {
                return query(nested, env, outer);
            }
            Relation result = new Relation();
            ParserRuleContext values = a.child(term, "valuesClause");
            if (values != null) {
                for (ParserRuleContext row : a.children(values, "valuesRow")) {
                    List<ParserRuleContext> items = a.children(row, "valuesItem");
                    for (int i = 0; i < items.size(); i++) {
                        if (result.columns.size() <= i) {
                            result.columns.add(new Out(null));
                        }
                        expression(items.get(i), outer, env, result.columns.get(i).values, result.filters);
                    }
                }
            }
            return result;
        }

        private Relation specification(ParserRuleContext spec, Map<String, Relation> env, List<List<Source>> outer) {
            Relation result = new Relation();
            List<Source> sources = new ArrayList<>();
            ParserRuleContext from = a.child(spec, "fromClause");
            if (from != null) {
                from(from, sources, env, outer, result.filters);
            }
            Relation star = from == null ? new Relation() : star(from, result.filters);
            List<Source> visible = sources;
            if (star.columns.stream().anyMatch(o -> o.merged)) {
                // Il nome da solo indica la colonna unita, non una delle due da cui nasce.
                Relation merged = new Relation();
                star.columns.stream().filter(o -> o.merged).forEach(merged.columns::add);
                visible = new ArrayList<>();
                visible.add(new Source(null, "", null, merged, List.of()));
                visible.addAll(sources);
            }
            List<List<Source>> scopes = new ArrayList<>();
            scopes.add(visible);
            scopes.addAll(outer);
            result.sources = sources;
            ParserRuleContext quantifier = a.child(spec, "setQuantifier");
            if (quantifier != null && !a.children(quantifier, "expr").isEmpty()) {
                result.firstOfGroup = true;
                expression(quantifier, scopes, env, result.filters, result.filters);
            }
            ParserRuleContext list = a.child(spec, "selectList");
            if (list != null) {
                for (ParserRuleContext item : a.children(list, "selectItem")) {
                    ParserRuleContext expr = a.child(item, "expr");
                    if (expr != null) {
                        List<String> alias = a.names(a.child(item, "aliasName"));
                        Out out = new Out(alias.isEmpty() ? bareColumn(expr) : alias.getFirst());
                        expression(expr, scopes, env, out.values, result.filters);
                        result.columns.add(out);
                        continue;
                    }
                    List<String> qualifier = a.names(a.child(item, "qualifiedName"));
                    if (qualifier.isEmpty()) {
                        append(star, result);
                        continue;
                    }
                    for (Source s : sources) {
                        if (s.matches(qualifier.size() >= 2 ? qualifier.get(qualifier.size() - 2)
                                : null, qualifier.getLast())) {
                            expand(s, result);
                        }
                    }
                }
            }
            for (String clause : List.of("whereClause", "hierarchicalClause", "groupByClause", "havingClause")) {
                ParserRuleContext c = a.child(spec, clause);
                if (c != null) {
                    expression(c, scopes, env, result.filters, result.filters);
                }
            }
            ParserRuleContext into = a.child(spec, "intoClause");
            if (into != null) {
                into(into, result);
            }
            return result;
        }

        /** Il nome di una colonna scritta da sola nella lista di SELECT, o {@code null}. */
        private String bareColumn(ParserRuleContext expr) {
            ParserRuleContext primary = expr.getChildCount() == 1 ? a.child(expr, "primary") : null;
            ParserRuleContext column = primary != null && primary.getChildCount() == 1 ? a.child(primary, "columnRef")
                    : null;
            List<String> parts = a.names(column);
            return parts.isEmpty() ? null : parts.getLast();
        }

        /**
         * Le colonne che {@code *} prende da un pezzo del FROM: quelle delle sorgenti, una sola volta quelle che un
         * join unisce con {@code USING} o {@code NATURAL}.
         *
         * @param filters dove aggiungere le colonne confrontate da {@code NATURAL}, che il testo non nomina
         */
        private Relation star(ParserRuleContext node, Set<Column> filters) {
            Relation out = new Relation();
            Source source = placed.get(node);
            if (source != null) {
                expand(source, out);
                return out;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                if (!(node.getChild(i) instanceof ParserRuleContext c)) {
                    continue;
                }
                switch (a.rule(c)) {
                    case "tablePrimary", "tableSource" -> append(star(c, filters), out);
                    case "joinClause" -> out = join(out, c, filters);
                    default -> {
                    }
                }
            }
            return out;
        }

        private Relation join(Relation left, ParserRuleContext join, Set<Column> filters) {
            ParserRuleContext primary = a.child(join, "tablePrimary");
            Relation right = primary == null ? new Relation() : star(primary, filters);
            boolean natural = hasTokenChild(a, join, "NATURAL");
            List<String> shared = new ArrayList<>();
            ParserRuleContext condition = a.child(join, "joinCondition");
            if (natural) {
                left.columns.stream().filter(o -> o.name != null && !o.name.equals(ALL) && right.column(o.name) != null)
                        .forEach(o -> shared.add(o.name));
            } else if (condition != null) {
                a.children(condition, "columnName").forEach(n -> shared.addAll(a.names(n)));
            }
            ParserRuleContext type = a.child(join, "joinType");
            boolean fromRight = type != null && hasTokenChild(a, type, "RIGHT");
            boolean fromBoth = type != null && hasTokenChild(a, type, "FULL");
            List<Out> front = new ArrayList<>();
            for (String name : shared) {
                Out l = left.column(name);
                Out r = right.column(name);
                if (l != null && r != null) {
                    Out one = new Out(l.name);
                    one.merged = true;
                    if (!fromRight) {
                        one.values.addAll(l.values);
                    }
                    if (fromRight || fromBoth) {
                        one.values.addAll(r.values);
                    }
                    if (natural) {
                        filters.addAll(l.values);
                        filters.addAll(r.values);
                    }
                    if (mergedStaysInPlace) {
                        left.columns.set(left.columns.indexOf(l), one);
                    } else {
                        left.columns.remove(l);
                        front.add(one);
                    }
                    right.columns.remove(r);
                } else if (r != null && !left.open.isEmpty()) {
                    // A sinistra c'è una tabella che non si conosce: la colonna unita sta già nella sua stella.
                    right.columns.remove(r);
                }
            }
            left.columns.addAll(0, front);
            append(right, left);
            return left;
        }

        private static void append(Relation from, Relation to) {
            for (Out o : from.columns) {
                Out copy = new Out(o.name);
                copy.values.addAll(o.values);
                copy.merged = o.merged;
                to.columns.add(copy);
            }
            to.open.addAll(from.open);
        }

        /** Tutte le colonne di una sorgente, per {@code *}. */
        private void expand(Source s, Relation result) {
            if (s.relation != null) {
                for (Out o : s.relation.columns) {
                    Out copy = new Out(o.name);
                    copy.values.addAll(o.values);
                    result.columns.add(copy);
                }
                result.open.addAll(s.relation.open);
            } else if (s.known.isEmpty()) {
                Out all = new Out(ALL);
                all.values.add(new Column(s.schema, s.name, ALL));
                result.columns.add(all);
                result.open.add(s);
            } else {
                for (String c : s.known) {
                    Out o = new Out(c);
                    o.values.add(new Column(s.schema, s.name, c));
                    result.columns.add(o);
                }
            }
        }

        private void from(ParserRuleContext node, List<Source> sources, Map<String, Relation> env,
                List<List<Source>> outer, Set<Column> filters) {
            for (int i = 0; i < node.getChildCount(); i++) {
                if (!(node.getChild(i) instanceof ParserRuleContext c)) {
                    continue;
                }
                switch (a.rule(c)) {
                    case "tablePrimary" -> {
                        int before = sources.size();
                        primary(c, sources, env, outer, filters);
                        if (sources.size() == before + 1) {
                            placed.put(c, sources.getLast());
                        }
                    }
                    case "joinCondition" -> {
                        List<List<Source>> scopes = new ArrayList<>();
                        scopes.add(sources);
                        scopes.addAll(outer);
                        ParserRuleContext on = a.child(c, "expr");
                        if (on != null) {
                            expression(on, scopes, env, filters, filters);
                        }
                        for (ParserRuleContext name : a.children(c, "columnName")) {
                            List<String> parts = a.names(name);
                            if (!parts.isEmpty()) {
                                // Con USING la colonna c'è da tutte e due le parti del join.
                                for (Source s : sources) {
                                    Hit hit = lookup(s, spellings(parts.getFirst(), quoted(name)));
                                    if (hit != null && hit.sure()) {
                                        filters.addAll(hit.columns());
                                    }
                                }
                            }
                        }
                    }
                    case "query", "expr" -> {
                    }
                    default -> from(c, sources, env, outer, filters);
                }
            }
        }

        private void primary(ParserRuleContext node, List<Source> sources, Map<String, Relation> env,
                List<List<Source>> outer, Set<Column> filters) {
            ParserRuleContext reference = a.child(node, "tableReference");
            ParserRuleContext derived = a.child(node, "derivedTable");
            ParserRuleContext function = a.child(node, "tableFunction");
            ParserRuleContext nested = a.child(node, "tableSource");
            if (reference != null) {
                List<String> name = a.names(a.child(reference, "tableName"));
                if (name.isEmpty()) {
                    return;
                }
                ParserRuleContext aliasNode = a.child(reference, "tableAlias");
                String alias = alias(aliasNode);
                Relation cte = name.size() == 1 ? env.get(lower(name.getFirst())) : null;
                if (cte != null) {
                    // Come per una sottoquery nel FROM: chi legge la CTE vede solo le righe che lei lascia passare.
                    filters.addAll(cte.filters);
                    sources.add(new Source(null, name.getFirst(), alias, renamed(cte, aliases(aliasNode)), List.of()));
                } else {
                    String schema = schema(name);
                    sources.add(new Source(schema, name.getLast(), alias, null, columnsOf(schema, name.getLast())));
                }
            } else if (derived != null) {
                ParserRuleContext query = a.child(derived, "query");
                ParserRuleContext aliasNode = a.child(derived, "tableAlias");
                List<List<Source>> scopes = new ArrayList<>();
                scopes.add(List.copyOf(sources));
                scopes.addAll(outer);
                Relation relation = query == null ? new Relation() : query(query, env, scopes);
                filters.addAll(relation.filters);
                String alias = alias(aliasNode);
                sources.add(new Source(null, "", alias == null ? "" : alias, renamed(relation, aliases(aliasNode)),
                        List.of()));
            } else if (function != null) {
                String alias = alias(a.child(function, "tableAlias"));
                ParserRuleContext call = a.child(function, "functionCall");
                List<String> name = call == null ? List.of() : a.names(a.child(call, "functionName"));
                sources.add(new Source(null, name.isEmpty() ? "" : name.getLast(), alias, new Relation(), List.of()));
            } else if (nested != null) {
                from(node, sources, env, outer, filters);
            }
        }

        private List<String> aliases(ParserRuleContext tableAlias) {
            List<String> out = new ArrayList<>();
            ParserRuleContext list = tableAlias == null ? null : a.child(tableAlias, "columnAliasList");
            if (list != null) {
                a.children(list, "newName").forEach(n -> out.addAll(a.names(n)));
            }
            return out;
        }

        private String alias(ParserRuleContext tableAlias) {
            if (tableAlias == null) {
                return null;
            }
            List<String> n = a.names(a.child(tableAlias, "aliasName"));
            return n.isEmpty() ? null : n.getFirst();
        }

        // --- Espressioni ---------------------------------------------------------------------------

        /** Le colonne di un'espressione: quelle che danno il valore e quelle delle condizioni delle sottoquery. */
        private void expression(ParserRuleContext node, List<List<Source>> scopes, Map<String, Relation> env,
                Set<Column> values, Set<Column> filters) {
            switch (a.rule(node)) {
                case "columnRef" -> {
                    Set<Column> found = resolve(a.names(node), quoted(node), scopes);
                    if (found != null) {
                        values.addAll(found);
                    }
                }
                case "query" -> {
                    Relation relation = query(node, env, scopes);
                    values.addAll(relation.allValues());
                    filters.addAll(relation.filters);
                }
                default -> {
                    for (int i = 0; i < node.getChildCount(); i++) {
                        if (node.getChild(i) instanceof ParserRuleContext c) {
                            expression(c, scopes, env, values, filters);
                        }
                    }
                }
            }
        }

        /** Le colonne che un nome indica, o {@code null} se non è una colonna che si conosce. */
        private Set<Column> resolve(List<String> parts, boolean quoted, List<List<Source>> scopes) {
            if (parts.isEmpty()) {
                return null;
            }
            List<List<Source>> all = new ArrayList<>(scopes);
            if (!rows.isEmpty()) {
                all.add(rows);
            }
            String column = parts.getLast();
            String[] spellings = spellings(column, quoted);
            if (parts.size() >= 2) {
                String qualifier = parts.get(parts.size() - 2);
                String schema = parts.size() >= 3 ? parts.get(parts.size() - 3) : null;
                for (List<Source> scope : all) {
                    for (Source s : scope) {
                        if (s.matches(schema, qualifier)) {
                            Hit hit = lookup(s, spellings);
                            return hit == null ? null : hit.columns();
                        }
                    }
                }
                return null;
            }
            for (List<Source> scope : all) {
                if (scope == rows) {
                    break;
                }
                List<Hit> maybe = new ArrayList<>();
                for (Source s : scope) {
                    Hit hit = lookup(s, spellings);
                    if (hit != null && hit.sure()) {
                        return hit.columns();
                    }
                    if (hit != null) {
                        maybe.add(hit);
                    }
                }
                Set<Column> variable = variables.get(lower(column));
                if (variable != null) {
                    return variable;
                }
                if (locals.contains(column)) {
                    return null;
                }
                if (maybe.size() == 1) {
                    return maybe.getFirst().columns();
                }
                if (maybe.size() > 1) {
                    // Più tabelle di cui non si conoscono le colonne: non si tira a indovinare.
                    return null;
                }
            }
            return variables.get(lower(column));
        }

        private Hit lookup(Source s, String... spellings) {
            String column = spellings[spellings.length - 1];
            if (s.relation != null) {
                Out o = s.relation.column(spellings);
                if (o != null) {
                    return new Hit(o.values, true);
                }
                if (s.relation.open.size() == 1) {
                    Source base = s.relation.open.getFirst();
                    return new Hit(Set.of(unknown(base, column)), false);
                }
                return null;
            }
            if (s.known.isEmpty()) {
                return new Hit(Set.of(unknown(s, column)), false);
            }
            String known = pick(s.known, spellings);
            return known == null ? null : new Hit(Set.of(new Column(s.schema, s.name, known)), true);
        }

        /** Una colonna di una tabella sconosciuta: maiuscole diverse valgono come la prima volta. */
        private Column unknown(Source s, String column) {
            String key = new Column(s.schema, s.name, lower(column)).key();
            return new Column(s.schema, s.name, spelled.computeIfAbsent(key, k -> column));
        }

        private String canonical(Source s, String column, boolean quoted) {
            if (s.known.isEmpty()) {
                return unknown(s, column).column();
            }
            String known = pick(s.known, spellings(column, quoted));
            return known == null ? column : known;
        }

        /** Il primo nome scritto proprio così, provando le grafie nell'ordine; altrimenti senza badare alle maiuscole. */
        private static String pick(List<String> names, String... spellings) {
            for (String spelling : spellings) {
                if (names.contains(spelling)) {
                    return spelling;
                }
            }
            return names.stream().filter(n -> n.equalsIgnoreCase(spellings[0])).findFirst().orElse(null);
        }

        /**
         * Le grafie con cui cercare un nome, dalla prima da provare. Senza virgolette PostgreSQL lo legge in
         * minuscolo, Oracle e lo standard in maiuscolo; gli altri come è scritto.
         */
        private String[] spellings(String name, boolean quoted) {
            String folded = quoted ? name : switch (flavor.name()) {
                case "postgresql" -> lower(name);
                case "oracle", "snowflake", "standard" -> name.toUpperCase(Locale.ROOT);
                default -> name;
            };
            return folded.equals(name) ? new String[] {name} : new String[] {folded, name};
        }

        /** Vero se l'ultimo nome del nodo è scritto tra virgolette, accenti gravi o parentesi quadre. */
        private boolean quoted(ParserRuleContext node) {
            if (a.rule(node).equals("identifier")) {
                String text = node.getText();
                return !text.isEmpty() && "\"`[".indexOf(text.charAt(0)) >= 0;
            }
            for (int i = node.getChildCount() - 1; i >= 0; i--) {
                if (node.getChild(i) instanceof ParserRuleContext c && !a.names(c).isEmpty()) {
                    return quoted(c);
                }
            }
            return false;
        }

        // --- Servizi --------------------------------------------------------------------------------

        private List<String> columnsOf(String schema, String object) {
            List<String> local = created.get(lower(object));
            if (local != null) {
                return local;
            }
            List<String> known = catalog.columns(schema, object);
            return known == null ? List.of() : known;
        }

        private static String schema(List<String> name) {
            return name.size() >= 2 ? name.get(name.size() - 2) : null;
        }

        private static String lower(String s) {
            return s.toLowerCase(Locale.ROOT);
        }

        private int line(ParserRuleContext node) {
            int at = Math.min(script.length(), pieceOffset + Math.max(0, node.getStart().getStartIndex()));
            int line = 1;
            for (int i = 0; i < at; i++) {
                if (script.charAt(i) == '\n') {
                    line++;
                }
            }
            return line;
        }

        private static String key(Column from, Column to, Use use) {
            return from.key() + "\u0001" + to.key() + "\u0001" + use;
        }

        private void emit(Column from, Column to, Use use, int line) {
            if (from.key().equals(to.key())) {
                return;
            }
            edges.putIfAbsent(key(from, to, use), new Edge(from, to, use, line));
        }
    }

    /** Vero se il nodo ha tra i figli diretti quel token. */
    static boolean hasTokenChild(AntlrSqlAnalyzer a, ParseTree node, String symbolic) {
        for (int i = 0; i < node.getChildCount(); i++) {
            if (node.getChild(i) instanceof TerminalNode t
                    && symbolic.equals(a.vocabulary.getSymbolicName(t.getSymbol().getType()))) {
                return true;
            }
        }
        return false;
    }
}
