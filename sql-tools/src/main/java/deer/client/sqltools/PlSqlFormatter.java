package deer.client.sqltools;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Rientra un blocco PL/SQL: blocchi anonimi, procedure, funzioni, package,
 * corpi di tipo e trigger, con le istruzioni SQL al loro interno date a
 * {@link SqlFormatter}. Cambia soltanto spazi, a capo e maiuscole; davanti a
 * una struttura che non riconosce si ferma.
 */
final class PlSqlFormatter {
    /** La struttura non torna: la posizione è nel blocco. */
    static final class Unrecognized extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final int position;

        Unrecognized(int position) {
            super(null, null, false, false);
            this.position = position;
        }
    }

    private static final Set<String> WORDS = Set.of("BEGIN", "END", "IF", "THEN", "ELSIF", "ELSE", "LOOP", "FOR",
            "WHILE", "EXCEPTION", "WHEN", "DECLARE", "IS", "AS", "PROCEDURE", "FUNCTION", "PACKAGE", "BODY",
            "TRIGGER", "RETURN", "CREATE", "OR", "REPLACE", "IN", "OUT", "CURSOR", "TYPE", "RECORD", "OF", "EXIT",
            "CONTINUE", "RAISE", "NULL", "OPEN", "FETCH", "CLOSE", "COMMIT", "ROLLBACK", "PRAGMA", "CONSTANT",
            "CASE", "AND", "NOT");
    private static final Set<String> SQL_STARTS = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "WITH");
    /** Dopo queste la parentesi è staccata. */
    private static final Set<String> SPACED_PAREN = Set.of("IN", "AND", "OR", "IF", "VALUES", "EXISTS", "NOT",
            "ELSIF", "WHILE", "WHEN", "THEN", "ELSE", "RETURN", "AS", "IS", "ON", "OVER");

    private enum Kind { DECL, BODY, IF, LOOP, CASE, WHEN }

    private static final class Block {
        Kind kind;
        boolean handlers;

        Block(Kind kind) {
            this.kind = kind;
        }
    }

    /** Una riga scritta, o più righe se vanno a capo; {@code assign} è la colonna di {@code :=}. */
    private record Line(int level, String text, int assign) {}

    private final FormatOptions options;
    private final String source;
    private final SqlFlavor flavor;
    private final List<Token> tokens = new ArrayList<>();
    private final List<Integer> newlines = new ArrayList<>();
    private final Deque<Block> stack = new ArrayDeque<>();
    private final List<Line> out = new ArrayList<>();

    PlSqlFormatter(FormatOptions options, String source, SqlFlavor flavor) {
        this.options = options;
        this.source = source;
        this.flavor = flavor;
        int pending = 0;
        for (Token t : new SqlLexer(flavor).tokenize(source)) {
            if (t.type() == TokenType.WHITESPACE) {
                pending = (int) t.text().chars().filter(c -> c == '\n').count();
            } else {
                tokens.add(t);
                newlines.add(pending);
                pending = 0;
            }
        }
    }

    String format() {
        int i = 0;
        while (i < tokens.size()) {
            i = statement(i);
        }
        if (!stack.isEmpty()) {
            throw new Unrecognized(source.length());
        }
        return render();
    }

    private String word(int i) {
        if (i < 0 || i >= tokens.size()) {
            return "";
        }
        Token t = tokens.get(i);
        return t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER
                ? t.text().toUpperCase(Locale.ROOT) : "";
    }

    private boolean is(int i, String text) {
        return i >= 0 && i < tokens.size() && tokens.get(i).text().equals(text);
    }

    private Kind top() {
        return stack.isEmpty() ? null : stack.peek().kind;
    }

    private void require(boolean ok, int i) {
        if (!ok) {
            throw new Unrecognized(tokens.get(Math.min(i, tokens.size() - 1)).start());
        }
    }

    /** Scrive l'istruzione che comincia in {@code i} e restituisce la successiva. */
    private int statement(int i) {
        Token first = tokens.get(i);
        if (first.type() == TokenType.COMMENT) {
            if (newlines.get(i) == 0 && !out.isEmpty()) {
                Line last = out.removeLast();
                out.add(new Line(last.level, last.text + " " + first.text(), last.assign));
            } else {
                blank(i);
                out.add(new Line(stack.size(), first.text(), -1));
            }
            return i + 1;
        }
        blank(i);
        String w = word(i);
        switch (w) {
            case "BEGIN" -> {
                if (top() == Kind.DECL) {
                    stack.peek().kind = Kind.BODY;
                    write(i, i + 1, stack.size() - 1);
                } else {
                    write(i, i + 1, stack.size());
                    stack.push(new Block(Kind.BODY));
                }
                return i + 1;
            }
            case "DECLARE" -> {
                write(i, i + 1, stack.size());
                stack.push(new Block(Kind.DECL));
                return i + 1;
            }
            case "BEFORE", "AFTER", "INSTEAD" -> {
                // Le sezioni di un trigger composto: «BEFORE EACH ROW IS … END BEFORE EACH ROW;».
                if (top() != Kind.DECL) {
                    return other(i);
                }
                int end = until(i, "IS");
                write(i, end, stack.size());
                stack.push(new Block(Kind.DECL));
                return end;
            }
            case "END" -> {
                if (top() == Kind.WHEN) {
                    stack.pop();
                }
                require(!stack.isEmpty(), i);
                Kind closed = stack.pop().kind;
                String suffix = word(i + 1);
                require((closed == Kind.IF) == suffix.equals("IF") && (closed == Kind.LOOP) == suffix.equals("LOOP")
                        && (closed == Kind.CASE) == suffix.equals("CASE"), i);
                int end = until(i, ";");
                write(i, end, stack.size());
                return end;
            }
            case "EXCEPTION" -> {
                if (top() == Kind.WHEN) {
                    stack.pop();
                }
                require(top() == Kind.BODY, i);
                stack.peek().handlers = true;
                write(i, i + 1, stack.size() - 1);
                return i + 1;
            }
            case "WHEN" -> {
                if (top() == Kind.WHEN) {
                    stack.pop();
                }
                require(top() == Kind.CASE || (top() == Kind.BODY && stack.peek().handlers), i);
                int end = until(i, "THEN");
                write(i, end, stack.size());
                stack.push(new Block(Kind.WHEN));
                return end;
            }
            case "ELSE" -> {
                if (top() == Kind.WHEN) {
                    stack.pop();
                    write(i, i + 1, stack.size());
                    stack.push(new Block(Kind.WHEN));
                } else {
                    require(top() == Kind.IF, i);
                    write(i, i + 1, stack.size() - 1);
                }
                return i + 1;
            }
            case "ELSIF" -> {
                require(top() == Kind.IF, i);
                int end = until(i, "THEN");
                write(i, end, stack.size() - 1);
                return end;
            }
            case "IF" -> {
                int end = until(i, "THEN");
                write(i, end, stack.size());
                stack.push(new Block(Kind.IF));
                return end;
            }
            case "LOOP", "FOR", "WHILE" -> {
                int end = w.equals("LOOP") ? i + 1 : until(i, "LOOP");
                write(i, end, stack.size());
                stack.push(new Block(Kind.LOOP));
                return end;
            }
            case "CASE" -> {
                int end = i + 1;
                while (end < tokens.size() && !word(end).equals("WHEN")) {
                    end++;
                }
                require(end < tokens.size(), i);
                write(i, end, stack.size());
                stack.push(new Block(Kind.CASE));
                return end;
            }
            default -> {
                if (SQL_STARTS.contains(w) && !stack.isEmpty()) {
                    return sql(i, stack.size());
                }
                if (is(i, "<") && is(i + 1, "<")) {
                    int end = until(i, ">");
                    write(i, end + 1, stack.size());
                    return end + 1;
                }
                return other(i);
            }
        }
    }

    /** Dopo il primo {@code stop} fuori da parentesi e da un CASE. */
    private int until(int i, String stop) {
        int depth = 0;
        int cases = 0;
        for (int j = i; j < tokens.size(); j++) {
            String w = word(j);
            if (is(j, "(")) {
                depth++;
            } else if (is(j, ")")) {
                depth--;
            } else if (w.equals("CASE") && !word(j - 1).equals("END")) {
                cases++;
            } else if (w.equals("END") && cases > 0) {
                cases--;
            } else if (depth == 0 && cases == 0 && (is(j, stop) || w.equals(stop))) {
                return j + 1;
            }
        }
        throw new Unrecognized(tokens.get(i).start());
    }

    /** Intestazioni e istruzioni semplici: fino al {@code ;}, o all'{@code IS} che apre le dichiarazioni. */
    private int other(int i) {
        boolean header = false;
        boolean cursor = word(i).equals("CURSOR");
        boolean trigger = false;
        int depth = 0;
        int cases = 0;
        for (int j = i; j < tokens.size(); j++) {
            String w = word(j);
            if (is(j, "(")) {
                depth++;
            } else if (is(j, ")")) {
                depth--;
            } else if (w.equals("CASE")) {
                cases++;
            } else if (w.equals("END") && cases > 0) {
                cases--;
            }
            header |= w.equals("PROCEDURE") || w.equals("FUNCTION") || w.equals("PACKAGE") || w.equals("BODY");
            trigger |= w.equals("TRIGGER");
            if (depth != 0 || cases != 0) {
                continue;
            }
            if (is(j, ";")) {
                write(i, j + 1, stack.size());
                return j + 1;
            }
            if (trigger && w.equals("TRIGGER") && word(j - 1).equals("COMPOUND")) {
                write(i, j + 1, stack.size());
                stack.push(new Block(Kind.DECL));
                return j + 1;
            }
            if (trigger && j > i && (w.equals("BEGIN") || w.equals("DECLARE"))) {
                write(i, j, stack.size());
                return j;
            }
            if ((w.equals("IS") || w.equals("AS")) && header && !trigger && !word(j + 1).equals("LANGUAGE")
                    && !word(j + 1).equals("EXTERNAL")) {
                write(i, j + 1, stack.size());
                stack.push(new Block(Kind.DECL));
                return j + 1;
            }
            if (w.equals("IS") && cursor && SQL_STARTS.contains(word(j + 1))) {
                write(i, j + 1, stack.size());
                return sql(j + 1, stack.size() + 1);
            }
        }
        throw new Unrecognized(tokens.get(i).start());
    }

    /** Un'istruzione SQL: la formatta {@link SqlFormatter}, qui si rientra soltanto. */
    private int sql(int i, int level) {
        int end = until(i, ";");
        String body = source.substring(tokens.get(i).start(), tokens.get(end - 1).start()).stripTrailing();
        String formatted = new SqlFormatter(options).format(body, flavor);
        Token last = tokens.get(end - 2);
        String semicolon = last.type() == TokenType.COMMENT && last.text().startsWith("--") ? "\n;" : ";";
        out.add(new Line(level, formatted + semicolon, -1));
        return end;
    }

    private void blank(int i) {
        if (newlines.get(i) > 1 && !out.isEmpty()) {
            out.add(new Line(0, "", -1));
        }
    }

    // --- Una riga --------------------------------------------------------------------------------

    private String text(int i) {
        Token t = tokens.get(i);
        boolean dotted = is(i - 1, ".") || is(i + 1, ".");
        if (!dotted && (t.type() == TokenType.KEYWORD || WORDS.contains(word(i)))) {
            return options.keywordCase().apply(t.text());
        }
        if (t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER) {
            return options.identifierCase().apply(t.text());
        }
        return t.text();
    }

    private boolean space(int i) {
        Token prev = tokens.get(i - 1);
        Token cur = tokens.get(i);
        String p = prev.text();
        String c = cur.text();
        boolean adjacent = prev.end() == cur.start();
        if (adjacent && (CodeFormatter.COMPOUND.contains(p + c) || prev.type() == TokenType.UNKNOWN
                || cur.type() == TokenType.UNKNOWN || p.endsWith("."))) {
            return false;
        }
        if (c.equals(",") || c.equals(";") || c.equals(")") || c.equals(".") || c.equals("%") || c.equals("@")
                || p.equals("(") || p.equals(".") || p.equals("%") || p.equals("@")) {
            return false;
        }
        if (c.equals("(")) {
            boolean name = prev.type() == TokenType.IDENTIFIER || prev.type() == TokenType.QUOTED_IDENTIFIER
                    || prev.type() == TokenType.KEYWORD && adjacent;
            return !name || SPACED_PAREN.contains(word(i - 1));
        }
        if ((p.equals("-") || p.equals("+")) && i > 1) {
            Token before = tokens.get(i - 2);
            boolean unary = before.type() == TokenType.OPERATOR && !before.text().equals(")")
                    || before.type() == TokenType.KEYWORD;
            return !unary || c.equals("-");
        }
        return true;
    }

    /** I token da {@code from} a {@code to} come una riga, spezzata solo per commenti e lunghezza. */
    private String join(int from, int to, int level) {
        StringBuilder line = new StringBuilder();
        int lineStart = 0;
        for (int i = from; i < to; i++) {
            Token t = tokens.get(i);
            String text = text(i);
            if (i > from) {
                Token prev = tokens.get(i - 1);
                boolean lineComment = prev.type() == TokenType.COMMENT && prev.text().startsWith("--");
                boolean ownComment = t.type() == TokenType.COMMENT && newlines.get(i) > 0;
                boolean space = space(i);
                boolean tooLong = space && options.maxLineLength() > 0
                        && level * options.indent() + line.length() - lineStart + 1 + text.length()
                                > options.maxLineLength()
                        && (prev.text().equals(",") || word(i).equals("AND") || word(i).equals("OR")
                                || t.text().equals("|") && !prev.text().equals("|"));
                if (lineComment || ownComment || tooLong) {
                    line.append('\n').append(unit());
                    lineStart = line.length();
                } else if (space) {
                    line.append(' ');
                }
            }
            line.append(text);
        }
        return line.toString();
    }

    private String unit() {
        return options.useTabs() ? "\t" : " ".repeat(options.indent());
    }

    private void write(int from, int to, int level) {
        String parameters = parameters(from, to, level);
        String text = parameters != null ? parameters : join(from, to, level);
        int assign = text.indexOf('\n') < 0 && text.endsWith(";") ? text.indexOf(":=") : -1;
        out.add(new Line(level, text, assign));
    }

    /** Un'intestazione con più parametri: uno per riga. {@code null} se non lo è. */
    private String parameters(int from, int to, int level) {
        int open = -1;
        boolean header = false;
        for (int i = from; i < to && open < 0; i++) {
            header |= word(i).equals("PROCEDURE") || word(i).equals("FUNCTION");
            if (is(i, "(")) {
                open = i;
            }
        }
        if (!header || open < 0) {
            return null;
        }
        List<int[]> items = new ArrayList<>();
        int depth = 0;
        int start = open + 1;
        int close = -1;
        for (int i = open; i < to && close < 0; i++) {
            if (tokens.get(i).type() == TokenType.COMMENT) {
                return null;
            }
            if (is(i, "(")) {
                depth++;
            } else if (is(i, ")")) {
                if (--depth == 0) {
                    close = i;
                    items.add(new int[] {start, i});
                }
            } else if (is(i, ",") && depth == 1) {
                items.add(new int[] {start, i});
                start = i + 1;
            }
        }
        if (close < 0 || items.size() < 2) {
            return null;
        }
        List<String[]> parts = new ArrayList<>();
        int names = 0;
        int modes = 0;
        for (int[] item : items) {
            require(item[1] > item[0], item[0]);
            int type = item[0] + 1;
            while (type < item[1] && (word(type).equals("IN") || word(type).equals("OUT")
                    || word(type).equals("NOCOPY"))) {
                type++;
            }
            String[] p = {text(item[0]), type > item[0] + 1 ? join(item[0] + 1, type, 0) : "",
                type < item[1] ? join(type, item[1], level + 1) : ""};
            names = Math.max(names, p[0].length());
            modes = Math.max(modes, p[1].length());
            parts.add(p);
        }
        StringBuilder s = new StringBuilder(join(from, open, level));
        s.append(" (");
        for (int k = 0; k < parts.size(); k++) {
            String[] p = parts.get(k);
            s.append('\n').append(unit());
            if (options.leadingCommas() && k > 0) {
                s.append(", ");
            }
            String row = options.alignParameters()
                    ? pad(p[0], names) + ' ' + (modes > 0 ? pad(p[1], modes) + ' ' : "") + p[2]
                    : Arrays.stream(p).filter(x -> !x.isEmpty()).collect(Collectors.joining(" "));
            s.append(row.stripTrailing());
            if (!options.leadingCommas() && k < parts.size() - 1) {
                s.append(',');
            }
        }
        s.append("\n)");
        if (close + 1 < to) {
            if (space(close + 1)) {
                s.append(' ');
            }
            s.append(join(close + 1, to, level));
        }
        return s.toString();
    }

    private static String pad(String s, int width) {
        return s + " ".repeat(Math.max(0, width - s.length()));
    }

    private String render() {
        if (options.alignAssignments()) {
            align();
        }
        StringBuilder s = new StringBuilder();
        SqlLexer lexer = new SqlLexer(flavor);
        for (int k = 0; k < out.size(); k++) {
            Line line = out.get(k);
            if (k > 0) {
                s.append('\n');
            }
            if (line.text.isEmpty()) {
                continue;
            }
            String indent = unit().repeat(line.level);
            s.append(indent);
            // A capo dentro un testo o un commento non si rientra.
            for (Token t : lexer.tokenize(line.text)) {
                s.append(t.type() == TokenType.WHITESPACE ? t.text().replace("\n", "\n" + indent) : t.text());
            }
        }
        return s.toString();
    }

    private void align() {
        int from = 0;
        while (from < out.size()) {
            int to = from;
            int column = 0;
            while (to < out.size() && out.get(to).assign >= 0 && out.get(to).level == out.get(from).level) {
                column = Math.max(column, out.get(to).text.substring(0, out.get(to).assign).stripTrailing().length());
                to++;
            }
            for (int k = from; k < to; k++) {
                Line l = out.get(k);
                out.set(k, new Line(l.level, pad(l.text.substring(0, l.assign).stripTrailing(), column) + " "
                        + l.text.substring(l.assign), l.assign));
            }
            from = Math.max(to, from + 1);
        }
    }
}
