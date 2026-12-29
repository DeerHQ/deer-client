package deer.client.sqltools;

import deer.client.sql.CompletionContext;
import deer.client.sql.IdentifierCase;
import deer.client.sql.SqlAnalyzer;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlKeywords;
import deer.client.sql.SqlLexer;
import deer.client.sql.TableReference;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Propone completamenti per il testo SQL al cursore: tabelle e viste dopo
 * {@code FROM}/{@code JOIN}/{@code UPDATE}/{@code INTO}/{@code TABLE}, le
 * tabelle di uno schema dopo {@code schema.}, le colonne di una tabella o di
 * un alias dopo {@code alias.}, le colonne delle tabelle dell'istruzione con
 * funzioni e parole chiave nelle espressioni, e altrimenti le parole chiave.
 *
 * <p>Analizza solo l'istruzione che contiene il cursore e non propone nulla
 * dentro stringhe, commenti o numeri. Il catalogo lo fornisce il chiamante
 * con un {@link CatalogView}.
 *
 * <p>Per i dialetti con una grammatica il contesto al cursore lo dà
 * {@link SqlAnalyzer}: capisce le sottoquery annidate, le CTE e le loro
 * colonne, le tabelle derivate e i blocchi procedurali. Per gli altri lo si
 * ricava dai token con le regole qui sotto.
 */
public final class SqlCompleter {
    private static final Pattern PLAIN_LOWER = Pattern.compile("[a-z_][a-z0-9_$]*");
    private static final Pattern PLAIN_UPPER = Pattern.compile("[A-Z_][A-Z0-9_$#]*");
    private static final Pattern PLAIN_ANY = Pattern.compile("[A-Za-z_][A-Za-z0-9_$]*");

    private static final Set<String> TABLE_KEYWORDS = Set.of("FROM", "JOIN", "UPDATE", "INTO", "TABLE");
    private static final Set<String> CLAUSE_KEYWORDS = Set.of("SELECT", "FROM", "JOIN", "WHERE", "ON", "BY",
            "HAVING", "SET", "VALUES", "LIMIT", "OFFSET", "INTO", "UPDATE", "RETURNING", "USING", "TABLE", "WITH",
            "UNION", "INTERSECT", "EXCEPT", "MINUS", "DELETE", "INSERT");
    private static final Set<String> COLUMN_CLAUSES = Set.of("SELECT", "WHERE", "ON", "BY", "HAVING", "SET",
            "RETURNING", "USING");
    private static final Set<String> REF_STOP = Set.of("WHERE", "ON", "USING", "JOIN", "LEFT", "RIGHT", "FULL",
            "INNER", "CROSS", "NATURAL", "OUTER", "GROUP", "ORDER", "HAVING", "LIMIT", "OFFSET", "UNION", "SET",
            "VALUES", "SELECT", "WINDOW", "FETCH", "FOR", "RETURNING", "INTERSECT", "EXCEPT", "MINUS");

    private static final List<String> KEYWORDS = List.of(
            "SELECT", "FROM", "WHERE", "GROUP BY", "ORDER BY", "HAVING", "LIMIT", "OFFSET", "JOIN", "LEFT JOIN",
            "RIGHT JOIN", "FULL JOIN", "INNER JOIN", "CROSS JOIN", "ON", "USING", "AS", "AND", "OR", "NOT", "NULL",
            "IS", "IN", "LIKE", "ILIKE", "BETWEEN", "EXISTS", "DISTINCT", "ALL", "ANY", "CASE", "WHEN", "THEN",
            "ELSE", "END", "ASC", "DESC", "NULLS FIRST", "NULLS LAST", "UNION", "UNION ALL", "INTERSECT", "EXCEPT",
            "INSERT INTO", "VALUES", "UPDATE", "SET", "DELETE FROM", "RETURNING", "WITH", "CREATE TABLE",
            "CREATE VIEW", "CREATE INDEX", "ALTER TABLE", "DROP TABLE", "TRUNCATE TABLE", "PRIMARY KEY",
            "FOREIGN KEY", "REFERENCES", "DEFAULT", "CHECK", "UNIQUE", "CONSTRAINT", "BEGIN", "COMMIT", "ROLLBACK",
            "TRUE", "FALSE", "OVER", "PARTITION BY", "EXPLAIN");

    private static final List<String> EXPRESSION_KEYWORDS = List.of(
            "AND", "OR", "NOT", "NULL", "IS", "IN", "LIKE", "ILIKE", "BETWEEN", "EXISTS", "DISTINCT", "CASE", "WHEN",
            "THEN", "ELSE", "END", "AS", "ASC", "DESC", "TRUE", "FALSE", "OVER", "PARTITION BY", "FROM", "WHERE",
            "GROUP BY", "ORDER BY", "HAVING", "LIMIT", "JOIN", "LEFT JOIN", "INNER JOIN", "ON", "UNION", "SELECT");

    private static final List<String[]> SNIPPETS = List.of(
            new String[] {"SELECT * FROM", "SELECT * FROM "},
            new String[] {"SELECT COUNT(*) FROM", "SELECT COUNT(*) FROM "},
            new String[] {"INSERT INTO ... VALUES", "INSERT INTO "},
            new String[] {"UPDATE ... SET ... WHERE", "UPDATE "});

    private static final Comparator<Completion.Kind> KIND_ORDER = Comparator.comparingInt(k -> switch (k) {
        case JOIN -> -1;
        case COLUMN -> 0;
        case TABLE -> 1;
        case VIEW -> 2;
        case SCHEMA -> 3;
        case FUNCTION -> 4;
        case KEYWORD -> 5;
        case SNIPPET -> 6;
    });

    private final List<SqlFunctions.Function> functions;

    /** Un completatore con le funzioni comuni: si può riusare e condividere. */
    public SqlCompleter() {
        this(java.util.Map.of());
    }

    /**
     * Un completatore che propone anche le funzioni tipiche di un dialetto.
     *
     * @param dialectFunctions nome e descrizione delle funzioni del dialetto,
     *     come le dà il plugin; vuota per le sole funzioni comuni
     * @see SqlFunctions#forDialect(java.util.Map)
     */
    public SqlCompleter(java.util.Map<String, String> dialectFunctions) {
        this.functions = SqlFunctions.forDialect(dialectFunctions);
    }

    /**
     * Una tabella nominata nell'istruzione, con il suo alias. Per una CTE o una
     * tabella derivata le colonne sono quelle note dal testo, più tutte quelle
     * delle sorgenti in {@code expands}.
     */
    private record SourceRef(String schema, String name, String alias, String aliasSql, TableReference.Kind kind,
            List<String> columns,
            List<SourceRef> expands) {
        boolean aliasQuoted() {
            return TableReference.aliasQuoted(aliasSql);
        }

        boolean known() {
            return !columns.isEmpty() || !expands.isEmpty();
        }

        String visibleName() {
            return alias != null ? alias : name;
        }

        static SourceRef of(TableReference t) {
            return new SourceRef(t.schema(), t.name(), t.alias(), t.aliasSql(), t.kind(), t.columns(),
                    t.expands().stream().map(SourceRef::of).toList());
        }
    }

    /** Che cosa si sta scrivendo al cursore. */
    private enum Context { TABLE, COLUMN, EXPRESSION, KEYWORD, START }

    /**
     * Le proposte per il cursore, già filtrate per la parola parziale e ordinate.
     *
     * @param text il testo dell'editor, anche con più istruzioni
     * @param caret la posizione del cursore, tra 0 e {@code text.length()}
     * @param flavor il dialetto
     * @param catalog il catalogo; {@link CatalogView#EMPTY} se non ce n'è uno
     * @return le proposte, vuote dentro stringhe, commenti e numeri
     */
    public List<Completion> complete(String text, int caret, SqlFlavor flavor, CatalogView catalog) {
        if (caret < 0 || caret > text.length()) {
            throw new IllegalArgumentException("Cursore fuori dal testo: " + caret);
        }
        List<Token> all = new SqlLexer(flavor).tokenize(text);
        String analysed = text;
        Token at = tokenAt(all, caret);
        String prefix;
        int replaceStart;
        int replaceEnd;
        boolean userQuoted = false;
        if (at != null && insideOpaque(at, caret, text)) {
            if (at.type() != TokenType.QUOTED_IDENTIFIER) {
                return List.of();
            }
            userQuoted = true;
            prefix = unquote(text.substring(at.start(), caret) + text.charAt(at.start()));
            replaceStart = at.start();
            replaceEnd = closed(at) ? at.end() : caret;
            if (!closed(at)) {
                // Un identificatore non chiuso arriva fino alla fine del testo: lo si
                // chiude al cursore per leggere il resto dell'istruzione.
                char open = text.charAt(at.start());
                char close = open == '[' ? ']' : open;
                analysed = text.substring(0, caret) + close + text.substring(caret);
                all = new SqlLexer(flavor).tokenize(analysed);
            }
        } else {
            replaceStart = caret;
            while (replaceStart > 0 && isWordChar(text.charAt(replaceStart - 1))) {
                replaceStart--;
            }
            replaceEnd = caret;
            while (replaceEnd < text.length() && isWordChar(text.charAt(replaceEnd))) {
                replaceEnd++;
            }
            prefix = text.substring(replaceStart, caret);
            if (!prefix.isEmpty() && Character.isDigit(prefix.charAt(0))) {
                return List.of();
            }
            if (replaceStart > 0 && text.charAt(replaceStart - 1) == ':'
                    && (replaceStart < 2 || text.charAt(replaceStart - 2) != ':')) {
                return List.of();
            }
            if (replaceStart > 0 && (text.charAt(replaceStart - 1) == '@' || text.charAt(replaceStart - 1) == '$')) {
                return List.of();
            }
        }
        List<Token> stmt = statement(all, replaceStart);
        List<Token> before = new ArrayList<>();
        List<Token> sig = new ArrayList<>();
        for (Token t : stmt) {
            if (!t.significant()) {
                continue;
            }
            sig.add(t);
            if (t.end() <= replaceStart) {
                before.add(t);
            }
        }
        Map<String, Completion> found = new LinkedHashMap<>();
        Quoting quoting = new Quoting(flavor, userQuoted);
        SqlAnalyzer analyzer = SqlAnalyzer.forFlavor(flavor);
        CompletionContext grammar = analyzer.hasGrammar()
                ? analyzer.analyze(analysed, caret).completion()
                : CompletionContext.UNKNOWN;
        if (grammar.kind() == CompletionContext.Kind.NONE) {
            return List.of();
        }
        if (grammar.kind() != CompletionContext.Kind.UNKNOWN) {
            fromGrammar(found, grammar, before, catalog, quoting, userQuoted, prefix, replaceStart, replaceEnd);
            return filterAndSort(found.values(), prefix);
        }
        List<SourceRef> sources = sources(sig, replaceStart, replaceEnd);
        int n = before.size();
        if (n >= 2 && before.get(n - 1).text().equals(".") && isName(before.get(n - 2))) {
            Token qualifier = before.get(n - 2);
            String outer = n >= 4 && before.get(n - 3).text().equals(".") && isName(before.get(n - 4))
                    ? name(before.get(n - 4))
                    : null;
            boolean tableContext = n >= 3 && isTableKeyword(before.get(n - 3));
            qualified(found, catalog, sources, outer, name(qualifier), qualifier.type() == TokenType.QUOTED_IDENTIFIER,
                    tableContext, quoting, replaceStart, replaceEnd);
        } else {
            Context context = context(before);
            Casing casing = Casing.of(prefix);
            switch (context) {
                case TABLE -> {
                    if (!userQuoted && upper(before.getLast()).equals("JOIN") && !hasCteDeclaration(before)) {
                        addJoins(found, catalog, sources, List.of(), quoting, replaceStart, replaceEnd);
                    }
                    addTables(found, catalog, null, quoting, replaceStart, replaceEnd);
                    for (String schema : catalog.schemas()) {
                        add(found, new Completion(schema, quoting.quote(schema), Completion.Kind.SCHEMA, "schema",
                                replaceStart, replaceEnd));
                    }
                }
                case COLUMN -> {
                    addSourceColumns(found, catalog, sources, quoting, replaceStart, replaceEnd);
                    if (!userQuoted) {
                        addFunctions(found, casing, replaceStart, replaceEnd);
                        addKeywords(found, EXPRESSION_KEYWORDS, casing, replaceStart, replaceEnd);
                    }
                }
                case EXPRESSION -> {
                    if (!userQuoted) {
                        addFunctions(found, casing, replaceStart, replaceEnd);
                        addKeywords(found, EXPRESSION_KEYWORDS, casing, replaceStart, replaceEnd);
                    }
                }
                case START -> {
                    if (!userQuoted) {
                        addKeywords(found, KEYWORDS, casing, replaceStart, replaceEnd);
                        for (String[] s : SNIPPETS) {
                            add(found, new Completion(s[0], casing.apply(s[1]), Completion.Kind.SNIPPET,
                                    "modello", replaceStart, replaceEnd));
                        }
                    }
                }
                case KEYWORD -> {
                    if (!userQuoted) {
                        addKeywords(found, KEYWORDS, casing, replaceStart, replaceEnd);
                    }
                }
            }
        }
        return filterAndSort(found.values(), prefix);
    }

    // --- Contesto dalla grammatica ---------------------------------------------------------------

    /** Le proposte per il contesto che dà l'analizzatore del dialetto. */
    private void fromGrammar(Map<String, Completion> found, CompletionContext context, List<Token> before,
            CatalogView catalog, Quoting quoting, boolean userQuoted, String prefix, int start, int end) {
        List<SourceRef> visible = new ArrayList<>();
        List<SourceRef> innermost = List.of();
        for (List<TableReference> scope : context.scopes()) {
            List<SourceRef> refs = scope.stream().map(SourceRef::of).toList();
            if (innermost.isEmpty()) {
                innermost = refs;
            }
            visible.addAll(refs);
        }
        Casing casing = Casing.of(prefix);
        List<String> qualifier = context.qualifier();
        switch (context.kind()) {
            case TABLE, COLUMN -> {
                boolean table = context.kind() == CompletionContext.Kind.TABLE;
                if (qualifier.size() > 2) {
                    return;
                }
                if (!qualifier.isEmpty()) {
                    String outer = qualifier.size() == 2 ? qualifier.getFirst() : null;
                    int qualifierIndex = before.size() - 2;
                    boolean quoted = qualifierIndex >= 0
                            && before.get(qualifierIndex).type() == TokenType.QUOTED_IDENTIFIER;
                    qualified(found, catalog, table ? List.of() : visible, outer, qualifier.getLast(), quoted, table,
                            quoting, start, end);
                } else if (table) {
                    if (!userQuoted && !before.isEmpty() && upper(before.getLast()).equals("JOIN")) {
                        addJoins(found, catalog, innermost, context.ctes(), quoting, start, end);
                    }
                    for (TableReference cte : context.ctes()) {
                        add(found, new Completion(cte.name(), quoting.quote(cte.name()), Completion.Kind.TABLE, "CTE",
                                start, end));
                    }
                    addTables(found, catalog, null, quoting, start, end);
                    for (String schema : catalog.schemas()) {
                        add(found, new Completion(schema, quoting.quote(schema), Completion.Kind.SCHEMA, "schema",
                                start, end));
                    }
                } else {
                    addSourceColumns(found, catalog, innermost, quoting, start, end);
                    if (!userQuoted) {
                        addFunctions(found, casing, start, end);
                        addKeywords(found, EXPRESSION_KEYWORDS, casing, start, end);
                    }
                }
            }
            case FUNCTION -> {
                if (!userQuoted) {
                    addFunctions(found, casing, start, end);
                    addKeywords(found, EXPRESSION_KEYWORDS, casing, start, end);
                }
            }
            case START -> {
                if (!userQuoted) {
                    addKeywords(found, KEYWORDS, casing, start, end);
                    for (String[] snippet : SNIPPETS) {
                        add(found, new Completion(snippet[0], casing.apply(snippet[1]), Completion.Kind.SNIPPET,
                                "modello", start, end));
                    }
                }
            }
            case KEYWORD, NEW_NAME -> {
                if (!userQuoted) {
                    addKeywords(found, expectedKeywords(context), casing, start, end);
                }
            }
            default -> {
            }
        }
    }

    /**
     * Le parole chiave che la grammatica accetta al cursore: quelle dell'elenco
     * che cominciano con una parola attesa ({@code GROUP} dà {@code GROUP BY}),
     * più le attese che l'elenco non ha. Senza attese, l'elenco intero.
     */
    private static List<String> expectedKeywords(CompletionContext context) {
        List<String> expected = context.keywords();
        if (expected.isEmpty()) {
            return context.kind() == CompletionContext.Kind.KEYWORD ? KEYWORDS : List.of();
        }
        Set<String> covered = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (String k : KEYWORDS) {
            String first = k.split(" ")[0];
            if (expected.contains(first)) {
                out.add(k);
                covered.add(first);
            }
        }
        for (String k : expected) {
            if (!covered.contains(k)) {
                out.add(k);
            }
        }
        return out;
    }

    // --- Testo al cursore ------------------------------------------------------------------------

    private static Token tokenAt(List<Token> tokens, int caret) {
        for (Token t : tokens) {
            if (t.start() < caret && caret <= t.end()) {
                return t;
            }
        }
        return null;
    }

    /** Vero se il cursore sta dentro una stringa, un commento o un identificatore tra virgolette. */
    private static boolean insideOpaque(Token t, int caret, String text) {
        return switch (t.type()) {
            case COMMENT -> t.text().startsWith("--") || caret < t.end() || !t.text().endsWith("*/")
                    || t.text().length() < 4;
            case STRING, QUOTED_IDENTIFIER -> caret < t.end() || !closed(t);
            default -> false;
        };
    }

    /** Vero se una stringa o un identificatore tra virgolette ha la sua chiusura. */
    private static boolean closed(Token t) {
        String s = t.text();
        char first = s.charAt(0);
        if (first == '$') {
            int tagEnd = s.indexOf('$', 1);
            String tag = s.substring(0, tagEnd + 1);
            return s.length() >= 2 * tag.length() && s.endsWith(tag);
        }
        if ((first == 'q' || first == 'Q') && s.length() > 2 && s.charAt(1) == '\'') {
            return s.length() >= 5 && s.endsWith("'");
        }
        if (first != '\'' && first != '"' && first != '`' && first != '[' && s.length() > 1) {
            first = s.charAt(1);
            s = s.substring(1);
        }
        char close = first == '[' ? ']' : first;
        if (s.length() < 2 || s.charAt(s.length() - 1) != close) {
            return false;
        }
        if (first == '[') {
            return true;
        }
        int quotes = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == close) {
                quotes++;
            }
        }
        return quotes % 2 == 0;
    }

    /** I token dell'istruzione che contiene la posizione, tra due punti e virgola o terminatori. */
    private static List<Token> statement(List<Token> tokens, int pos) {
        int from = 0;
        int to = tokens.size();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            boolean terminator = t.type() == TokenType.SEMICOLON || t.type() == TokenType.SLASH_TERMINATOR;
            if (!terminator) {
                continue;
            }
            if (t.end() <= pos) {
                from = i + 1;
            } else {
                to = i;
                break;
            }
        }
        return tokens.subList(from, to);
    }

    // --- Contesto ---------------------------------------------------------------------------------

    private static Context context(List<Token> before) {
        if (before.isEmpty()) {
            return Context.START;
        }
        Token last = before.getLast();
        if (isTableKeyword(last)) {
            return Context.TABLE;
        }
        int depth = 0;
        for (int i = before.size() - 1; i >= 0; i--) {
            Token t = before.get(i);
            if (t.text().equals(")")) {
                depth++;
                continue;
            }
            if (t.text().equals("(")) {
                if (depth > 0) {
                    depth--;
                } else if (insertColumnList(before, i)) {
                    return Context.COLUMN;
                }
                continue;
            }
            if (depth > 0 || t.type() != TokenType.KEYWORD) {
                continue;
            }
            String w = upper(t);
            if (!CLAUSE_KEYWORDS.contains(w)) {
                continue;
            }
            if (w.equals("FROM") || w.equals("JOIN")) {
                return last.text().equals(",") && w.equals("FROM") ? Context.TABLE : Context.KEYWORD;
            }
            if (COLUMN_CLAUSES.contains(w)) {
                return Context.COLUMN;
            }
            if (w.equals("VALUES") || w.equals("LIMIT") || w.equals("OFFSET")) {
                return Context.EXPRESSION;
            }
            return Context.KEYWORD;
        }
        return Context.KEYWORD;
    }

    /** Vero se la parentesi in {@code open} apre l'elenco di colonne di {@code INSERT INTO [schema.]tabella (}. */
    private static boolean insertColumnList(List<Token> before, int open) {
        int i = open - 1;
        if (i < 0 || !isName(before.get(i))) {
            return false;
        }
        if (i >= 2 && before.get(i - 1).text().equals(".") && isName(before.get(i - 2))) {
            i -= 2;
        }
        Token into = i >= 1 ? before.get(i - 1) : null;
        return into != null && into.type() == TokenType.KEYWORD && upper(into).equals("INTO");
    }

    private static boolean isTableKeyword(Token t) {
        return t.type() == TokenType.KEYWORD && TABLE_KEYWORDS.contains(upper(t));
    }

    /** Senza l'ambito della grammatica, un probabile WITH rende incerta l'origine delle chiavi. */
    private static boolean hasCteDeclaration(List<Token> tokens) {
        for (int i = 0; i + 2 < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.type() != TokenType.KEYWORD || !upper(token).equals("WITH")) {
                continue;
            }
            int name = upper(tokens.get(i + 1)).equals("RECURSIVE") ? i + 2 : i + 1;
            if (name + 1 < tokens.size() && isName(tokens.get(name))) {
                String next = upper(tokens.get(name + 1));
                if (next.equals("AS") || next.equals("(")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Le tabelle nominate dopo FROM, JOIN, UPDATE e INTO, con i loro alias, in tutta l'istruzione. */
    private static List<SourceRef> sources(List<Token> sig, int skipStart, int skipEnd) {
        List<Token> tokens = new ArrayList<>();
        for (Token t : sig) {
            if (t.end() <= skipStart || t.start() >= skipEnd) {
                tokens.add(t);
            }
        }
        List<SourceRef> refs = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.type() != TokenType.KEYWORD) {
                continue;
            }
            String w = upper(t);
            if (!(w.equals("FROM") || w.equals("JOIN") || w.equals("UPDATE") || w.equals("INTO"))) {
                continue;
            }
            int j = i + 1;
            while (true) {
                int next = parseRef(tokens, j, refs);
                if (next < 0) {
                    break;
                }
                j = next;
                if (w.equals("FROM") && j < tokens.size() && tokens.get(j).text().equals(",")) {
                    j++;
                    continue;
                }
                break;
            }
        }
        return refs;
    }

    /** Legge {@code [schema.]nome [[AS] alias]} da {@code j}; restituisce l'indice dopo, o -1. */
    private static int parseRef(List<Token> tokens, int j, List<SourceRef> refs) {
        if (j >= tokens.size() || !isName(tokens.get(j)) || isStop(tokens.get(j))) {
            return -1;
        }
        String schema = null;
        String name = name(tokens.get(j));
        j++;
        if (j + 1 < tokens.size() && tokens.get(j).text().equals(".") && isName(tokens.get(j + 1))) {
            schema = name;
            name = name(tokens.get(j + 1));
            j += 2;
        }
        Token alias = null;
        if (j < tokens.size() && tokens.get(j).type() == TokenType.KEYWORD && upper(tokens.get(j)).equals("AS")) {
            if (j + 1 < tokens.size() && isName(tokens.get(j + 1))) {
                alias = tokens.get(j + 1);
                j += 2;
            } else {
                j++;
            }
        } else if (j < tokens.size() && (tokens.get(j).type() == TokenType.IDENTIFIER
                || tokens.get(j).type() == TokenType.QUOTED_IDENTIFIER)) {
            alias = tokens.get(j);
            j++;
        }
        refs.add(new SourceRef(schema, name, alias == null ? null : name(alias),
                alias == null ? null : alias.text(), TableReference.Kind.TABLE, List.of(), List.of()));
        return j;
    }

    private static boolean isStop(Token t) {
        return t.type() == TokenType.KEYWORD && REF_STOP.contains(upper(t));
    }

    // --- Proposte ---------------------------------------------------------------------------------

    private static void qualified(Map<String, Completion> found, CatalogView catalog, List<SourceRef> sources,
            String outer, String qualifier, boolean qualifierQuoted, boolean tableContext, Quoting quoting,
            int start, int end) {
        if (outer != null) {
            TableRef table = findTable(catalog, outer, qualifier);
            if (table != null) {
                addColumns(found, catalog, table, quoting, start, end);
            }
            return;
        }
        String schema = findSchema(catalog, qualifier);
        if (tableContext && schema != null) {
            addTables(found, catalog, schema, quoting, start, end);
            return;
        }
        SourceRef source = resolve(sources, qualifier, qualifierQuoted, quoting.flavor());
        if (source != null && source.known()) {
            addKnownColumns(found, catalog, source, quoting, start, end, new HashSet<>());
            return;
        }
        if (source != null) {
            TableRef table = findTable(catalog, source.schema(), source.name());
            if (table == null) {
                table = new TableRef(source.schema(), source.name(), TableRef.Kind.TABLE);
            }
            addColumns(found, catalog, table, quoting, start, end);
            return;
        }
        if (schema != null) {
            addTables(found, catalog, schema, quoting, start, end);
            return;
        }
        TableRef table = findTable(catalog, null, qualifier);
        if (table != null) {
            addColumns(found, catalog, table, quoting, start, end);
        }
    }

    /** L'alias o il nome di tabella dell'istruzione; prima gli alias, poi i nomi. */
    private static SourceRef resolve(List<SourceRef> sources, String qualifier, boolean quoted, SqlFlavor flavor) {
        boolean postgres = SqlFlavor.POSTGRESQL.name().equals(flavor.name());
        String storedQualifier = postgres ? IdentifierCase.LOWER.stored(qualifier, quoted).orElseThrow() : qualifier;
        for (SourceRef s : sources) {
            if (s.alias() == null) {
                continue;
            }
            boolean matches = postgres
                    ? IdentifierCase.LOWER.stored(s.alias(), s.aliasQuoted()).orElseThrow().equals(storedQualifier)
                    : s.alias().equalsIgnoreCase(qualifier);
            if (matches) {
                return s;
            }
        }
        for (SourceRef s : sources) {
            if (s.name().equalsIgnoreCase(qualifier)) {
                return s;
            }
        }
        return null;
    }

    private static String findSchema(CatalogView catalog, String name) {
        String match = null;
        for (String s : catalog.schemas()) {
            if (s.equals(name)) {
                return s;
            }
            if (match == null && s.equalsIgnoreCase(name)) {
                match = s;
            }
        }
        return match;
    }

    private static TableRef findTable(CatalogView catalog, String schema, String name) {
        String resolvedSchema = schema == null ? null : findSchema(catalog, schema);
        if (schema != null && resolvedSchema == null) {
            resolvedSchema = schema;
        }
        TableRef match = null;
        for (TableRef t : catalog.tables(resolvedSchema)) {
            if (t.name().equals(name)) {
                return t;
            }
            if (match == null && t.name().equalsIgnoreCase(name)) {
                match = t;
            }
        }
        return match;
    }

    private static void addSourceColumns(Map<String, Completion> found, CatalogView catalog, List<SourceRef> sources,
            Quoting quoting, int start, int end) {
        Set<String> seen = new HashSet<>();
        for (SourceRef s : sources) {
            if (s.known()) {
                addKnownColumns(found, catalog, s, quoting, start, end, new HashSet<>());
                continue;
            }
            TableRef table = findTable(catalog, s.schema(), s.name());
            if (table == null || !seen.add(table.schema() + "." + table.name())) {
                continue;
            }
            addColumns(found, catalog, table, quoting, start, end);
        }
    }

    /** Le colonne di una CTE o di una tabella derivata: quelle scritte e quelle delle sorgenti di {@code *}. */
    private static void addKnownColumns(Map<String, Completion> found, CatalogView catalog, SourceRef source,
            Quoting quoting, int start, int end, Set<SourceRef> seen) {
        if (!seen.add(source)) {
            return;
        }
        String detail = source.visibleName() == null || source.visibleName().isEmpty() ? "" : source.visibleName();
        for (String c : source.columns()) {
            add(found, new Completion(c, quoting.quote(c), Completion.Kind.COLUMN, detail, start, end));
        }
        for (SourceRef s : source.expands()) {
            if (s.known()) {
                addKnownColumns(found, catalog, s, quoting, start, end, seen);
            } else {
                TableRef table = findTable(catalog, s.schema(), s.name());
                if (table != null) {
                    addColumns(found, catalog, table, quoting, start, end);
                }
            }
        }
    }

    private static void addColumns(Map<String, Completion> found, CatalogView catalog, TableRef table,
            Quoting quoting, int start, int end) {
        for (ColumnRef c : catalog.columns(table)) {
            String type = c.type() == null ? "" : c.type();
            String detail = type.isEmpty() ? table.name() : type + " · " + table.name();
            String note = note(catalog, table, c.name());
            add(found, new Completion(c.name(), quoting.quote(c.name()), Completion.Kind.COLUMN,
                    withNote(detail, note), start, end, note));
        }
    }

    private static void addTables(Map<String, Completion> found, CatalogView catalog, String schema, Quoting quoting,
            int start, int end) {
        for (TableRef t : catalog.tables(schema)) {
            Completion.Kind kind = t.kind() == TableRef.Kind.VIEW ? Completion.Kind.VIEW : Completion.Kind.TABLE;
            String detail = (t.kind() == TableRef.Kind.VIEW ? "vista" : "tabella")
                    + (t.schema() == null ? "" : " · " + t.schema());
            String note = note(catalog, t, null);
            add(found, new Completion(t.name(), quoting.quote(t.name()), kind, withNote(detail, note), start, end,
                    note));
        }
    }

    private void addFunctions(Map<String, Completion> found, Casing casing, int start, int end) {
        for (SqlFunctions.Function f : functions) {
            add(found, new Completion(f.name(), casing.apply(f.insertText()), Completion.Kind.FUNCTION, f.detail(),
                    start, end));
        }
    }

    /**
     * Le tabelle legate da una chiave esterna a quelle già nominate, con la
     * condizione: {@code ordini o ON o.cliente_id = c.id}. Valgono le chiavi in
     * entrambi i versi: dalla tabella nominata verso un'altra e da un'altra
     * verso quella nominata.
     */
    private static void addJoins(Map<String, Completion> found, CatalogView catalog, List<SourceRef> sources,
            List<TableReference> ctes, Quoting quoting, int start, int end) {
        boolean caseSensitive = catalog.namesDifferByCase();
        Set<String> used = new HashSet<>();
        for (SourceRef s : sources) {
            used.add((s.alias() != null ? s.alias() : s.name()).toLowerCase(Locale.ROOT));
        }
        for (SourceRef s : sources) {
            if (s.kind() != TableReference.Kind.TABLE) {
                continue;
            }
            TableRef table = findTable(catalog, s.schema(), s.name());
            if (table == null) {
                continue;
            }
            String sourceName = s.aliasSql() != null ? s.aliasSql() : quoting.quote(s.visibleName());
            for (ForeignKeyRef fk : catalog.foreignKeys(table)) {
                String schema = fk.refSchema() == null ? table.schema() : fk.refSchema();
                // La chiave ha già il nome del catalogo, con le maiuscole che distinguono la tabella.
                TableRef target = caseSensitive ? null : findTable(catalog, schema, fk.refTable());
                if (target == null) {
                    target = new TableRef(schema, fk.refTable(), TableRef.Kind.TABLE);
                }
                addJoin(found, table, target, s.schema(), sourceName, fk.refColumns(), fk.columns(), true, used,
                        ctes, quoting, start, end, caseSensitive);
            }
            for (TableRef other : catalog.tables(table.schema())) {
                for (ForeignKeyRef fk : catalog.foreignKeys(other)) {
                    // Senza schema la tabella sta dove sta l'altra: un nome diverso è un altro database.
                    String here = table.schema() == null ? other.schema() : table.schema();
                    boolean sameSchema = fk.refSchema() == null || sameCatalogName(fk.refSchema(), here, caseSensitive);
                    if (sameSchema && sameCatalogName(fk.refTable(), table.name(), caseSensitive)) {
                        addJoin(found, table, other, s.schema(), sourceName, fk.columns(), fk.refColumns(), false,
                                used, ctes, quoting, start, end, caseSensitive);
                    }
                }
            }
        }
    }

    private static boolean sameCatalogName(String catalogName, String other, boolean caseSensitive) {
        return caseSensitive ? catalogName.equals(other) : catalogName.equalsIgnoreCase(other);
    }

    /**
     * Una proposta di JOIN: {@code target alias ON alias.targetColumns = source.sourceColumns}.
     *
     * @param targetFirst vero se la chiave punta a {@code target}. La colonna puntata sta a sinistra: SQLite
     *     confronta con la collazione di quella, la stessa con cui controlla la chiave
     * @param written lo schema scritto davanti alla tabella di partenza, o {@code null}: se c'è, il solo nome
     *     dell'altra può essere una tabella omonima di un altro schema, anche se le due stanno insieme
     */
    private static void addJoin(Map<String, Completion> found, TableRef source, TableRef target, String written,
            String sourceName, List<String> targetColumns, List<String> sourceColumns,
            boolean targetFirst, Set<String> used, List<TableReference> ctes, Quoting quoting, int start, int end,
            boolean caseSensitive) {
        if (targetColumns.isEmpty()) {
            return;
        }
        // Dove il catalogo non dice lo schema, l'altra tabella sta in quello scritto.
        String home = target.schema() != null ? target.schema() : written;
        boolean shadowed = ctes.stream().anyMatch(cte -> cte.name().equalsIgnoreCase(target.name()));
        if (shadowed && home == null) {
            return;
        }
        String alias = alias(target.name(), new HashSet<>(used));
        boolean otherSchema = target.schema() != null && !sameCatalogName(target.schema(), source.schema(), caseSensitive);
        String qualifier = home != null && (otherSchema || written != null || shadowed) ? quoting.quote(home) + "." : "";
        StringBuilder sb = new StringBuilder();
        sb.append(quoting.quote(target.name())).append(' ').append(alias).append(" ON ");
        for (int i = 0; i < targetColumns.size(); i++) {
            if (i > 0) {
                sb.append(" AND ");
            }
            String theirs = alias + "." + quoting.quote(targetColumns.get(i));
            String ours = sourceName + "." + quoting.quote(sourceColumns.get(i));
            sb.append(targetFirst ? theirs + " = " + ours : ours + " = " + theirs);
        }
        // L'etichetta comincia con il nome della tabella, così la parola scritta la filtra.
        String label = sb.toString();
        String detail = "join · " + source.name();
        if (shadowed) {
            detail += " · " + qualifier + quoting.quote(target.name());
        }
        add(found, new Completion(label, qualifier + label, Completion.Kind.JOIN, detail, start, end));
    }

    /** Un alias breve e libero: le iniziali delle parti del nome, con un numero se serve. */
    static String alias(String table, Set<String> used) {
        StringBuilder initials = new StringBuilder();
        for (String part : table.split("[_\\s.$#]+")) {
            if (!part.isEmpty() && Character.isLetter(part.charAt(0))) {
                initials.append(Character.toLowerCase(part.charAt(0)));
            }
        }
        String base = initials.isEmpty() ? "t" : initials.toString();
        String candidate = base;
        int n = 1;
        while (used.contains(candidate) || SqlKeywords.isReservedAlias(candidate)) {
            n++;
            candidate = base + n;
        }
        used.add(candidate);
        return candidate;
    }

    private static void addKeywords(Map<String, Completion> found, List<String> keywords, Casing casing, int start,
            int end) {
        for (String k : keywords) {
            add(found, new Completion(k, casing.apply(k), Completion.Kind.KEYWORD, "", start, end));
        }
    }

    /** I caratteri al massimo della nota nel dettaglio di una proposta; tutta si legge nel suggerimento. */
    static final int NOTE_SUMMARY_CHARS = 48;

    /** La nota del catalogo; un catalogo che sbaglia non ferma il completamento. */
    private static String note(CatalogView catalog, TableRef table, String column) {
        try {
            String n = catalog.note(table, column);
            return n == null ? "" : n.strip();
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** Il dettaglio con la prima riga della nota in fondo, senza i segni del Markdown e accorciata. */
    static String withNote(String detail, String note) {
        if (note == null || note.isBlank()) {
            return detail;
        }
        String first = note.strip().lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst().orElse("")
                .replaceAll("^#+\\s*|^[-*>]\\s+", "").replaceAll("[*_`]", "");
        if (first.length() > NOTE_SUMMARY_CHARS) {
            first = first.substring(0, NOTE_SUMMARY_CHARS - 1).strip() + "…";
        }
        return detail.isEmpty() ? first : detail + " — " + first;
    }

    private static void add(Map<String, Completion> found, Completion c) {
        found.putIfAbsent(c.kind() + "\u0000" + c.label(), c);
    }

    private static List<Completion> filterAndSort(Iterable<Completion> all, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<Completion> out = new ArrayList<>();
        for (Completion c : all) {
            if (c.label().toLowerCase(Locale.ROOT).startsWith(lower)) {
                out.add(c);
            }
        }
        out.sort(Comparator.<Completion>comparingInt(c -> rank(c, prefix))
                .thenComparing(Completion::kind, KIND_ORDER)
                .thenComparing(c -> c.label().toLowerCase(Locale.ROOT))
                .thenComparing(Completion::label));
        return out;
    }

    /** 0 per la parola identica, 1 per il prefisso con le stesse maiuscole, 2 per il resto. */
    private static int rank(Completion c, String prefix) {
        if (prefix.isEmpty()) {
            return 2;
        }
        if (c.label().equalsIgnoreCase(prefix)) {
            return 0;
        }
        return c.label().startsWith(prefix) ? 1 : 2;
    }

    // --- Nomi -------------------------------------------------------------------------------------

    /** Il caso delle parole chiave da inserire, preso da ciò che l'utente sta scrivendo. */
    private enum Casing {
        UPPER, LOWER;

        static Casing of(String prefix) {
            boolean letters = false;
            for (int i = 0; i < prefix.length(); i++) {
                char c = prefix.charAt(i);
                if (Character.isUpperCase(c)) {
                    return UPPER;
                }
                letters |= Character.isLetter(c);
            }
            return letters ? LOWER : UPPER;
        }

        String apply(String s) {
            return this == LOWER ? s.toLowerCase(Locale.ROOT) : s;
        }
    }

    /** Decide quando un nome va tra virgolette e con quali. */
    private record Quoting(SqlFlavor flavor, boolean always) {
        String quote(String name) {
            if (!always && !needsQuotes(name)) {
                return name;
            }
            if (flavor.backtickIdentifiers()) {
                return "`" + name.replace("`", "``") + "`";
            }
            return "\"" + name.replace("\"", "\"\"") + "\"";
        }

        private boolean needsQuotes(String name) {
            boolean plain;
            if (flavor.backtickIdentifiers()) {
                // MySQL e SQLite non distinguono le maiuscole nei nomi non quotati.
                plain = PLAIN_ANY.matcher(name).matches();
            } else if (flavor.qQuotes()) {
                // Oracle porta in maiuscolo i nomi non quotati.
                plain = PLAIN_UPPER.matcher(name).matches();
            } else {
                // Lo standard e PostgreSQL li portano in minuscolo.
                plain = PLAIN_LOWER.matcher(name).matches();
            }
            return !plain || SqlKeywords.isKeyword(name) || SqlKeywords.isServerValue(name, flavor);
        }
    }

    private static boolean isName(Token t) {
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER
                || t.type() == TokenType.KEYWORD;
    }

    private static String name(Token t) {
        return t.type() == TokenType.QUOTED_IDENTIFIER ? unquote(t.text()) : t.text();
    }

    private static String unquote(String quoted) {
        if (quoted.length() < 2) {
            return quoted;
        }
        char open = quoted.charAt(0);
        if (open == '[') {
            return quoted.substring(1, quoted.length() - 1);
        }
        if (open != '"' && open != '`') {
            return quoted;
        }
        int end = quoted.endsWith(String.valueOf(open)) ? quoted.length() - 1 : quoted.length();
        String inner = quoted.substring(1, end);
        return inner.replace(String.valueOf(open) + open, String.valueOf(open));
    }

    private static String upper(Token t) {
        return t.text().toUpperCase(Locale.ROOT);
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }
}
