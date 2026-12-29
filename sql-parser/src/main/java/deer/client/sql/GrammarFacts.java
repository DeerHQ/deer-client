package deer.client.sql;

import deer.client.sql.ScriptFacts.ColumnUse;
import deer.client.sql.ScriptFacts.NameScope;
import deer.client.sql.ScriptFacts.StatementFacts;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.Lexer;
import org.antlr.v4.runtime.Parser;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ErrorNode;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.ParseTreeListener;
import org.antlr.v4.runtime.tree.TerminalNode;

/**
 * Le informazioni di uno script intero da una grammatica ANTLR4: per ogni
 * istruzione un albero, da cui si ricavano le sorgenti e, per ogni nome di
 * colonna, gli ambiti che vede. Le variabili e i parametri dei blocchi
 * procedurali non sono colonne: si riconoscono e si lasciano fuori.
 *
 * <p>Nei corpi tra dollari di PostgreSQL ({@code CREATE FUNCTION ... AS $$ ... $$}
 * e {@code DO $$ ... $$}) la grammatica non entra: le istruzioni SQL del corpo
 * si trovano con il lexer e si analizzano una per una, con le stesse posizioni
 * dello script.
 */
final class GrammarFacts {
    private static final Set<String> BODY_STARTERS = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "WITH", "PERFORM");
    private static final Set<String> BODY_LEADERS = Set.of("BEGIN", "THEN", "ELSE", "LOOP", "QUERY", "DECLARE");
    private static final Pattern LANGUAGE = Pattern.compile("(?i)\\bLANGUAGE\\s+'?([A-Za-z_]+)");
    private static final Pattern FOR_VARIABLE = Pattern.compile("(?i)\\bFOR\\s+([A-Za-z_][A-Za-z0-9_]*)\\s+IN\\b");
    private static final Pattern ROUTINE = Pattern.compile("(?is)^\\s*CREATE\\s+(?:OR\\s+REPLACE\\s+)?(FUNCTION|PROCEDURE)\\b");
    private static final Pattern DO = Pattern.compile("(?is)^\\s*DO\\b");
    /** Nomi che PL/pgSQL definisce da solo. */
    private static final Set<String> PLPGSQL_SPECIAL = Set.of("found", "sqlstate", "sqlerrm", "new", "old", "tg_op",
            "tg_name", "tg_table_name", "tg_when", "tg_level");

    private final AntlrSqlAnalyzer analyzer;

    GrammarFacts(AntlrSqlAnalyzer analyzer) {
        this.analyzer = analyzer;
    }

    /** Riceve un pezzo dello script che la grammatica sa leggere da solo. */
    @FunctionalInterface
    interface PieceSink {
        /**
         * Un pezzo.
         *
         * @param text il testo del pezzo
         * @param offset la sua posizione nello script
         * @param outerLocals i nomi locali del blocco che lo contiene
         * @param top vero per un'istruzione dello script, falso per un'istruzione di un corpo tra dollari
         */
        void accept(String text, int offset, Set<String> outerLocals, boolean top);

        /** Come sopra; {@code always} è falso se l'istruzione sta in un ramo o in un ciclo del corpo. */
        default void accept(String text, int offset, Set<String> outerLocals, boolean top, boolean always) {
            accept(text, offset, outerLocals, top);
        }
    }

    ScriptFacts collect(String script) {
        List<StatementFacts> statements = new ArrayList<>();
        List<SqlSyntaxError> errors = new ArrayList<>();
        pieces(script, (text, offset, locals, top) -> statement(text, offset, locals, statements, errors));
        return new ScriptFacts(statements, errors, true);
    }

    /**
     * I pezzi dello script, nell'ordine: ogni istruzione, e dopo una funzione, una procedura o un
     * {@code DO} con il corpo tra dollari le istruzioni SQL di quel corpo.
     */
    void pieces(String script, PieceSink sink) {
        for (SqlStatement s : analyzer.splitter.split(script)) {
            piecesOf(script, s, sink);
        }
    }

    /** I pezzi di una sola istruzione dello script: l'istruzione e, se ha un corpo tra dollari, le sue istruzioni. */
    private void piecesOf(String script, SqlStatement s, PieceSink sink) {
        String text = script.substring(s.start(), s.end());
        sink.accept(text, s.start(), Set.of(), true);
        if (analyzer.flavor.dollarQuotes()) {
            dollarBody(script, s, sink);
        }
    }

    /**
     * Le informazioni di una sola istruzione, così come la taglia il divisore, con le
     * posizioni contate dal suo inizio: spostate dove l'istruzione sta nello script sono
     * quelle che {@link #collect(String)} dà per lei ({@link ScriptFactsCache}).
     *
     * @param text il testo dell'istruzione
     * @param cancelled diventa vero quando il risultato non serve più
     * @param every ogni quante regole della grammatica si guarda {@code cancelled}
     * @throws CancellationException se {@code cancelled} è diventato vero
     */
    ScriptFacts single(String text, BooleanSupplier cancelled, int every) {
        List<StatementFacts> statements = new ArrayList<>();
        List<SqlSyntaxError> errors = new ArrayList<>();
        piecesOf(text, new SqlStatement(text, 0, text.length()), (piece, offset, locals, top) -> {
            ParserRuleContext tree = parse(piece, offset, errors, cancelled, every);
            statement(tree, piece, offset, locals, statements);
        });
        return new ScriptFacts(statements, errors, true);
    }

    /** L'albero di un pezzo; gli errori di sintassi si aggiungono a {@code errors} con la posizione nello script. */
    ParserRuleContext parse(String text, int offset, List<SqlSyntaxError> errors) {
        return parse(text, offset, errors, null, 0);
    }

    private ParserRuleContext parse(String text, int offset, List<SqlSyntaxError> errors, BooleanSupplier cancelled,
            int every) {
        Lexer lexer = analyzer.grammar.lexer().apply(AntlrSqlAnalyzer.characters(text));
        lexer.removeErrorListeners();
        Parser parser = analyzer.grammar.parser().apply(new CommonTokenStream(lexer));
        parser.removeErrorListeners();
        if (cancelled != null) {
            // Un'istruzione sola può essere lunghissima: si guarda l'annullamento anche mentre la si legge.
            parser.addParseListener(new ParseTreeListener() {
                private int rules;

                @Override
                public void enterEveryRule(ParserRuleContext ctx) {
                    if (++rules % every == 0 && cancelled.getAsBoolean()) {
                        throw new CancellationException();
                    }
                }

                @Override
                public void exitEveryRule(ParserRuleContext ctx) {
                }

                @Override
                public void visitTerminal(TerminalNode node) {
                }

                @Override
                public void visitErrorNode(ErrorNode node) {
                }
            });
        }
        parser.addErrorListener(new BaseErrorListener() {
            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object symbol, int line, int pos, String msg,
                    RecognitionException e) {
                int at = symbol instanceof Token t ? Math.max(0, t.getStartIndex()) : 0;
                errors.add(new SqlSyntaxError(offset + Math.min(at, text.length()), msg));
            }
        });
        return analyzer.grammar.root().apply(parser);
    }

    /** Analizza un'istruzione: il testo, la sua posizione nello script e i nomi locali del blocco che la contiene. */
    private void statement(String text, int offset, Set<String> outerLocals, List<StatementFacts> out,
            List<SqlSyntaxError> errors) {
        statement(parse(text, offset, errors), text, offset, outerLocals, out);
    }

    private void statement(ParserRuleContext tree, String text, int offset, Set<String> outerLocals,
            List<StatementFacts> out) {
        AntlrSqlAnalyzer.Facts facts = analyzer.new Facts(offset, -1);
        facts.walk(tree);
        Set<String> locals = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        locals.addAll(outerLocals);
        locals(tree, locals);
        List<ColumnUse> columns = new ArrayList<>();
        columns(tree, new ArrayDeque<>(), facts, columns, locals, offset);
        String body = text.strip();
        int lead = text.length() - text.stripLeading().length();
        out.add(new StatementFacts(new SqlStatement(body, offset + lead, offset + lead + body.length()), facts.tables,
                columns));
    }

    /** Le variabili, i parametri, i cursori e le variabili dei cicli dei blocchi procedurali. */
    void locals(ParserRuleContext node, Set<String> out) {
        String r = analyzer.rule(node);
        switch (r) {
            case "declareItem", "parameterDeclaration", "procedureDeclaration", "functionDeclaration",
                    "loopStatement" -> {
                ParserRuleContext name = analyzer.child(node, "newName");
                out.addAll(analyzer.names(name));
            }
            default -> {
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (node.getChild(i) instanceof ParserRuleContext c) {
                locals(c, out);
            }
        }
    }

    private void columns(ParserRuleContext node, Deque<NameScope> scopes, AntlrSqlAnalyzer.Facts facts,
            List<ColumnUse> out, Set<String> locals, int offset) {
        String r = analyzer.rule(node);
        NameScope pushed = switch (r) {
            case "querySpecification" -> scope(facts.sources(node), node);
            case "updateStatement", "deleteStatement", "mergeStatement" -> scope(facts.sources(node), null);
            case "orderByClause" -> {
                ParserRuleContext parent = node.getParent();
                ParserRuleContext spec = analyzer.rule(parent).equals("query") ? analyzer.find(parent,
                        "querySpecification") : null;
                yield spec == null ? null : scope(facts.sources(spec), spec);
            }
            case "onConflictClause", "returningClause", "createIndex" -> {
                List<TableReference> sources = facts.sources(node);
                yield sources.isEmpty() ? null : scope(sources, null);
            }
            default -> null;
        };
        if (r.equals("insertStatement")) {
            TableReference target = facts.target(node);
            ParserRuleContext insertColumns = analyzer.child(node, "insertColumns");
            if (target != null && insertColumns != null) {
                NameScope only = new NameScope(List.of(target), Set.of(), false, Set.of());
                for (ParserRuleContext name : analyzer.children(insertColumns, "columnName")) {
                    List<String> parts = analyzer.names(name);
                    if (!parts.isEmpty()) {
                        out.add(new ColumnUse(parts, offset + name.getStart().getStartIndex(),
                                offset + name.getStop().getStopIndex() + 1, List.of(only)));
                    }
                }
            }
        }
        if (r.equals("columnRef")) {
            List<String> parts = analyzer.names(node);
            if (!parts.isEmpty() && !scopes.isEmpty() && node.getStop() != null
                    && !(parts.size() == 1 && locals.contains(parts.getFirst()))) {
                out.add(new ColumnUse(parts, offset + node.getStart().getStartIndex(),
                        offset + node.getStop().getStopIndex() + 1, List.copyOf(scopes)));
            }
            return;
        }
        if (r.equals("insertColumns")) {
            return;
        }
        if (pushed != null) {
            scopes.push(pushed);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (node.getChild(i) instanceof ParserRuleContext c) {
                columns(c, scopes, facts, out, locals, offset);
            }
        }
        if (pushed != null) {
            scopes.pop();
        }
    }

    /** L'ambito di una query: le sorgenti, le colonne di USING, NATURAL e gli alias della lista di SELECT. */
    private NameScope scope(List<TableReference> sources, ParserRuleContext spec) {
        Set<String> using = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Set<String> aliases = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        boolean natural = false;
        if (spec != null) {
            ParserRuleContext from = analyzer.child(spec, "fromClause");
            if (from != null) {
                natural = joins(from, using);
            }
            ParserRuleContext list = analyzer.child(spec, "selectList");
            if (list != null) {
                for (ParserRuleContext item : analyzer.children(list, "selectItem")) {
                    aliases.addAll(analyzer.names(analyzer.child(item, "aliasName")));
                }
            }
        }
        return new NameScope(sources, using, natural, aliases);
    }

    /** Raccoglie le colonne di USING; vero se c'è un NATURAL JOIN. */
    private boolean joins(ParserRuleContext node, Set<String> using) {
        boolean natural = false;
        for (int i = 0; i < node.getChildCount(); i++) {
            ParseTree child = node.getChild(i);
            if (child instanceof TerminalNode t
                    && "NATURAL".equals(analyzer.vocabulary.getSymbolicName(t.getSymbol().getType()))) {
                natural = true;
            } else if (child instanceof ParserRuleContext c) {
                String r = analyzer.rule(c);
                if (r.equals("query") || r.equals("expr")) {
                    continue;
                }
                if (r.equals("joinCondition")) {
                    for (ParserRuleContext name : analyzer.children(c, "columnName")) {
                        using.addAll(analyzer.names(name));
                    }
                    continue;
                }
                natural |= joins(c, using);
            }
        }
        return natural;
    }

    // --- Corpi tra dollari --------------------------------------------------------------------

    /** Le istruzioni SQL nel corpo tra dollari di una funzione, di una procedura o di un DO. */
    private void dollarBody(String script, SqlStatement s, PieceSink sink) {
        String text = script.substring(s.start(), s.end());
        boolean routine = ROUTINE.matcher(text).find();
        if (!routine && !DO.matcher(text).find()) {
            return;
        }
        int open = text.indexOf('$');
        while (open >= 0) {
            int tagEnd = text.indexOf('$', open + 1);
            if (tagEnd < 0) {
                return;
            }
            String tag = text.substring(open, tagEnd + 1);
            if (tag.chars().skip(1).limit(tag.length() - 2L).allMatch(c -> Character.isLetterOrDigit(c) || c == '_')) {
                int close = text.indexOf(tag, tagEnd + 1);
                if (close < 0) {
                    return;
                }
                String outside = text.substring(0, open) + text.substring(close + tag.length());
                Matcher lang = LANGUAGE.matcher(outside);
                String language = lang.find() ? lang.group(1).toLowerCase(Locale.ROOT) : routine ? "sql" : "plpgsql";
                int bodyStart = s.start() + tagEnd + 1;
                String body = script.substring(bodyStart, s.start() + close);
                Set<String> locals = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                if (routine) {
                    locals.addAll(parameters(text.substring(0, open)));
                }
                if (language.equals("sql")) {
                    for (SqlStatement inner : analyzer.splitter.split(body)) {
                        sink.accept(body.substring(inner.start(), inner.end()), bodyStart + inner.start(), locals,
                                false);
                    }
                } else if (language.equals("plpgsql")) {
                    plpgsql(body, bodyStart, locals, sink);
                }
                return;
            }
            open = text.indexOf('$', tagEnd);
        }
    }

    /** I nomi dei parametri e delle colonne di RETURNS TABLE nella firma di una funzione. */
    static List<String> parameters(String header) {
        List<String> out = new ArrayList<>();
        int open = header.indexOf('(');
        if (open < 0) {
            return out;
        }
        names(header, open, out);
        Matcher table = Pattern.compile("(?i)\\bRETURNS\\s+TABLE\\s*\\(").matcher(header);
        if (table.find()) {
            names(header, table.end() - 1, out);
        }
        return out;
    }

    /** I nomi di un elenco tra parentesi {@code (nome tipo, ...)} che comincia a {@code open}. */
    private static void names(String text, int open, List<String> out) {
        int depth = 0;
        int itemStart = open + 1;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' || (c == ',' && depth == 1)) {
                if (depth == 1) {
                    String[] words = text.substring(itemStart, i).strip().split("\\s+");
                    int w = 0;
                    while (w < words.length && Set.of("IN", "OUT", "INOUT", "VARIADIC")
                            .contains(words[w].toUpperCase(Locale.ROOT))) {
                        w++;
                    }
                    if (words.length - w >= 2 && words[w].matches("[A-Za-z_][A-Za-z0-9_]*")) {
                        out.add(words[w]);
                    }
                    itemStart = i + 1;
                }
                if (c == ')') {
                    depth--;
                    if (depth == 0) {
                        return;
                    }
                }
            }
        }
    }

    /** Le istruzioni SQL di un corpo PL/pgSQL, con le variabili dichiarate come nomi locali. */
    private void plpgsql(String body, int bodyStart, Set<String> locals, PieceSink sink) {
        List<deer.client.sql.Token> tokens = new ArrayList<>();
        for (deer.client.sql.Token t : new SqlLexer(analyzer.flavor).tokenize(body)) {
            if (t.significant()) {
                tokens.add(t);
            }
        }
        // Le dichiarazioni: da DECLARE al primo BEGIN, una per punto e virgola.
        boolean declaring = false;
        boolean itemStart = false;
        for (deer.client.sql.Token t : tokens) {
            String word = t.text().toUpperCase(Locale.ROOT);
            if (word.equals("DECLARE")) {
                declaring = true;
                itemStart = true;
            } else if (word.equals("BEGIN")) {
                declaring = false;
            } else if (declaring && t.type() == TokenType.SEMICOLON) {
                itemStart = true;
            } else if (declaring && itemStart) {
                if (t.type() == TokenType.IDENTIFIER || t.type() == TokenType.KEYWORD) {
                    locals.add(t.text());
                }
                itemStart = false;
            }
        }
        Matcher loop = FOR_VARIABLE.matcher(body);
        while (loop.find()) {
            locals.add(loop.group(1));
        }
        locals.addAll(PLPGSQL_SPECIAL);
        // Le istruzioni: dopo un inizio di blocco o un punto e virgola, fino al punto e virgola
        // (o al LOOP di un FOR ... IN SELECT).
        boolean handlers = handlers(tokens);
        int branches = 0;
        deer.client.sql.Token previous = null;
        for (int i = 0; i < tokens.size(); i++) {
            deer.client.sql.Token t = tokens.get(i);
            String word = t.text().toUpperCase(Locale.ROOT);
            String before = previous == null ? ";" : previous.type() == TokenType.SEMICOLON ? ";"
                    : previous.text().toUpperCase(Locale.ROOT);
            previous = t;
            branches += branch(word, before);
            boolean forQuery = before.equals("IN") && word.equals("SELECT");
            if (!BODY_STARTERS.contains(word) || !(before.equals(";") || BODY_LEADERS.contains(before) || forQuery)) {
                continue;
            }
            int depth = 0;
            int end = body.length();
            int j = i;
            for (; j < tokens.size(); j++) {
                deer.client.sql.Token u = tokens.get(j);
                String w = u.text();
                if (w.equals("(")) {
                    depth++;
                } else if (w.equals(")")) {
                    depth--;
                } else if (depth <= 0 && (u.type() == TokenType.SEMICOLON
                        || forQuery && w.equalsIgnoreCase("LOOP"))) {
                    end = u.start();
                    break;
                }
            }
            String piece = body.substring(t.start(), end);
            if (word.equals("PERFORM")) {
                // PERFORM è una SELECT che scarta il risultato: stessa lunghezza, stesse posizioni.
                piece = "SELECT " + piece.substring("PERFORM".length());
            }
            sink.accept(piece, bodyStart + t.start(), locals, false, branches == 0 && !handlers);
            if (j < tokens.size()) {
                previous = tokens.get(j);
                if (forQuery && previous.text().equalsIgnoreCase("LOOP")) {
                    branches++;
                }
            }
            i = j;
        }
    }

    /** +1 se la parola apre un ramo o un ciclo PL/pgSQL, -1 se lo chiude, 0 altrimenti. */
    private static int branch(String word, String before) {
        return switch (word) {
            case "LOOP" -> before.equals("END") ? -1 : 1;
            case "IF", "CASE" -> before.equals("END") ? -1 : before.equals(";") || BODY_LEADERS.contains(before) ? 1 : 0;
            default -> 0;
        };
    }

    /** Vero se il corpo gestisce le eccezioni: un'istruzione può non essere arrivata in fondo. */
    private static boolean handlers(List<deer.client.sql.Token> tokens) {
        for (int i = 1; i < tokens.size(); i++) {
            if (tokens.get(i).text().equalsIgnoreCase("WHEN") && tokens.get(i - 1).text().equalsIgnoreCase("EXCEPTION")) {
                return true;
            }
        }
        return false;
    }
}
