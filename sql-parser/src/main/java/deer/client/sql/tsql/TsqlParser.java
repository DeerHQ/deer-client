package deer.client.sql.tsql;

import deer.client.sql.TsqlChecker;
import deer.client.sql.tsql.TsqlNode.Kind;
import deer.client.sql.tsql.TsqlTokens.Token;
import deer.client.sql.tsql.TsqlTokens.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Analizzatore T-SQL a discesa ricorsiva. La regola: mai un errore su un testo
 * valido. Un errore si dà solo dove ciò che segue non può avere altro senso;
 * davanti a una forma che non conosce l'analizzatore lascia un nodo
 * {@link Kind#UNKNOWN} e riprende dall'istruzione dopo.
 */
public final class TsqlParser {
    private static final Set<String> JOIN_HINTS = Set.of("LOOP", "HASH", "MERGE",
            "REMOTE", "REDUCE", "REPLICATE", "REDISTRIBUTE");
    private static final Set<String> TABLE_HINTS = Set.of("NOLOCK", "READUNCOMMITTED", "UPDLOCK",
            "ROWLOCK", "HOLDLOCK", "TABLOCK", "TABLOCKX",
                "PAGLOCK", "XLOCK", "READPAST", "READCOMMITTED", "NOWAIT", "INDEX", "FORCESEEK");
    private static final Set<String> NAME_STOPS = Set.of("FROM", "WHERE", "SELECT", "SET", "VALUES", "ORDER", "GROUP");
    private static final Set<String> NEGATED = Set.of("IN", "LIKE", "BETWEEN");
    /** Le parole riservate: non possono essere un alias scritto senza virgolette. */
    private static final Set<String> RESERVED = words("ADD ALL ALTER AND ANY AS ASC AUTHORIZATION BACKUP BEGIN"
            + " BETWEEN BREAK BROWSE BULK BY CASCADE CASE CHECK CHECKPOINT CLOSE CLUSTERED COALESCE COLLATE COLUMN"
            + " COMMIT COMPUTE CONSTRAINT CONTAINS CONTAINSTABLE CONTINUE CONVERT CREATE CROSS CURRENT CURSOR"
            + " DATABASE DBCC DEALLOCATE DECLARE DEFAULT DELETE DENY DESC DISTINCT DISTRIBUTED DOUBLE DROP DUMP ELSE"
            + " END ERRLVL ESCAPE EXCEPT EXEC EXECUTE EXISTS EXIT EXTERNAL FETCH FILE FILLFACTOR FOR FOREIGN"
            + " FREETEXT FREETEXTTABLE FROM FULL FUNCTION GOTO GRANT GROUP HAVING HOLDLOCK IDENTITY IDENTITYCOL"
            + " IDENTITY_INSERT IF IN INDEX INNER INSERT INTERSECT INTO IS JOIN KEY KILL LEFT LIKE LINENO LOAD MERGE"
            + " NATIONAL NOCHECK NONCLUSTERED NOT NULL NULLIF OF OFF OFFSETS ON OPEN OPENDATASOURCE OPENQUERY"
            + " OPENROWSET OPENXML OPTION OR ORDER OUTER OVER PERCENT PIVOT PLAN PRECISION PRIMARY PRINT PROC"
            + " PROCEDURE PUBLIC RAISERROR READ READTEXT RECONFIGURE REFERENCES REPLICATION RESTORE RESTRICT RETURN"
            + " REVERT REVOKE RIGHT ROLLBACK ROWCOUNT ROWGUIDCOL RULE SAVE SCHEMA SELECT SESSION_USER SET SETUSER"
            + " SHUTDOWN SOME STATISTICS SYSTEM_USER TABLE TABLESAMPLE TEXTSIZE THEN TO TOP TRAN TRANSACTION"
            + " TRIGGER TRUNCATE TRY_CONVERT TSEQUAL UNION UNIQUE UNPIVOT UPDATE UPDATETEXT USE USER VALUES"
            + " VARYING VIEW WAITFOR WHEN WHERE WHILE WITH WRITETEXT APPLY WINDOW THROW");
    private static final Set<String> STARTERS = words("SELECT INSERT UPDATE DELETE MERGE CREATE ALTER DROP TRUNCATE"
            + " DECLARE SET IF WHILE BEGIN RETURN PRINT RAISERROR THROW EXEC EXECUTE OPEN FETCH CLOSE DEALLOCATE"
            + " COMMIT ROLLBACK SAVE GRANT REVOKE DENY USE WAITFOR BREAK CONTINUE GOTO DBCC BACKUP RESTORE");
    /** Dove un valore o un nome non può cominciare. */
    private static final Set<String> NO_VALUE = words(") , ; = * / % AND OR FROM WHERE GROUP ORDER HAVING THEN UNION");
    /** Dopo queste, un'istruzione a inizio riga è ancora parte di quella di prima. */
    private static final Set<String> GLUE = words(", ( = ON FOR AS GRANT DENY REVOKE AFTER OF THEN WITH ALL UNION"
            + " EXCEPT INTERSECT . OR AND");
    private static final Set<String> COMPARE = words("= <> != < > <= >= !< !>");
    private static final int MAX_DEPTH = 120;

    /** Ferma l'istruzione in corso; senza errore se la forma è solo sconosciuta. */
    private static final class Stop extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient TsqlSyntaxError error;

        Stop(TsqlSyntaxError error) {
            super(null, null, false, false);
            this.error = error;
        }
    }

    private final List<Token> tokens;
    private final int length;
    private final boolean tolerant;
    private final List<TsqlSyntaxError> errors;
    private int pos;
    private int depth;
    private int statementStart;

    private TsqlParser(TsqlTokens.Batch batch, int length, List<TsqlSyntaxError> errors) {
        this.tokens = batch.tokens();
        this.tolerant = batch.tolerant();
        this.length = length;
        this.errors = errors;
    }

    /** L'albero dello script e i suoi errori certi. Non fallisce mai. */
    public static TsqlTree parse(String script) {
        List<TsqlSyntaxError> errors = new ArrayList<>();
        List<TsqlNode> batches = new ArrayList<>();
        for (TsqlTokens.Batch batch : TsqlTokens.of(TsqlChecker.mask(script))) {
            TsqlParser p = new TsqlParser(batch, script.length(), errors);
            List<TsqlNode> statements = new ArrayList<>();
            while (p.pos < p.tokens.size()) {
                p.statementInto(statements);
                // END o ELSE rimasti senza il loro blocco: li segnala TsqlChecker.
                if (p.is("END") || p.is("ELSE")) {
                    p.pos++;
                }
            }
            int from = batch.tokens().getFirst().start();
            batches.add(new TsqlNode(Kind.BATCH, from, batch.tokens().getLast().end(), "", statements));
        }
        return new TsqlTree(new TsqlNode(Kind.SCRIPT, 0, script.length(), "", batches), errors);
    }

    // ---- token

    private static Set<String> words(String list) {
        return Set.of(list.split(" "));
    }

    private Token token(int ahead) {
        int i = pos + ahead;
        return i >= 0 && i < tokens.size() ? tokens.get(i) : null;
    }

    private String word(int ahead) {
        Token t = token(ahead);
        return t == null ? "" : t.word();
    }

    private boolean eof() {
        return pos >= tokens.size();
    }

    private boolean is(String w) {
        return word(0).equals(w);
    }

    private boolean isAny(String... ws) {
        for (String w : ws) {
            if (is(w)) {
                return true;
            }
        }
        return false;
    }

    private boolean type(Type type) {
        Token t = token(0);
        return t != null && t.type() == type;
    }

    private boolean accept(String w) {
        if (is(w)) {
            pos++;
            return true;
        }
        return false;
    }

    private void acceptAll(String... ws) {
        while (isAny(ws)) {
            pos++;
        }
    }

    private Stop unknown() {
        return new Stop(null);
    }

    private Stop error(String expected) {
        Token t = token(0);
        Token at = t != null ? t : tokens.getLast();
        return new Stop(tolerant ? null : new TsqlSyntaxError(at.start(), Math.min(at.end(), length), expected,
                t == null ? "" : t.text(), tokens.get(statementStart).start()));
    }

    /** La parola attesa; è un errore certo solo se al suo posto c'è la fine o una di {@code sure}. */
    private void expect(String w, String... sure) {
        if (accept(w)) {
            return;
        }
        if (eof() || is(";") || isAny(sure)) {
            throw error(w);
        }
        throw unknown();
    }

    private void close() {
        expect(")", "FROM", "WHERE", "GROUP", "ORDER", "SELECT", "END", "THEN", "ELSE");
    }

    private TsqlNode node(Kind kind, int from, String text, List<TsqlNode> children) {
        int first = tokens.get(Math.min(from, tokens.size() - 1)).start();
        int last = pos > from ? tokens.get(pos - 1).end() : first;
        return new TsqlNode(kind, first, last, text, children);
    }

    private TsqlNode node(Kind kind, int from, List<TsqlNode> children) {
        return node(kind, from, "", children);
    }

    private TsqlNode leaf(Kind kind) {
        Token t = tokens.get(pos++);
        return new TsqlNode(kind, t.start(), t.end(), t.text(), List.of());
    }

    // ---- salti

    /** Avanza fino alla fine di un'istruzione che non si analizza; {@code anyLine} la chiude a ogni parola d'inizio. */
    private void skip(boolean anyLine) {
        int parens = 0;
        int cases = 0;
        while (!eof()) {
            Token t = token(0);
            String w = t.word();
            if (parens <= 0 && cases == 0) {
                if (w.equals(";") || w.equals("END") || w.equals("ELSE")) {
                    return;
                }
                if ((anyLine || t.firstOnLine()) && STARTERS.contains(w) && !GLUE.contains(word(-1))) {
                    return;
                }
            }
            if (w.equals("(")) {
                parens++;
            } else if (w.equals(")")) {
                parens--;
            } else if (w.equals("CASE")) {
                cases++;
            } else if (w.equals("END") && cases > 0) {
                cases--;
            }
            pos++;
        }
    }

    /** Salta una coppia di parentesi con il contenuto. */
    private void balanced() {
        int parens = 0;
        do {
            if (eof()) {
                throw error(")");
            }
            if (is("(")) {
                parens++;
            } else if (is(")")) {
                parens--;
            }
            pos++;
        } while (parens > 0);
    }

    // ---- istruzioni

    private void statementInto(List<TsqlNode> into) {
        if (accept(";") || eof() || is("END") || is("ELSE")) {
            return;
        }
        int from = pos;
        int outer = statementStart;
        int level = depth;
        statementStart = from;
        try {
            into.add(statement());
        } catch (Stop stop) {
            depth = level;
            if (stop.error != null) {
                errors.add(stop.error);
            }
            if (pos == from) {
                pos++;
            }
            skip(false);
            into.add(node(stop.error == null ? Kind.UNKNOWN : Kind.INVALID, from, List.of()));
        } finally {
            statementStart = outer;
        }
    }

    private void enter() {
        if (++depth > MAX_DEPTH) {
            throw unknown();
        }
    }

    private TsqlNode statement() {
        enter();
        int from = pos;
        String w = word(0);
        TsqlNode made = switch (w) {
            case "SELECT", "(" -> query();
            case "WITH" -> with();
            case "INSERT" -> insert();
            case "UPDATE" -> update();
            case "DELETE" -> delete();
            case "MERGE" -> merge();
            case "CREATE", "ALTER" -> create();
            case "DROP" -> other(Kind.DROP);
            case "TRUNCATE" -> other(Kind.TRUNCATE);
            case "BEGIN" -> begin();
            case "IF" -> conditional(Kind.IF);
            case "WHILE" -> conditional(Kind.WHILE);
            case "DECLARE" -> declare();
            case "SET" -> set();
            case "EXEC", "EXECUTE" -> exec();
            case "GRANT", "DENY", "REVOKE" -> permission();
            case "OPEN", "CLOSE", "DEALLOCATE" -> cursorOperation();
            case "FETCH" -> fetch();
            case "COMMIT", "ROLLBACK", "SAVE" -> transaction();
            case "RETURN" -> {
                pos++;
                List<TsqlNode> value = new ArrayList<>();
                if (is("SELECT") || is("WITH")) {
                    value.add(is("WITH") ? with() : query());
                } else if (startsValue()) {
                    value.add(expression());
                }
                yield node(Kind.RETURN, from, value);
            }
            case "PRINT" -> {
                pos++;
                yield node(Kind.PRINT, from, List.of(expression()));
            }
            case "THROW" -> thrown();
            case "BREAK", "CONTINUE" -> {
                pos++;
                yield node(Kind.OTHER, from, w, List.of());
            }
            default -> {
                if (word(1).equals(":")) {
                    pos += 2;
                    yield node(Kind.LABEL, from, w, List.of());
                }
                if (STARTERS.contains(w) || w.equals("RAISERROR")) {
                    yield other(Kind.OTHER);
                }
                throw unknown();
            }
        };
        depth--;
        return made;
    }

    private boolean startsValue() {
        Token t = token(0);
        if (t == null || t.type() == Type.SYMBOL) {
            return isAny("(", "-", "+", "~");
        }
        return t.type() != Type.WORD || isAny("NULL", "CASE")
                || !STARTERS.contains(t.word()) && !isAny("END", "ELSE", "GO", "WITH");
    }

    private TsqlNode other(Kind kind) {
        int from = pos++;
        // La parola dopo il verbo fa parte dell'istruzione: DROP VIEW, DISABLE TRIGGER.
        if (!eof() && !is(";")) {
            pos++;
        }
        skip(false);
        return node(kind, from, tokens.get(from).word(), List.of());
    }

    private TsqlNode with() {
        int from = pos++;
        List<TsqlNode> children = new ArrayList<>();
        do {
            if (!type(Type.WORD) && !type(Type.QUOTED) || isAny("XMLNAMESPACES", "CHANGE_TRACKING_CONTEXT")) {
                throw unknown();
            }
            int cte = pos++;
            String name = tokens.get(cte).text();
            if (is("(")) {
                balanced();
            }
            expect("AS", "SELECT", "(");
            expect("(", "SELECT");
            TsqlNode body = query();
            close();
            children.add(node(Kind.CTE, cte, name, List.of(body)));
        } while (accept(","));
        TsqlNode main = switch (word(0)) {
            case "SELECT", "(" -> query();
            case "INSERT" -> insert();
            case "UPDATE" -> update();
            case "DELETE" -> delete();
            case "MERGE" -> merge();
            default -> {
                if (eof() || is(";")) {
                    throw error("SELECT");
                }
                throw unknown();
            }
        };
        children.add(main);
        return node(main.kind(), from, children);
    }

    // ---- interrogazioni

    private TsqlNode query() {
        enter();
        int from = pos;
        List<TsqlNode> parts = new ArrayList<>();
        term(parts);
        while (isAny("UNION", "EXCEPT", "INTERSECT")) {
            pos++;
            accept("ALL");
            if (!is("SELECT") && !is("(")) {
                if (eof() || is(";") || is(")")) {
                    throw error("SELECT");
                }
                throw unknown();
            }
            term(parts);
        }
        tail(parts);
        depth--;
        return node(Kind.SELECT, from, parts);
    }

    private void term(List<TsqlNode> parts) {
        if (accept("(")) {
            parts.add(query());
            close();
            return;
        }
        if (!accept("SELECT")) {
            throw unknown();
        }
        acceptAll("ALL", "DISTINCT");
        top();
        do {
            parts.add(selectItem());
        } while (accept(","));
        if (is("INTO")) {
            int from = pos++;
            parts.add(node(Kind.INTO, from, List.of(name())));
            if (accept("ON")) {
                name();
            }
        }
        if (is("FROM")) {
            parts.add(from());
        }
        filters(parts);
    }

    private void filters(List<TsqlNode> parts) {
        if (is("WHERE")) {
            int from = pos++;
            parts.add(node(Kind.WHERE, from, List.of(expression())));
        }
        if (is("GROUP") && word(1).equals("BY")) {
            int from = pos;
            pos += 2;
            accept("ALL");
            List<TsqlNode> keys = new ArrayList<>();
            do {
                if (is("(") && word(1).equals(")")) {
                    pos += 2;
                } else if (is("GROUPING") && word(1).equals("SETS")) {
                    pos += 2;
                    balanced();
                } else {
                    keys.add(expression());
                }
            } while (accept(","));
            if (accept("WITH")) {
                if (is("(")) {
                    balanced();
                } else {
                    pos++;
                }
            }
            parts.add(node(Kind.GROUP_BY, from, keys));
        }
        if (is("HAVING")) {
            int from = pos++;
            parts.add(node(Kind.HAVING, from, List.of(expression())));
        }
        if (is("WINDOW")) {
            pos++;
            do {
                pos++;
                expect("AS", "(");
                balanced();
            } while (accept(","));
        }
    }

    private void top() {
        if (accept("TOP")) {
            if (is("(")) {
                pos++;
                expression();
                close();
            } else if (type(Type.NUMBER) || type(Type.VARIABLE)) {
                pos++;
            } else if (eof() || NO_VALUE.contains(word(0))) {
                throw error("");
            } else {
                throw unknown();
            }
            accept("PERCENT");
            if (is("WITH") && word(1).equals("TIES")) {
                pos += 2;
            }
        }
    }

    private void tail(List<TsqlNode> parts) {
        if (is("ORDER") && word(1).equals("BY")) {
            parts.add(orderBy());
            if (accept("OFFSET")) {
                expression();
                acceptAll("ROW", "ROWS");
                if (accept("FETCH")) {
                    acceptAll("FIRST", "NEXT");
                    expression();
                    acceptAll("ROW", "ROWS", "ONLY");
                }
            }
        }
        if (is("FOR") && (word(1).equals("XML") || word(1).equals("JSON"))) {
            int from = pos;
            pos += 2;
            String format = tokens.get(from + 1).word();
            do {
                if (eof() || is(";")) {
                    throw error("");
                }
                pos++;
                while (!eof() && !isAny(",", ";", ")") && !STARTERS.contains(word(0)) && !isAny("END", "ELSE",
                        "OPTION", "UNION")) {
                    if (is("(")) {
                        balanced();
                    } else {
                        pos++;
                    }
                }
            } while (accept(","));
            parts.add(node(Kind.FOR, from, format, List.of()));
        } else if (is("FOR") && word(1).equals("BROWSE")) {
            pos += 2;
        }
        if (is("OPTION") && word(1).equals("(")) {
            int from = pos++;
            balanced();
            parts.add(node(Kind.OPTION, from, List.of()));
        }
    }

    private TsqlNode orderBy() {
        int from = pos;
        pos += 2;
        List<TsqlNode> keys = new ArrayList<>();
        do {
            keys.add(expression());
            acceptAll("ASC", "DESC");
        } while (accept(","));
        return node(Kind.ORDER_BY, from, keys);
    }

    private boolean alias() {
        return type(Type.QUOTED) || type(Type.WORD) && !RESERVED.contains(word(0)) && !word(1).equals(":");
    }

    private TsqlNode selectItem() {
        int from = pos;
        String alias = "";
        if (accept("*")) {
            return node(Kind.SELECT_ITEM, from, "*", List.of());
        }
        if ((type(Type.WORD) || type(Type.QUOTED) || type(Type.STRING) || type(Type.VARIABLE))
                && isAssign(word(1))) {
            alias = token(0).text();
            pos += 2;
        }
        TsqlNode value = expression();
        if (accept("AS")) {
            if (!alias() && !type(Type.STRING)) {
                if (eof() || NO_VALUE.contains(word(0))) {
                    throw error("");
                }
                throw unknown();
            }
            alias = token(0).text();
            pos++;
        } else if (alias() || type(Type.STRING)) {
            alias = token(0).text();
            pos++;
        }
        return node(Kind.SELECT_ITEM, from, alias, List.of(value));
    }

    private static boolean isAssign(String w) {
        return w.length() <= 2 && w.endsWith("=") && (w.length() == 1 || "+-*/%&|^".indexOf(w.charAt(0)) >= 0);
    }

    private TsqlNode from() {
        int from = pos++;
        List<TsqlNode> sources = new ArrayList<>();
        do {
            sources.add(tableSource());
        } while (accept(","));
        return node(Kind.FROM, from, sources);
    }

    private TsqlNode tableSource() {
        enter();
        int from = pos;
        TsqlNode source = tablePrimary();
        while (true) {
            if (is("CROSS") && (word(1).equals("JOIN") || word(1).equals("APPLY"))
                    || is("OUTER") && word(1).equals("APPLY")) {
                Kind kind = word(1).equals("APPLY") ? Kind.APPLY : Kind.JOIN;
                String text = word(0);
                pos += 2;
                source = node(kind, from, text, List.of(source, tablePrimary()));
            } else if (joinAhead()) {
                String text = word(0);
                acceptAll("INNER", "LEFT", "RIGHT", "FULL", "OUTER", "LOOP", "HASH", "MERGE", "REMOTE", "REDUCE",
                        "REPLICATE", "REDISTRIBUTE");
                pos++;
                TsqlNode right = tableSource();
                expect("ON", "WHERE", "GROUP", "ORDER", "UNION", ")", "SELECT");
                source = node(Kind.JOIN, from, text, List.of(source, right, expression()));
            } else if (isAny("PIVOT", "UNPIVOT") && word(1).equals("(")) {
                String text = word(0);
                pos++;
                balanced();
                accept("AS");
                if (alias()) {
                    pos++;
                } else if (eof() || is(";") || is("WHERE")) {
                    throw error("");
                }
                source = node(Kind.PIVOT, from, text, List.of(source));
            } else {
                depth--;
                return source;
            }
        }
    }

    private boolean joinAhead() {
        int i = 0;
        if (word(0).equals("INNER")) {
            i = 1;
        } else if (isAny("LEFT", "RIGHT", "FULL")) {
            i = word(1).equals("OUTER") ? 2 : 1;
        }
        if (JOIN_HINTS.contains(word(i))
                && i > 0) {
            i++;
        }
        return word(i).equals("JOIN");
    }

    private TsqlNode tablePrimary() {
        int from = pos;
        List<TsqlNode> children = new ArrayList<>();
        String text = "";
        if (accept("(")) {
            if (isAny("SELECT", "WITH")) {
                children.add(query());
            } else if (accept("VALUES")) {
                children.add(rows(pos - 1));
            } else if (is("(")) {
                // Una query o un join tra parentesi: non si decide guardando poco avanti.
                pos--;
                balanced();
            } else {
                children.add(tableSource());
            }
            // Il ramo che salta le parentesi le ha già chiuse.
            if (!tokens.get(from + 1).word().equals("(")) {
                close();
            }
        } else if (type(Type.WORD) && !RESERVED.contains(word(0)) || type(Type.QUOTED) || type(Type.VARIABLE)
                || type(Type.WORD) && word(1).equals("(") || type(Type.SYMBOL) && is(".")) {
            TsqlNode named = name();
            text = named.text();
            if (is("::")) {
                throw unknown();
            }
            if (is("(")) {
                boolean hint = isHint(word(1));
                balanced();
                if (!hint && is("WITH") && word(1).equals("(")) {
                    pos++;
                    balanced();
                }
            }
            children.add(named);
        } else if (eof() || NO_VALUE.contains(word(0))) {
            throw error("");
        } else {
            throw unknown();
        }
        if (is("FOR") && word(1).equals("SYSTEM_TIME")) {
            pos += 2;
            if (accept("AS")) {
                expect("OF");
                primary();
            } else if (accept("BETWEEN")) {
                additive();
                expect("AND");
                additive();
            } else if (accept("FROM")) {
                primary();
                expect("TO");
                primary();
            } else if (accept("CONTAINED")) {
                expect("IN", "(");
                balanced();
            } else if (!accept("ALL")) {
                throw unknown();
            }
        }
        boolean as = accept("AS");
        if (alias() && !(is("FOR") || is("OPTION"))) {
            text = token(0).text();
            pos++;
            if (is("(") && !isHint(word(1))) {
                balanced();
            }
        } else if (as) {
            if (eof() || NO_VALUE.contains(word(0))) {
                throw error("");
            }
            throw unknown();
        }
        if (is("TABLESAMPLE")) {
            pos++;
            accept("SYSTEM");
            balanced();
            if (accept("REPEATABLE")) {
                balanced();
            }
        }
        if (is("WITH") && word(1).equals("(") || is("(") && isHint(word(1))) {
            int hint = pos;
            accept("WITH");
            balanced();
            children.add(node(Kind.HINT, hint, List.of()));
        }
        return node(Kind.TABLE, from, text, children);
    }

    private static boolean isHint(String w) {
        return TABLE_HINTS.contains(w);
    }

    /** Un nome anche a più parti: {@code db..t}, {@code a.[b]}, {@code @t}. */
    private TsqlNode name() {
        int from = pos;
        while (accept(".")) {
            // parti vuote iniziali
        }
        if (!type(Type.WORD) && !type(Type.QUOTED) && !type(Type.VARIABLE) && !type(Type.STRING)
                || type(Type.WORD) && NAME_STOPS.contains(word(0))) {
            if (eof() || NO_VALUE.contains(word(0))) {
                throw error("");
            }
            throw unknown();
        }
        StringBuilder text = new StringBuilder(token(0).text());
        pos++;
        while (is(".")) {
            while (accept(".")) {
                text.append('.');
            }
            if (!type(Type.WORD) && !type(Type.QUOTED)) {
                if (eof() || NO_VALUE.contains(word(0))) {
                    throw error("");
                }
                throw unknown();
            }
            text.append(token(0).text());
            pos++;
        }
        return node(Kind.NAME, from, text.toString(), List.of());
    }

    // ---- modifiche

    private TsqlNode insert() {
        int from = pos++;
        if (is("BULK")) {
            throw unknown();
        }
        top();
        accept("INTO");
        List<TsqlNode> parts = new ArrayList<>();
        parts.add(target());
        if (is("(") && !word(1).equals("SELECT")) {
            balanced();
        }
        output(parts);
        if (accept("DEFAULT")) {
            expect("VALUES");
        } else if (is("VALUES")) {
            int values = pos++;
            parts.add(rows(values));
        } else if (isAny("SELECT", "(")) {
            parts.add(query());
        } else if (is("WITH")) {
            parts.add(with());
        } else if (isAny("EXEC", "EXECUTE")) {
            parts.add(exec());
        } else if (eof() || is(";")) {
            throw error("VALUES");
        } else {
            throw unknown();
        }
        tail(parts);
        return node(Kind.INSERT, from, parts);
    }

    private TsqlNode rows(int from) {
        List<TsqlNode> rows = new ArrayList<>();
        do {
            if (!is("(")) {
                if (eof() || is(";") || type(Type.NUMBER) || type(Type.STRING) || type(Type.VARIABLE)) {
                    throw error("(");
                }
                throw unknown();
            }
            int row = pos++;
            List<TsqlNode> values = new ArrayList<>();
            do {
                values.add(expression());
            } while (accept(","));
            close();
            rows.add(node(Kind.LIST, row, values));
        } while (accept(","));
        return node(Kind.VALUES, from, rows);
    }

    /** La tabella modificata, con i suoi suggerimenti. */
    private TsqlNode target() {
        int from = pos;
        TsqlNode name = name();
        if (name.text().toUpperCase(java.util.Locale.ROOT).startsWith("OPEN") && is("(")) {
            balanced();
        }
        if (is("WITH") && word(1).equals("(") || is("(") && isHint(word(1))) {
            accept("WITH");
            balanced();
        }
        return node(Kind.TABLE, from, name.text(), List.of(name));
    }

    private void output(List<TsqlNode> parts) {
        while (is("OUTPUT")) {
            int from = pos++;
            List<TsqlNode> items = new ArrayList<>();
            do {
                items.add(selectItem());
            } while (accept(","));
            if (accept("INTO")) {
                items.add(name());
                if (is("(") && !word(1).equals("SELECT")) {
                    balanced();
                }
            }
            parts.add(node(Kind.OUTPUT, from, items));
        }
    }

    private void assignments(List<TsqlNode> parts) {
        do {
            int from = pos;
            TsqlNode left = name();
            if (is("(")) {
                // colonna.WRITE(…) e i metodi che modificano
                balanced();
                parts.add(node(Kind.ASSIGNMENT, from, List.of(left)));
                continue;
            }
            if (!isAssign(word(0))) {
                if (eof() || isAny(";", ",", "WHERE", "FROM") || type(Type.NUMBER) || type(Type.STRING)) {
                    throw error("=");
                }
                throw unknown();
            }
            pos++;
            TsqlNode value = expression();
            if (isAssign(word(0))) {
                pos++;
                value = expression();
            }
            parts.add(node(Kind.ASSIGNMENT, from, left.text(), List.of(value)));
        } while (accept(","));
    }

    private void whereCurrent(List<TsqlNode> parts) {
        if (is("WHERE") && word(1).equals("CURRENT") && word(2).equals("OF")) {
            pos += 3;
            accept("GLOBAL");
            name();
        } else if (is("WHERE")) {
            int from = pos++;
            parts.add(node(Kind.WHERE, from, List.of(expression())));
        }
    }

    private TsqlNode update() {
        int from = pos++;
        if (is("STATISTICS")) {
            pos--;
            return other(Kind.OTHER);
        }
        top();
        if (RESERVED.contains(word(0)) && !type(Type.QUOTED)) {
            throw unknown();
        }
        List<TsqlNode> parts = new ArrayList<>();
        parts.add(target());
        expect("SET", "WHERE", "FROM");
        assignments(parts);
        output(parts);
        if (is("FROM")) {
            parts.add(from());
        }
        whereCurrent(parts);
        tail(parts);
        return node(Kind.UPDATE, from, parts);
    }

    private TsqlNode delete() {
        int from = pos++;
        top();
        accept("FROM");
        if (RESERVED.contains(word(0)) && !eof() && !isAny("WHERE", "FROM") && !isAny("OPENQUERY", "OPENROWSET")) {
            throw unknown();
        }
        List<TsqlNode> parts = new ArrayList<>();
        parts.add(target());
        output(parts);
        if (is("FROM")) {
            parts.add(from());
        }
        whereCurrent(parts);
        tail(parts);
        return node(Kind.DELETE, from, parts);
    }

    private TsqlNode merge() {
        int from = pos++;
        top();
        accept("INTO");
        List<TsqlNode> parts = new ArrayList<>();
        parts.add(target());
        accept("AS");
        if (alias() && !is("USING")) {
            pos++;
        }
        expect("USING", "ON", "WHEN");
        parts.add(tableSource());
        expect("ON", "WHEN");
        parts.add(expression());
        if (!is("WHEN")) {
            if (eof() || is(";")) {
                throw error("WHEN");
            }
            throw unknown();
        }
        while (is("WHEN")) {
            int when = pos++;
            List<TsqlNode> action = new ArrayList<>();
            accept("NOT");
            expect("MATCHED", "THEN", "AND");
            if (accept("BY")) {
                acceptAll("TARGET", "SOURCE");
            }
            if (accept("AND")) {
                action.add(expression());
            }
            expect("THEN", "UPDATE", "DELETE", "INSERT", "WHEN");
            if (accept("UPDATE")) {
                expect("SET", "WHERE");
                assignments(action);
            } else if (accept("INSERT")) {
                if (is("(")) {
                    balanced();
                }
                if (accept("DEFAULT")) {
                    expect("VALUES");
                } else {
                    expect("VALUES", "WHEN", "OUTPUT");
                    action.add(rows(pos - 1));
                }
            } else if (!accept("DELETE")) {
                if (eof() || isAny(";", "WHEN")) {
                    throw error("UPDATE");
                }
                throw unknown();
            }
            parts.add(node(Kind.WHEN, when, action));
        }
        output(parts);
        tail(parts);
        return node(Kind.MERGE, from, parts);
    }

    // ---- DDL

    private TsqlNode create() {
        int from = pos;
        pos++;
        if (is("OR") && word(1).equals("ALTER")) {
            pos += 2;
        }
        acceptAll("UNIQUE", "CLUSTERED", "NONCLUSTERED", "PRIMARY", "XML", "SPATIAL", "COLUMNSTORE");
        boolean create = tokens.get(from).word().equals("CREATE");
        switch (word(0)) {
            case "TABLE" -> {
                return create ? createTable(from) : alterTable(from);
            }
            case "INDEX" -> {
                pos++;
                return create ? index(from) : rest(Kind.CREATE_INDEX, from);
            }
            case "VIEW" -> {
                pos++;
                return view(from);
            }
            case "PROC", "PROCEDURE" -> {
                pos++;
                return module(Kind.PROCEDURE, from);
            }
            case "FUNCTION" -> {
                pos++;
                return module(Kind.FUNCTION, from);
            }
            case "TRIGGER" -> {
                pos++;
                return module(Kind.TRIGGER, from);
            }
            case "TYPE" -> {
                pos++;
                return rest(Kind.TYPE, from);
            }
            default -> {
                pos = from;
                return other(Kind.OTHER);
            }
        }
    }

    private TsqlNode rest(Kind kind, int from) {
        TsqlNode name = name();
        skip(false);
        return node(kind, from, name.text(), List.of(name));
    }

    private TsqlNode createTable(int from) {
        pos++;
        TsqlNode name = name();
        List<TsqlNode> columns = new ArrayList<>();
        if (accept("(")) {
            while (!accept(")")) {
                int column = pos;
                String text = word(0);
                int parens = 0;
                while (!eof() && (parens > 0 || !is(",") && !is(")"))) {
                    // Un punto e virgola qui vuol dire che la parentesi non si è chiusa.
                    if (is(";")) {
                        throw error(")");
                    }
                    parens += is("(") ? 1 : is(")") ? -1 : 0;
                    pos++;
                }
                if (pos == column) {
                    throw error("");
                }
                columns.add(node(Kind.COLUMN, column, text, List.of()));
                if (!accept(",") && !is(")")) {
                    throw error(")");
                }
            }
        }
        skip(false);
        return node(Kind.CREATE_TABLE, from, name.text(), columns);
    }

    private TsqlNode alterTable(int from) {
        pos++;
        TsqlNode name = name();
        // Le azioni cominciano con parole che altrove aprono un'istruzione.
        if (accept("WITH")) {
            pos++;
        }
        if (isAny("ADD", "DROP", "ALTER", "SET", "ENABLE", "DISABLE", "CHECK", "NOCHECK")) {
            pos++;
        }
        if (!eof() && !is(";")) {
            pos++;
        }
        skip(false);
        return node(Kind.ALTER_TABLE, from, name.text(), List.of(name));
    }

    private TsqlNode index(int from) {
        TsqlNode name = name();
        if (!is("ON") && word(1).equals("(")) {
            throw error("ON");
        }
        expect("ON", "(");
        TsqlNode table = name();
        if (is("(")) {
            balanced();
        }
        skip(false);
        return node(Kind.CREATE_INDEX, from, name.text(), List.of(table));
    }

    private TsqlNode view(int from) {
        TsqlNode name = name();
        if (is("(")) {
            balanced();
        }
        while (!eof() && !isAny("AS", "SELECT")) {
            pos++;
        }
        expect("AS", "SELECT");
        TsqlNode body = is("WITH") ? with() : query();
        if (is("WITH") && word(1).equals("CHECK")) {
            pos += 3;
        }
        return node(Kind.VIEW, from, name.text(), List.of(body));
    }

    /** Procedure, funzioni e trigger: dell'intestazione interessa solo dove comincia il corpo. */
    private TsqlNode module(Kind kind, int from) {
        TsqlNode name = name();
        int parens = 0;
        while (!eof()) {
            String w = word(0);
            parens += w.equals("(") ? 1 : w.equals(")") ? -1 : 0;
            if (parens == 0) {
                String before = word(-1);
                boolean parameter = token(-1).type() == Type.VARIABLE;
                if (w.equals("AS") && !parameter && !before.equals("EXEC") && !before.equals("EXECUTE")) {
                    pos++;
                    break;
                }
                if (kind == Kind.FUNCTION && (w.equals("BEGIN") || w.equals("RETURN"))) {
                    break;
                }
                if (kind == Kind.PROCEDURE && (w.equals("BEGIN") || w.equals("SELECT"))) {
                    throw error("AS");
                }
            }
            pos++;
        }
        if (eof()) {
            throw error("AS");
        }
        List<TsqlNode> body = new ArrayList<>();
        if (is("EXTERNAL")) {
            skip(false);
        }
        while (!eof()) {
            statementInto(body);
            if (is("END") || is("ELSE")) {
                pos++;
            }
        }
        return node(kind, from, name.text(), body);
    }

    // ---- codice procedurale

    private TsqlNode begin() {
        int from = pos++;
        if (isAny("TRAN", "TRANSACTION", "DISTRIBUTED")) {
            pos = from;
            return transaction();
        }
        if (isAny("DIALOG", "CONVERSATION")) {
            pos = from;
            return other(Kind.OTHER);
        }
        String kind = isAny("TRY", "CATCH") ? word(0) : "";
        if (!kind.isEmpty()) {
            pos++;
        } else if (accept("ATOMIC")) {
            expect("WITH", "(");
            balanced();
        }
        List<TsqlNode> body = new ArrayList<>();
        while (!eof() && !is("END")) {
            if (is("ELSE")) {
                throw unknown();
            }
            statementInto(body);
        }
        // Un END che manca lo segnala TsqlChecker.
        if (accept("END") && !kind.isEmpty() && !accept(kind)) {
            throw unknown();
        }
        return node(kind.equals("TRY") ? Kind.TRY : kind.equals("CATCH") ? Kind.CATCH : Kind.BLOCK, from, body);
    }

    private TsqlNode conditional(Kind kind) {
        int from = pos++;
        List<TsqlNode> parts = new ArrayList<>();
        parts.add(expression());
        while (accept(";")) {
            // il punto e virgola dopo la condizione è tollerato altrove: non è un errore qui
        }
        if (eof() || is("END") || is("ELSE")) {
            throw error("BEGIN");
        }
        statementInto(parts);
        if (kind == Kind.IF) {
            int back = pos;
            while (accept(";")) {
                // prima di ELSE
            }
            if (accept("ELSE")) {
                if (eof() || is("END")) {
                    throw error("BEGIN");
                }
                statementInto(parts);
            } else {
                pos = back;
            }
        }
        return node(kind, from, parts);
    }

    private void dataType() {
        if (!type(Type.WORD) && !type(Type.QUOTED)) {
            if (eof() || NO_VALUE.contains(word(0)) || is("=")) {
                throw error("");
            }
            throw unknown();
        }
        name();
        acceptAll("VARYING", "PRECISION");
        if (is("(")) {
            balanced();
        }
    }

    private TsqlNode declare() {
        int from = pos++;
        List<TsqlNode> parts = new ArrayList<>();
        if (!type(Type.VARIABLE)) {
            return cursor(from);
        }
        do {
            if (!type(Type.VARIABLE)) {
                if (eof() || is(";")) {
                    throw error("");
                }
                throw unknown();
            }
            int item = pos;
            String text = token(0).text();
            pos++;
            accept("AS");
            List<TsqlNode> value = new ArrayList<>();
            if (accept("TABLE")) {
                if (!is("(")) {
                    throw error("(");
                }
                balanced();
            } else if (!accept("CURSOR")) {
                dataType();
                acceptAll("NOT", "NULL");
                if (accept("COLLATE")) {
                    pos++;
                }
                if (accept("=")) {
                    value.add(expression());
                }
            }
            parts.add(node(Kind.VARIABLE, item, text, value));
        } while (accept(","));
        return node(Kind.DECLARE, from, parts);
    }

    private TsqlNode cursor(int from) {
        if (!type(Type.WORD) && !type(Type.QUOTED)) {
            throw unknown();
        }
        String name = token(0).text();
        pos++;
        acceptAll("INSENSITIVE", "SCROLL");
        expect("CURSOR");
        return node(Kind.CURSOR, from, name, List.of(cursorBody()));
    }

    private TsqlNode cursorBody() {
        acceptAll("LOCAL", "GLOBAL", "FORWARD_ONLY", "SCROLL", "STATIC", "KEYSET", "DYNAMIC", "FAST_FORWARD",
                "READ_ONLY", "SCROLL_LOCKS", "OPTIMISTIC", "TYPE_WARNING");
        expect("FOR", "SELECT");
        TsqlNode body = is("WITH") ? with() : query();
        if (is("FOR") && word(1).equals("READ")) {
            pos += 3;
        } else if (is("FOR") && word(1).equals("UPDATE")) {
            pos += 2;
            if (accept("OF")) {
                do {
                    name();
                } while (accept(","));
            }
        }
        return body;
    }

    private TsqlNode set() {
        int from = pos++;
        if (!type(Type.VARIABLE)) {
            if (eof() || is(";")) {
                throw error("");
            }
            pos++;
            skip(true);
            return node(Kind.SET, from, List.of());
        }
        TsqlNode variable = leaf(Kind.VARIABLE);
        if (is(".") || is("::")) {
            throw unknown();
        }
        if (!isAssign(word(0))) {
            if (eof() || is(";") || type(Type.NUMBER) || type(Type.STRING)) {
                throw error("=");
            }
            throw unknown();
        }
        pos++;
        TsqlNode value = accept("CURSOR") ? cursorBody() : expression();
        return node(Kind.SET, from, variable.text(), List.of(variable, value));
    }

    private TsqlNode exec() {
        int from = pos++;
        if (is("AS")) {
            pos++;
            skip(true);
            return node(Kind.EXEC, from, "AS", List.of());
        }
        List<TsqlNode> parts = new ArrayList<>();
        String text = "";
        if (is("(")) {
            pos++;
            do {
                parts.add(expression());
            } while (accept(","));
            close();
            if (accept("AS")) {
                pos++;
                expect("=");
                primary();
            }
        } else {
            if (type(Type.VARIABLE) && word(1).equals("=")) {
                pos += 2;
            }
            TsqlNode name = name();
            text = name.text();
            if (is(";") && token(1) != null && token(1).type() == Type.NUMBER) {
                pos += 2;
            }
            Token t = token(0);
            if (t != null && (t.type() == Type.STRING || t.type() == Type.NUMBER || t.type() == Type.VARIABLE
                    || t.type() == Type.QUOTED && !t.firstOnLine() || t.word().equals("-") || isAny("DEFAULT", "NULL")
                    || t.type() == Type.WORD && !t.firstOnLine() && !RESERVED.contains(t.word())
                            && !STARTERS.contains(t.word()))) {
                do {
                    if (type(Type.VARIABLE) && word(1).equals("=")) {
                        pos += 2;
                    }
                    if (!accept("DEFAULT")) {
                        parts.add(expression());
                    }
                    acceptAll("OUTPUT", "OUT");
                } while (accept(","));
            }
        }
        if (accept("AT")) {
            accept("DATA_SOURCE");
            name();
        }
        if (is("WITH") && (word(1).equals("RECOMPILE") || word(1).equals("RESULT"))) {
            pos++;
            skip(false);
        }
        return node(Kind.EXEC, from, text, parts);
    }

    private TsqlNode permission() {
        int from = pos++;
        while (!eof() && !isAny("TO", "FROM", ";", "AS")) {
            if (is("(")) {
                balanced();
            } else {
                pos++;
            }
        }
        if (!accept("TO") && !accept("FROM")) {
            throw unknown();
        }
        List<TsqlNode> principals = new ArrayList<>();
        do {
            principals.add(name());
        } while (accept(","));
        if (accept("WITH")) {
            expect("GRANT");
            expect("OPTION");
        }
        accept("CASCADE");
        if (accept("AS")) {
            name();
        }
        return node(Kind.PERMISSION, from, tokens.get(from).word(), principals);
    }

    private TsqlNode cursorOperation() {
        int from = pos++;
        if (isAny("SYMMETRIC", "MASTER")) {
            skip(false);
            return node(Kind.OTHER, from, List.of());
        }
        accept("GLOBAL");
        TsqlNode name = name();
        return node(Kind.CURSOR, from, tokens.get(from).word(), List.of(name));
    }

    private TsqlNode fetch() {
        int from = pos++;
        if (acceptOne("NEXT", "PRIOR", "FIRST", "LAST")) {
            expect("FROM");
        } else if (acceptOne("ABSOLUTE", "RELATIVE")) {
            accept("-");
            pos++;
            expect("FROM");
        } else {
            accept("FROM");
        }
        accept("GLOBAL");
        TsqlNode name = name();
        if (accept("INTO")) {
            do {
                if (!type(Type.VARIABLE)) {
                    if (eof() || is(";")) {
                        throw error("");
                    }
                    throw unknown();
                }
                pos++;
            } while (accept(","));
        }
        return node(Kind.CURSOR, from, "FETCH", List.of(name));
    }

    private boolean acceptOne(String... ws) {
        if (isAny(ws)) {
            pos++;
            return true;
        }
        return false;
    }

    private TsqlNode transaction() {
        int from = pos++;
        accept("DISTRIBUTED");
        boolean tran = acceptOne("TRAN", "TRANSACTION", "WORK");
        if (tran && (type(Type.VARIABLE) || type(Type.QUOTED)
                || type(Type.WORD) && !token(0).firstOnLine() && !RESERVED.contains(word(0))
                        && !STARTERS.contains(word(0)))) {
            pos++;
        }
        if (is("WITH") && (word(1).equals("(") || word(1).equals("MARK"))) {
            pos++;
            if (is("(")) {
                balanced();
            } else {
                pos++;
                if (type(Type.STRING) || type(Type.VARIABLE)) {
                    pos++;
                }
            }
        }
        return node(Kind.TRANSACTION, from, tokens.get(from).word(), List.of());
    }

    private TsqlNode thrown() {
        int from = pos++;
        List<TsqlNode> values = new ArrayList<>();
        if (type(Type.NUMBER) || type(Type.VARIABLE)) {
            do {
                values.add(expression());
            } while (accept(","));
        }
        return node(Kind.THROW, from, values);
    }

    // ---- espressioni

    private TsqlNode expression() {
        enter();
        int from = pos;
        TsqlNode left = conjunction();
        while (accept("OR")) {
            left = node(Kind.BINARY, from, "OR", List.of(left, conjunction()));
        }
        depth--;
        return left;
    }

    private TsqlNode conjunction() {
        int from = pos;
        TsqlNode left = negation();
        while (accept("AND")) {
            left = node(Kind.BINARY, from, "AND", List.of(left, negation()));
        }
        return left;
    }

    private TsqlNode negation() {
        int from = pos;
        int nots = 0;
        while (accept("NOT")) {
            nots++;
        }
        TsqlNode inner = predicate();
        return nots == 0 ? inner : node(Kind.UNARY, from, "NOT", List.of(inner));
    }

    private TsqlNode predicate() {
        int from = pos;
        TsqlNode left = additive();
        while (true) {
            String w = word(0);
            if (COMPARE.contains(w)) {
                pos++;
                acceptAll("ALL", "ANY", "SOME");
                left = node(Kind.PREDICATE, from, w, List.of(left, additive()));
            } else if (w.equals("IS")) {
                pos++;
                accept("NOT");
                if (accept("DISTINCT")) {
                    expect("FROM");
                    left = node(Kind.PREDICATE, from, "IS DISTINCT", List.of(left, additive()));
                } else if (accept("NULL")) {
                    left = node(Kind.PREDICATE, from, "IS NULL", List.of(left));
                } else if (eof() || is(";") || is(")") || type(Type.NUMBER) || type(Type.STRING)) {
                    throw error("NULL");
                } else {
                    throw unknown();
                }
            } else if (w.equals("NOT") && NEGATED.contains(word(1))) {
                pos++;
            } else if (w.equals("IN")) {
                pos++;
                if (!is("(")) {
                    if (eof() || type(Type.NUMBER) || type(Type.STRING) || type(Type.VARIABLE)) {
                        throw error("(");
                    }
                    throw unknown();
                }
                left = node(Kind.PREDICATE, from, "IN", List.of(left, primary()));
            } else if (w.equals("LIKE")) {
                pos++;
                TsqlNode pattern = additive();
                if (accept("ESCAPE")) {
                    additive();
                }
                left = node(Kind.PREDICATE, from, "LIKE", List.of(left, pattern));
            } else if (w.equals("BETWEEN")) {
                pos++;
                TsqlNode low = additive();
                expect("AND", ")", "WHERE", "GROUP", "ORDER", "THEN", "OR");
                left = node(Kind.PREDICATE, from, "BETWEEN", List.of(left, low, additive()));
            } else {
                return left;
            }
        }
    }

    private TsqlNode additive() {
        int from = pos;
        TsqlNode left = multiplicative();
        while (isAny("+", "-", "&", "|", "^", "||")) {
            String operator = word(0);
            pos++;
            left = node(Kind.BINARY, from, operator, List.of(left, multiplicative()));
        }
        return left;
    }

    private TsqlNode multiplicative() {
        int from = pos;
        TsqlNode left = unary();
        while (isAny("*", "/", "%", "<<", ">>")) {
            String operator = word(0);
            pos++;
            left = node(Kind.BINARY, from, operator, List.of(left, unary()));
        }
        return left;
    }

    private TsqlNode unary() {
        int from = pos;
        if (isAny("-", "+", "~")) {
            enter();
            String operator = word(0);
            pos++;
            TsqlNode inner = unary();
            depth--;
            return node(Kind.UNARY, from, operator, List.of(inner));
        }
        return postfix();
    }

    private TsqlNode postfix() {
        int from = pos;
        TsqlNode value = primary();
        while (true) {
            if (is("COLLATE")) {
                pos++;
                name();
            } else if (is("AT") && word(1).equals("TIME") && word(2).equals("ZONE")) {
                pos += 3;
                primary();
            } else if (is("WITHIN") && word(1).equals("GROUP")) {
                pos += 2;
                balanced();
            } else if ((is("IGNORE") || is("RESPECT")) && word(1).equals("NULLS")) {
                pos += 2;
            } else if (is("OVER")) {
                int over = pos++;
                if (is("(")) {
                    value = node(Kind.CALL, from, value.text(), List.of(value, window(over)));
                } else {
                    name();
                }
            } else if (is(".") && !eof()) {
                pos++;
                if (!accept("*")) {
                    name();
                    if (is("(")) {
                        arguments();
                    }
                }
            } else {
                return value;
            }
        }
    }

    private TsqlNode window(int from) {
        pos++;
        List<TsqlNode> parts = new ArrayList<>();
        if (alias() && !isAny("PARTITION", "ROWS", "RANGE")) {
            pos++;
        }
        if (is("PARTITION") && word(1).equals("BY")) {
            pos += 2;
            do {
                parts.add(expression());
            } while (accept(","));
        }
        if (is("ORDER") && word(1).equals("BY")) {
            parts.add(orderBy());
        }
        if (isAny("ROWS", "RANGE")) {
            while (!eof() && !isAny(")", ";", "FROM")) {
                pos++;
            }
        }
        close();
        return node(Kind.OVER, from, parts);
    }

    private List<TsqlNode> arguments() {
        List<TsqlNode> values = new ArrayList<>();
        pos++;
        if (accept(")")) {
            return values;
        }
        do {
            acceptAll("DISTINCT", "ALL");
            if (!accept("*")) {
                values.add(expression());
            }
        } while (accept(","));
        close();
        return values;
    }

    private TsqlNode primary() {
        int from = pos;
        Token t = token(0);
        if (t == null) {
            throw error("");
        }
        switch (t.type()) {
            case NUMBER, STRING -> {
                return leaf(Kind.LITERAL);
            }
            case VARIABLE -> {
                return leaf(Kind.VARIABLE);
            }
            case SYMBOL -> {
                if (is("(")) {
                    return parenthesized(from);
                }
                if (is("$") || is(".")) {
                    pos++;
                    return primary();
                }
                if (NO_VALUE.contains(t.word())) {
                    throw error("");
                }
                throw unknown();
            }
            default -> {
            }
        }
        String w = t.word();
        if (NO_VALUE.contains(w)) {
            throw error("");
        }
        if (w.equals("CASE")) {
            return caseExpression();
        }
        if (w.equals("EXISTS") && word(1).equals("(")) {
            pos += 2;
            TsqlNode body = query();
            close();
            return node(Kind.PREDICATE, from, "EXISTS", List.of(body));
        }
        if (w.equals("NEXT") && word(1).equals("VALUE") && word(2).equals("FOR")) {
            pos += 3;
            return name();
        }
        if (w.equals("NULL") || w.equals("DEFAULT")) {
            return leaf(Kind.LITERAL);
        }
        StringBuilder text = new StringBuilder(t.text());
        pos++;
        while (is(".") && (word(1).equals(".") || token(1) != null
                && (token(1).type() == Type.WORD || token(1).type() == Type.QUOTED))) {
            text.append('.');
            pos++;
            if (!is(".")) {
                text.append(token(0).text());
                pos++;
            }
        }
        if (is("::")) {
            pos++;
            pos++;
            if (is("(")) {
                return node(Kind.CALL, from, text.toString(), arguments());
            }
            return node(Kind.NAME, from, text.toString(), List.of());
        }
        if (!is("(")) {
            return node(Kind.NAME, from, text.toString(), List.of());
        }
        String function = text.toString().toUpperCase(java.util.Locale.ROOT);
        if (function.equals("CAST") || function.equals("TRY_CAST") || function.equals("PARSE")
                || function.equals("TRY_PARSE")) {
            pos++;
            TsqlNode value = expression();
            expect("AS", ")");
            dataType();
            if (accept("USING")) {
                expression();
            }
            close();
            return node(Kind.CALL, from, function, List.of(value));
        }
        // Sintassi proprie di una funzione (JSON, TRIM, ricerca a testo intero): si salta il contenuto.
        if (function.startsWith("JSON") || function.startsWith("OPEN") || function.equals("TRIM")
                || function.startsWith("CONTAINS") || function.startsWith("FREETEXT") || function.equals("UPDATE")) {
            balanced();
            return node(Kind.CALL, from, function, List.of());
        }
        return node(Kind.CALL, from, text.toString(), arguments());
    }

    private TsqlNode parenthesized(int from) {
        pos++;
        List<TsqlNode> values = new ArrayList<>();
        if (isAny("SELECT", "WITH")) {
            values.add(is("WITH") ? with() : query());
            close();
            return node(Kind.SUBQUERY, from, values);
        }
        do {
            values.add(expression());
        } while (accept(","));
        // (SELECT …) UNION (SELECT …) dentro una parentesi.
        if (isAny("UNION", "EXCEPT", "INTERSECT", "ORDER")) {
            throw unknown();
        }
        close();
        return node(Kind.LIST, from, values);
    }

    private TsqlNode caseExpression() {
        int from = pos++;
        List<TsqlNode> parts = new ArrayList<>();
        if (!is("WHEN")) {
            parts.add(expression());
        }
        if (!is("WHEN")) {
            if (eof() || isAny(";", "END", "THEN", "ELSE", "FROM")) {
                throw error("WHEN");
            }
            throw unknown();
        }
        while (accept("WHEN")) {
            parts.add(expression());
            if (!accept("THEN")) {
                if (eof() || isAny(";", "WHEN", "ELSE", "END") || type(Type.STRING) || type(Type.NUMBER)) {
                    throw error("THEN");
                }
                throw unknown();
            }
            parts.add(expression());
        }
        if (accept("ELSE")) {
            parts.add(expression());
        }
        expect("END", "FROM", ")", ",", "WHERE", "GROUP", "ORDER");
        return node(Kind.CASE, from, parts);
    }
}
