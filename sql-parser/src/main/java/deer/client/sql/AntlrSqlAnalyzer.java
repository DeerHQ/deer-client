package deer.client.sql;

import deer.client.sql.grammar.OracleLexer;
import deer.client.sql.grammar.OracleParser;
import deer.client.sql.grammar.PostgresqlLexer;
import deer.client.sql.grammar.PostgresqlParser;
import deer.client.sql.grammar.SqliteLexer;
import deer.client.sql.grammar.SqliteParser;
import java.nio.CharBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.CodePointBuffer;
import org.antlr.v4.runtime.CodePointCharStream;
import org.antlr.v4.runtime.CommonToken;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.Lexer;
import org.antlr.v4.runtime.ListTokenSource;
import org.antlr.v4.runtime.Parser;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.TokenSource;
import org.antlr.v4.runtime.TokenStream;
import org.antlr.v4.runtime.Vocabulary;
import org.antlr.v4.runtime.misc.Pair;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;

/**
 * L'analizzatore dei dialetti con una grammatica ANTLR4, e la scelta
 * dell'analizzatore per dialetto.
 *
 * <p>Per ogni chiamata: si trova l'istruzione sotto il cursore con
 * {@link SqlScriptSplitter}; il {@link CaretAutomaton} dice che cosa la
 * grammatica accetta al cursore; poi si analizza l'istruzione intera, con un
 * identificatore segnaposto al cursore dove la grammatica ne accetta uno, e
 * dall'albero si ricavano le tabelle, gli alias, le CTE e le sorgenti visibili.
 */
final class AntlrSqlAnalyzer implements SqlAnalyzer {
    private static final Map<String, SqlAnalyzer> BY_NAME = new ConcurrentHashMap<>();
    private static final Pattern KEYWORD_LITERAL = Pattern.compile("'[a-z_]+'");

    /** Le regole in cui l'automa non entra al cursore: dicono che genere di nome si scrive. */
    private static final Set<String> PREFERRED = Set.of("identifier", "tableName", "columnRef", "columnName",
            "functionName", "aliasName", "newName", "newTableName", "newColumnName", "cteName");
    private static final Set<String> NEW_NAMES = Set.of("newName", "newTableName", "newColumnName", "cteName");
    private static final Set<String> SCOPES = Set.of("querySpecification", "updateStatement", "deleteStatement",
            "mergeStatement", "insertColumns", "onConflictClause", "returningClause", "createIndex", "alterStatement",
            "orderByClause");

    static SqlAnalyzer forFlavor(SqlFlavor flavor) {
        return BY_NAME.computeIfAbsent(flavor.name(), name -> switch (name) {
            case "postgresql" -> new AntlrSqlAnalyzer(flavor, new Grammar(PostgresqlLexer::new, PostgresqlParser::new,
                    p -> ((PostgresqlParser) p).script()));
            case "oracle" -> new AntlrSqlAnalyzer(flavor, new Grammar(OracleLexer::new, OracleParser::new,
                    p -> ((OracleParser) p).script()));
            case "sqlite" -> new AntlrSqlAnalyzer(flavor, new Grammar(SqliteLexer::new, SqliteParser::new,
                    p -> ((SqliteParser) p).script()));
            default -> new LexerSqlAnalyzer(flavor);
        });
    }

    /** Le classi generate di un dialetto. */
    record Grammar(Function<CharStream, Lexer> lexer, Function<TokenStream, Parser> parser,
            Function<Parser, ParserRuleContext> root) {}

    final Grammar grammar;
    final SqlScriptSplitter splitter;
    final SqlFlavor flavor;
    final String[] ruleNames;
    final Vocabulary vocabulary;
    private final CaretAutomaton automaton;
    private final int scriptRule;
    private final int identifierType;
    private final int fromType;
    private final int openParenType;
    private final int closeParenType;
    private final Set<Integer> nameTypes = new HashSet<>();
    private final Set<Integer> opaqueTypes = new HashSet<>();
    private final Set<Integer> endTypes = new HashSet<>();

    private AntlrSqlAnalyzer(SqlFlavor flavor, Grammar grammar) {
        this.grammar = grammar;
        this.flavor = flavor;
        this.splitter = new SqlScriptSplitter(flavor);
        Parser probe = grammar.parser().apply(new CommonTokenStream(new ListTokenSource(List.of())));
        this.ruleNames = probe.getRuleNames();
        this.vocabulary = probe.getVocabulary();
        Map<String, Integer> rules = probe.getRuleIndexMap();
        Set<Integer> preferred = new HashSet<>();
        for (String r : PREFERRED) {
            preferred.add(rules.get(r));
        }
        this.automaton = new CaretAutomaton(probe.getATN(), preferred);
        this.scriptRule = rules.get("script");
        this.identifierType = probe.getTokenType("IDENTIFIER");
        this.fromType = probe.getTokenType("FROM");
        this.openParenType = probe.getTokenType("LPAREN");
        this.closeParenType = probe.getTokenType("RPAREN");
        for (int t = 1; t <= vocabulary.getMaxTokenType(); t++) {
            String symbolic = vocabulary.getSymbolicName(t);
            if (symbolic == null) {
                continue;
            }
            switch (symbolic) {
                case "IDENTIFIER", "QUOTED_IDENTIFIER", "BRACKET_IDENTIFIER", "BACKTICK_IDENTIFIER" -> nameTypes.add(t);
                case "STRING", "DOLLAR_STRING", "Q_STRING", "NUMBER", "LINE_COMMENT", "BLOCK_COMMENT" ->
                        opaqueTypes.add(t);
                case "SEMI", "SLASH_TERMINATOR" -> endTypes.add(t);
                default -> {
                    if (isKeyword(t)) {
                        nameTypes.add(t);
                    }
                }
            }
        }
    }

    @Override
    public boolean hasGrammar() {
        return true;
    }

    @Override
    public ScriptFacts facts(String script) {
        return new GrammarFacts(this).collect(script);
    }

    /**
     * Il testo per il lexer, un {@code char} per volta: così le posizioni dei token sono quelle
     * dell'editor e dello script. {@code CharStreams.fromString} conta i punti di codice, e dopo
     * un'emoji ogni posizione cade un posto prima.
     */
    static CharStream characters(String text) {
        return CodePointCharStream.fromBuffer(CodePointBuffer.withChars(CharBuffer.wrap(text.toCharArray())));
    }

    private boolean isKeyword(int type) {
        String literal = vocabulary.getLiteralName(type);
        return literal != null && KEYWORD_LITERAL.matcher(literal).matches();
    }

    @Override
    public SqlAnalysis analyze(String script, int caret) {
        if (caret < 0 || caret > script.length()) {
            throw new IllegalArgumentException("Cursore fuori dal testo: " + caret);
        }
        SqlStatement region = region(script, caret);
        int offset = region.start();
        String text = script.substring(offset, Math.max(region.end(), caret));
        int local = caret - offset;

        Lexer lexer = grammar.lexer().apply(characters(text));
        lexer.removeErrorListeners();
        List<Token> before = new ArrayList<>();
        List<Token> after = new ArrayList<>();
        Token word = null;
        boolean opaque = false;
        for (Token t = lexer.nextToken(); t.getType() != Token.EOF; t = lexer.nextToken()) {
            int start = t.getStartIndex();
            int end = t.getStopIndex() + 1;
            String symbolic = String.valueOf(vocabulary.getSymbolicName(t.getType()));
            boolean openEnd = symbolic.equals("LINE_COMMENT") || symbolic.equals("NUMBER");
            if (opaqueTypes.contains(t.getType()) && start < local && (local < end || openEnd && local == end)) {
                opaque = true;
            }
            if (t.getChannel() != Token.DEFAULT_CHANNEL) {
                continue;
            }
            if (word == null && nameTypes.contains(t.getType()) && start < local && local <= end) {
                word = t;
            } else if (end <= local && word == null) {
                before.add(t);
            } else {
                after.add(t);
            }
        }

        Pair<TokenSource, CharStream> source = new Pair<>(lexer, lexer.getInputStream());

        // Che cosa si aspetta la grammatica al cursore.
        int[] types = before.stream().mapToInt(Token::getType).toArray();
        CaretAutomaton.Result expected = opaque ? null : automaton.run(scriptRule, types);

        // L'istruzione intera, con il segnaposto al cursore se lì va un nome.
        List<Token> stream = new ArrayList<>(before);
        // Se il cursore sta subito prima di un token, chi scrive lo sta completando
        // da davanti: lì un segnaposto spezzerebbe l'istruzione.
        boolean glued = word == null && !after.isEmpty() && after.getFirst().getStartIndex() == local;
        // Prima della chiusura di una lista INSERT il segnaposto serve a riconoscere la lista stessa.
        boolean placeholder = expected != null && !expected.candidates().isEmpty()
                && (!glued || closesInsertColumns(after.getFirst(), expected));
        if (placeholder) {
            stream.add(inserted(source, identifierType, local, ""));
        }
        int afterIndex = stream.size();
        stream.addAll(after);
        stream.add(inserted(source, Token.EOF, text.length(), "<EOF>"));

        List<SqlSyntaxError> errors = new ArrayList<>();
        ParserRuleContext tree = parse(stream, offset, errors);
        Facts facts = new Facts(offset, local);
        facts.walk(tree);
        ParserRuleContext statementNode = facts.statementAt();
        SqlStatement statement = statementNode == null
                ? new SqlStatement("", caret, caret)
                : statementOf(script, offset, statementNode);
        StatementKind kind = statementNode == null ? StatementKind.OTHER : kindOf(statementNode, statement.text());

        Facts completionFacts = facts;
        if (!errors.isEmpty() && expected != null && !after.isEmpty() && after.getFirst().getType() == fromType) {
            int missing = openArgumentParentheses(expected, before);
            if (missing > 0) {
                // Una chiamata non ancora chiusa può nascondere il FROM al parser. Chiudila solo
                // per ricavare le sorgenti del completamento, conservando posizioni ed errori originali.
                List<Token> repaired = new ArrayList<>(stream);
                Token close = inserted(source, closeParenType, local, ")");
                repaired.addAll(afterIndex, Collections.nCopies(missing, close));
                if (!placeholder) {
                    repaired.add(afterIndex, inserted(source, identifierType, local, ""));
                }
                List<SqlSyntaxError> repairErrors = new ArrayList<>();
                ParserRuleContext repairedTree = parse(repaired, offset, repairErrors);
                if (repairErrors.isEmpty()) {
                    completionFacts = new Facts(offset, local);
                    completionFacts.walk(repairedTree);
                }
            }
        }
        CompletionContext completion = opaque
                ? new CompletionContext(CompletionContext.Kind.NONE, List.of(), List.of(), List.of(), List.of())
                : context(expected, before, completionFacts);
        return new SqlAnalysis(statement, kind, facts.tables, completion, errors);
    }

    private static CommonToken inserted(Pair<TokenSource, CharStream> source, int type, int at, String text) {
        CommonToken token = new CommonToken(source, type, Token.DEFAULT_CHANNEL, at, at - 1);
        token.setText(text);
        return token;
    }

    private ParserRuleContext parse(List<Token> stream, int offset, List<SqlSyntaxError> errors) {
        List<Token> copies = new ArrayList<>(stream.size());
        for (Token t : stream) {
            copies.add(new CommonToken(t));
        }
        int length = stream.getLast().getStartIndex();
        Parser parser = grammar.parser().apply(new CommonTokenStream(new ListTokenSource(copies)));
        parser.removeErrorListeners();
        parser.addErrorListener(new BaseErrorListener() {
            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object symbol, int line, int pos, String msg,
                    RecognitionException e) {
                int at = symbol instanceof Token t ? Math.max(0, t.getStartIndex()) : 0;
                errors.add(new SqlSyntaxError(offset + Math.min(at, length), msg));
            }
        });
        return grammar.root().apply(parser);
    }

    /** Conta le parentesi della SELECT più interna se il cursore è negli argomenti di una funzione. */
    private int openArgumentParentheses(CaretAutomaton.Result expected, List<Token> before) {
        for (CaretAutomaton.Candidate candidate : expected.candidates()) {
            boolean inArguments = false;
            for (CaretAutomaton.Frame frame = candidate.stack(); frame != null; frame = frame.parent) {
                String rule = ruleNames[frame.ruleIndex];
                inArguments |= rule.equals("functionArgs");
                if (rule.equals("querySpecification")) {
                    if (inArguments) {
                        int open = 0;
                        for (Token token : before.subList(frame.startToken, before.size())) {
                            int type = token.getType();
                            open += type == openParenType ? 1 : type == closeParenType ? -1 : 0;
                        }
                        return open;
                    }
                    break;
                }
            }
        }
        return 0;
    }

    private boolean closesInsertColumns(Token next, CaretAutomaton.Result expected) {
        if (!"RPAREN".equals(vocabulary.getSymbolicName(next.getType()))) {
            return false;
        }
        for (CaretAutomaton.Candidate candidate : expected.candidates()) {
            for (CaretAutomaton.Frame frame = candidate.stack(); frame != null; frame = frame.parent) {
                if (ruleNames[frame.ruleIndex].equals("insertColumns")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** L'istruzione che contiene il cursore, o quella che il cursore sta continuando. */
    private SqlStatement region(String script, int caret) {
        SqlStatement candidate = null;
        for (SqlStatement s : splitter.split(script)) {
            if (s.start() > caret) {
                break;
            }
            candidate = s;
        }
        if (candidate != null && caret > candidate.end()) {
            String gap = script.substring(candidate.end(), caret);
            if (gap.contains(";") || gap.matches("(?s).*\\n[ \\t\\r]*\\n.*") || gap.matches("(?s).*\\n[ \\t]*/[ \\t]*(\\n.*)?")) {
                candidate = null;
            }
        }
        return candidate == null ? new SqlStatement("", caret, caret) : candidate;
    }

    private static SqlStatement statementOf(String script, int offset, ParserRuleContext node) {
        int start = offset + node.getStart().getStartIndex();
        Token stop = node.getStop();
        int end = stop == null || stop.getStopIndex() < node.getStart().getStartIndex()
                ? start
                : offset + stop.getStopIndex() + 1;
        end = Math.min(Math.max(start, end), script.length());
        return new SqlStatement(script.substring(start, end).strip(), start, end);
    }

    // --- Contesto al cursore ----------------------------------------------------------------

    private CompletionContext context(CaretAutomaton.Result expected, List<Token> before, Facts facts) {
        if (expected == null) {
            return CompletionContext.UNKNOWN;
        }
        List<String> keywords = new ArrayList<>();
        for (int t : expected.tokens().toList()) {
            if (t > 0 && isKeyword(t)) {
                keywords.add(vocabulary.getLiteralName(t).replace("'", "").toUpperCase(Locale.ROOT));
            }
        }
        int caretToken = before.size();
        CompletionContext.Kind kind = null;
        int qualifierStart = caretToken;
        boolean alias = false;
        boolean newName = false;
        for (CompletionContext.Kind wanted : List.of(CompletionContext.Kind.TABLE, CompletionContext.Kind.COLUMN,
                CompletionContext.Kind.FUNCTION)) {
            for (CaretAutomaton.Candidate c : expected.candidates()) {
                String rule = ruleNames[c.ruleIndex()];
                int start = caretToken;
                CaretAutomaton.Frame f = c.stack();
                while (!PREFERRED.contains(rule) || rule.equals("identifier")) {
                    if (f == null) {
                        break;
                    }
                    rule = ruleNames[f.ruleIndex];
                    start = f.startToken;
                    f = f.parent;
                }
                CompletionContext.Kind k = switch (rule) {
                    case "tableName" -> CompletionContext.Kind.TABLE;
                    case "columnRef", "columnName" -> CompletionContext.Kind.COLUMN;
                    case "functionName" -> CompletionContext.Kind.FUNCTION;
                    default -> null;
                };
                alias |= rule.equals("aliasName");
                newName |= NEW_NAMES.contains(rule);
                if (k == wanted && kind == null) {
                    kind = k;
                    qualifierStart = start;
                }
            }
        }
        if (kind == null) {
            kind = before.isEmpty() || endTypes.contains(before.getLast().getType()) && expected.topLevel()
                    ? CompletionContext.Kind.START
                    : newName && !alias ? CompletionContext.Kind.NEW_NAME : CompletionContext.Kind.KEYWORD;
        }
        List<String> qualifier = new ArrayList<>();
        for (int i = qualifierStart; i < before.size(); i++) {
            Token t = before.get(i);
            if (nameTypes.contains(t.getType())) {
                qualifier.add(unquote(t.getText()));
            }
        }
        return new CompletionContext(kind, qualifier, facts.scopes(), List.copyOf(facts.ctes.values()), keywords);
    }

    // --- Che cosa fa l'istruzione -----------------------------------------------------------

    private StatementKind kindOf(ParserRuleContext statement, String text) {
        ParserRuleContext body = statement.getChildCount() > 0 && statement.getChild(0) instanceof ParserRuleContext c
                ? c
                : statement;
        return switch (ruleNames[body.getRuleIndex()]) {
            case "queryStatement", "explainStatement" -> StatementKind.QUERY;
            case "insertStatement", "mergeStatement" -> StatementKind.DML;
            case "updateStatement", "deleteStatement" ->
                    child(body, "whereClause") != null ? StatementKind.DML : StatementKind.DESTRUCTIVE;
            case "dropStatement", "truncateStatement" -> StatementKind.DESTRUCTIVE;
            case "alterStatement" -> hasToken(body, "DROP") ? StatementKind.DESTRUCTIVE : StatementKind.DDL;
            case "createStatement" -> StatementKind.DDL;
            case "transactionStatement" -> StatementKind.TRANSACTION;
            default -> SqlClassifier.classify(text);
        };
    }

    boolean hasToken(ParseTree node, String symbolic) {
        if (node instanceof TerminalNode t) {
            return symbolic.equals(vocabulary.getSymbolicName(t.getSymbol().getType()));
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (hasToken(node.getChild(i), symbolic)) {
                return true;
            }
        }
        return false;
    }

    // --- Albero -------------------------------------------------------------------------------

    String rule(ParseTree node) {
        return node instanceof ParserRuleContext c ? ruleNames[c.getRuleIndex()] : "";
    }

    ParserRuleContext child(ParserRuleContext node, String rule) {
        for (int i = 0; i < node.getChildCount(); i++) {
            if (rule(node.getChild(i)).equals(rule)) {
                return (ParserRuleContext) node.getChild(i);
            }
        }
        return null;
    }

    List<ParserRuleContext> children(ParserRuleContext node, String rule) {
        List<ParserRuleContext> out = new ArrayList<>();
        for (int i = 0; i < node.getChildCount(); i++) {
            if (rule(node.getChild(i)).equals(rule)) {
                out.add((ParserRuleContext) node.getChild(i));
            }
        }
        return out;
    }

    /** Il primo discendente con quella regola, in profondità. */
    ParserRuleContext find(ParserRuleContext node, String rule) {
        for (int i = 0; i < node.getChildCount(); i++) {
            if (node.getChild(i) instanceof ParserRuleContext c) {
                if (rule(c).equals(rule)) {
                    return c;
                }
                ParserRuleContext found = find(c, rule);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** I nomi di un qualifiedName o di un identifier, senza virgolette; vuoti se mancano. */
    List<String> names(ParserRuleContext node) {
        List<String> out = new ArrayList<>();
        if (node == null) {
            return out;
        }
        if (rule(node).equals("identifier")) {
            String text = node.getText();
            if (!text.isEmpty()) {
                out.add(unquote(text));
            }
            return out;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (node.getChild(i) instanceof ParserRuleContext c) {
                out.addAll(names(c));
            }
        }
        return out;
    }

    private static String unquote(String text) {
        if (text == null || text.length() < 2) {
            return text;
        }
        char open = text.charAt(0);
        char close = switch (open) {
            case '"' -> '"';
            case '`' -> '`';
            case '[' -> ']';
            default -> 0;
        };
        if (close == 0) {
            return text;
        }
        String inner = text.substring(1, text.charAt(text.length() - 1) == close ? text.length() - 1 : text.length());
        return open == '[' ? inner : inner.replace(String.valueOf(close) + close, String.valueOf(close));
    }

    /** Ciò che si ricava dall'albero di un'istruzione. */
    final class Facts {
        final int offset;
        final int caret;
        final List<TableReference> tables = new ArrayList<>();
        final Map<String, TableReference> ctes = new LinkedHashMap<>();
        final Map<ParserRuleContext, TableReference> refs = new IdentityHashMap<>();
        final List<ParserRuleContext> scopeNodes = new ArrayList<>();
        final List<ParserRuleContext> statements = new ArrayList<>();

        Facts(int offset, int caret) {
            this.offset = offset;
            this.caret = caret;
        }

        void walk(ParserRuleContext node) {
            String r = rule(node);
            switch (r) {
                case "statement" -> statements.add(node);
                case "cte" -> {
                    List<String> name = names(child(node, "cteName"));
                    if (!name.isEmpty()) {
                        ParserRuleContext aliases = child(node, "columnAliasList");
                        List<String> columns = new ArrayList<>();
                        List<TableReference> expands = new ArrayList<>();
                        if (aliases != null) {
                            for (ParserRuleContext n : children(aliases, "newName")) {
                                columns.addAll(names(n));
                            }
                        } else {
                            ParserRuleContext body = child(node, "cteBody");
                            ParserRuleContext query = body == null ? null : child(body, "query");
                            if (query != null) {
                                outputColumns(query, columns, expands);
                            }
                        }
                        TableReference cte = new TableReference(null, name.getFirst(), null, TableReference.Kind.CTE,
                                columns, expands, offset + node.getStart().getStartIndex(),
                                offset + node.getStart().getStopIndex() + 1);
                        ctes.put(name.getFirst().toLowerCase(Locale.ROOT), cte);
                    }
                }
                case "tableReference", "derivedTable", "tableFunction" -> {
                    TableReference ref = ref(node);
                    if (ref != null) {
                        tables.add(ref);
                    }
                }
                case "tableName" -> {
                    String parent = rule(node.getParent());
                    if (!parent.equals("tableReference")) {
                        TableReference ref = target(node.getParent());
                        if (ref != null && ref.start() == offset + node.getStart().getStartIndex()) {
                            tables.add(ref);
                        } else {
                            TableReference plain = named(node, null);
                            if (plain != null) {
                                tables.add(plain);
                            }
                        }
                    }
                }
                default -> {
                }
            }
            if (SCOPES.contains(r) && contains(node)) {
                scopeNodes.add(node);
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                if (node.getChild(i) instanceof ParserRuleContext c) {
                    walk(c);
                }
            }
        }

        boolean contains(ParserRuleContext node) {
            Token start = node.getStart();
            Token stop = node.getStop();
            if (start == null || stop == null || start.getType() == Token.EOF) {
                return false;
            }
            return start.getStartIndex() <= caret && caret <= stop.getStopIndex() + 1;
        }

        ParserRuleContext statementAt() {
            ParserRuleContext last = null;
            for (ParserRuleContext s : statements) {
                if (s.getStart() == null || s.getStart().getType() == Token.EOF) {
                    continue;
                }
                if (s.getStart().getStartIndex() > caret) {
                    break;
                }
                last = s;
            }
            return last != null ? last : statements.isEmpty() ? null : statements.getFirst();
        }

        /** Le sorgenti visibili al cursore, dalla query più interna. */
        List<List<TableReference>> scopes() {
            List<List<TableReference>> out = new ArrayList<>();
            for (int i = scopeNodes.size() - 1; i >= 0; i--) {
                out.add(sources(scopeNodes.get(i)));
            }
            return out;
        }

        List<TableReference> sources(ParserRuleContext node) {
            List<TableReference> out = new ArrayList<>();
            switch (rule(node)) {
                case "querySpecification" -> {
                    ParserRuleContext from = child(node, "fromClause");
                    if (from != null) {
                        collect(from, out);
                    }
                }
                case "updateStatement", "deleteStatement", "mergeStatement" -> {
                    TableReference t = target(node);
                    if (t != null) {
                        out.add(t);
                    }
                    for (int i = 0; i < node.getChildCount(); i++) {
                        String r = rule(node.getChild(i));
                        if (r.equals("fromClause") || r.equals("tableSource") || r.equals("tablePrimary")) {
                            collect((ParserRuleContext) node.getChild(i), out);
                        }
                    }
                }
                case "insertColumns", "onConflictClause", "returningClause" -> {
                    for (ParserRuleContext p = node.getParent(); p != null; p = p.getParent()) {
                        String r = rule(p);
                        if (r.equals("insertStatement") || r.equals("updateStatement") || r.equals("deleteStatement")
                                || r.equals("mergeStatement")) {
                            return r.equals("insertStatement") ? single(target(p)) : sources(p);
                        }
                    }
                }
                case "orderByClause" -> {
                    // L'ORDER BY di una query vede le sorgenti della sua prima SELECT.
                    ParserRuleContext parent = node.getParent();
                    if (rule(parent).equals("query")) {
                        ParserRuleContext spec = find(parent, "querySpecification");
                        if (spec != null) {
                            return sources(spec);
                        }
                    }
                }
                case "createIndex", "alterStatement" -> {
                    TableReference t = named(child(node, "tableName"), null);
                    if (t != null) {
                        out.add(t);
                    }
                }
                default -> {
                }
            }
            return out;
        }

        private List<TableReference> single(TableReference t) {
            return t == null ? List.of() : List.of(t);
        }

        private void collect(ParserRuleContext node, List<TableReference> out) {
            for (int i = 0; i < node.getChildCount(); i++) {
                if (!(node.getChild(i) instanceof ParserRuleContext c)) {
                    continue;
                }
                switch (rule(c)) {
                    case "tableReference", "derivedTable", "tableFunction" -> {
                        TableReference ref = ref(c);
                        if (ref != null) {
                            out.add(ref);
                        }
                    }
                    case "query", "expr", "joinCondition" -> {
                    }
                    default -> collect(c, out);
                }
            }
        }

        /** La tabella su cui lavora un INSERT, UPDATE, DELETE o MERGE, con l'alias. */
        TableReference target(ParserRuleContext statement) {
            return named(child(statement, "tableName"), child(statement, "tableAlias"));
        }

        TableReference named(ParserRuleContext tableName, ParserRuleContext aliasNode) {
            if (tableName == null) {
                return null;
            }
            TableReference known = refs.get(tableName);
            if (known != null) {
                return known;
            }
            List<String> parts = names(tableName);
            if (parts.isEmpty()) {
                return null;
            }
            String aliasSql = aliasSql(aliasNode);
            String alias = unquote(aliasSql);
            int start = offset + tableName.getStart().getStartIndex();
            int nameEnd = Math.max(start, offset + tableName.getStop().getStopIndex() + 1);
            int end = alias != null ? Math.max(nameEnd, offset + aliasNode.getStop().getStopIndex() + 1) : nameEnd;
            String name = parts.getLast();
            String schema = parts.size() >= 2 ? parts.get(parts.size() - 2) : null;
            TableReference cte = schema == null ? ctes.get(name.toLowerCase(Locale.ROOT)) : null;
            TableReference ref = cte != null
                    ? new TableReference(null, name, alias, TableReference.Kind.CTE, cte.columns(), cte.expands(), start,
                            nameEnd, end, aliasSql)
                    : new TableReference(schema, name, alias, TableReference.Kind.TABLE, List.of(), List.of(), start,
                            nameEnd, end, aliasSql);
            refs.put(tableName, ref);
            return ref;
        }

        private String aliasSql(ParserRuleContext tableAlias) {
            ParserRuleContext name = tableAlias == null ? null : child(tableAlias, "aliasName");
            ParserRuleContext identifier = name == null ? null : child(name, "identifier");
            return identifier == null || identifier.getText().isEmpty() ? null : identifier.getText();
        }

        TableReference ref(ParserRuleContext node) {
            TableReference known = refs.get(node);
            if (known != null) {
                return known;
            }
            TableReference ref = switch (rule(node)) {
                case "tableReference" -> named(child(node, "tableName"), child(node, "tableAlias"));
                case "derivedTable" -> {
                    List<String> columns = new ArrayList<>();
                    List<TableReference> expands = new ArrayList<>();
                    ParserRuleContext query = child(node, "query");
                    if (query != null) {
                        outputColumns(query, columns, expands);
                    }
                    String aliasSql = aliasSql(child(node, "tableAlias"));
                    yield new TableReference(null, "", unquote(aliasSql), TableReference.Kind.DERIVED, columns,
                            expands, offset + node.getStart().getStartIndex(),
                            offset + node.getStop().getStopIndex() + 1, offset + node.getStop().getStopIndex() + 1,
                            aliasSql);
                }
                case "tableFunction" -> {
                    ParserRuleContext call = child(node, "functionCall");
                    List<String> parts = call == null ? List.of() : names(child(call, "functionName"));
                    String aliasSql = aliasSql(child(node, "tableAlias"));
                    yield parts.isEmpty() ? null : new TableReference(null, parts.getLast(),
                            unquote(aliasSql), TableReference.Kind.FUNCTION, List.of(), List.of(),
                            offset + node.getStart().getStartIndex(), offset + node.getStop().getStopIndex() + 1,
                            offset + node.getStop().getStopIndex() + 1, aliasSql);
                }
                default -> null;
            };
            if (ref != null) {
                refs.put(node, ref);
            }
            return ref;
        }

        /** Le colonne che una query restituisce, per quanto si capisce dal testo. */
        void outputColumns(ParserRuleContext query, List<String> columns, List<TableReference> expands) {
            ParserRuleContext expression = child(query, "queryExpression");
            ParserRuleContext term = expression == null ? null : child(expression, "queryTerm");
            if (term == null) {
                return;
            }
            ParserRuleContext inner = child(term, "query");
            if (inner != null) {
                outputColumns(inner, columns, expands);
                return;
            }
            ParserRuleContext spec = child(term, "querySpecification");
            ParserRuleContext list = spec == null ? null : child(spec, "selectList");
            if (list == null) {
                return;
            }
            List<TableReference> sources = sources(spec);
            for (ParserRuleContext item : children(list, "selectItem")) {
                ParserRuleContext alias = child(item, "aliasName");
                ParserRuleContext expr = child(item, "expr");
                ParserRuleContext qualified = child(item, "qualifiedName");
                if (alias != null) {
                    columns.addAll(names(alias));
                } else if (expr != null) {
                    ParserRuleContext primary = expr.getChildCount() == 1 ? child(expr, "primary") : null;
                    ParserRuleContext column = primary != null && primary.getChildCount() == 1
                            ? child(primary, "columnRef")
                            : null;
                    List<String> parts = names(column);
                    if (!parts.isEmpty()) {
                        columns.add(parts.getLast());
                    }
                } else if (qualified != null) {
                    List<String> parts = names(qualified);
                    String q = parts.isEmpty() ? "" : parts.getLast();
                    for (TableReference s : sources) {
                        if (s.visibleName().equalsIgnoreCase(q)) {
                            expands.add(s);
                        }
                    }
                } else {
                    expands.addAll(sources);
                }
            }
        }
    }
}
