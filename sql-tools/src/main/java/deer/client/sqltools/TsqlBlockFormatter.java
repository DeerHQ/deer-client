package deer.client.sqltools;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Rientra un lotto T-SQL con codice procedurale: procedure, funzioni e
 * trigger, BEGIN/END, TRY/CATCH, IF e WHILE; le istruzioni SQL al loro
 * interno le formatta {@link SqlFormatter}. Il punto e virgola è facoltativo,
 * quindi le istruzioni si separano anche dalla parola che le comincia. Cambia
 * soltanto spazi, a capo e maiuscole.
 */
final class TsqlBlockFormatter {
    private static final Set<String> SQL = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "WITH");
    private static final Set<String> ALWAYS = Set.of("BEGIN", "WHILE", "ELSE", "DECLARE", "RETURN", "PRINT", "THROW",
            "RAISERROR", "COMMIT", "ROLLBACK", "BREAK", "CONTINUE", "GOTO", "WAITFOR", "OPEN", "CLOSE",
            "DEALLOCATE", "TRUNCATE", "CREATE", "USE");
    private static final Set<String> OBJECTS = Set.of("TABLE", "VIEW", "PROCEDURE", "PROC", "FUNCTION", "TRIGGER",
            "INDEX", "COLUMN", "CONSTRAINT", "SCHEMA", "SEQUENCE", "TYPE");
    private static final Set<String> ROUTINES = Set.of("PROCEDURE", "PROC", "FUNCTION", "TRIGGER");
    private static final Set<String> WORDS = Set.of("BEGIN", "END", "TRY", "CATCH", "IF", "ELSE", "WHILE", "DECLARE",
            "SET", "RETURN", "PRINT", "THROW", "RAISERROR", "EXEC", "EXECUTE", "PROCEDURE", "PROC", "FUNCTION",
            "TRIGGER", "CREATE", "ALTER", "AS", "OUTPUT", "NOCOUNT", "RETURNS", "TRAN", "TRANSACTION", "COMMIT",
            "ROLLBACK", "BREAK", "CONTINUE");

    private record Line(int level, String text) {}

    private final FormatOptions options;
    private final String source;
    private final List<Token> tokens = new ArrayList<>();
    private final List<Integer> newlines = new ArrayList<>();
    private final List<Line> out = new ArrayList<>();

    TsqlBlockFormatter(FormatOptions options, String source) {
        this.options = options;
        this.source = source;
        int pending = 0;
        for (Token t : new SqlLexer(SqlFlavor.SQLSERVER).tokenize(source)) {
            if (t.type() == TokenType.WHITESPACE) {
                pending = (int) t.text().chars().filter(c -> c == '\n').count();
            } else {
                tokens.add(t);
                newlines.add(pending);
                pending = 0;
            }
        }
    }

    /** Vero se il lotto ha codice procedurale; gli altri li formatta {@link SqlFormatter}. */
    static boolean procedural(String batch) {
        List<Token> words = new SqlLexer(SqlFlavor.SQLSERVER).tokenize(batch).stream().filter(Token::significant)
                .toList();
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i).text().toUpperCase(Locale.ROOT);
            String next = i + 1 < words.size() ? words.get(i + 1).text().toUpperCase(Locale.ROOT) : "";
            if (w.equals("BEGIN") || w.equals("DECLARE") || i == 0 && (w.equals("IF") || w.equals("WHILE"))
                    || (w.equals("CREATE") || w.equals("ALTER")) && (ROUTINES.contains(next) || next.equals("OR"))) {
                return true;
            }
        }
        return false;
    }

    String format() {
        int i = 0;
        while (i < tokens.size()) {
            i = statement(i, 0);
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

    private String symbol(int i) {
        return i >= 0 && i < tokens.size() ? tokens.get(i).text() : "";
    }

    private PlSqlFormatter.Unrecognized unrecognized(int i) {
        return new PlSqlFormatter.Unrecognized(i < tokens.size() ? tokens.get(i).start() : source.length());
    }

    private int comments(int i, int level) {
        while (i < tokens.size() && tokens.get(i).type() == TokenType.COMMENT) {
            if (newlines.get(i) == 0 && !out.isEmpty()) {
                Line last = out.removeLast();
                out.add(new Line(last.level, last.text + " " + tokens.get(i).text()));
            } else {
                blank(i);
                out.add(new Line(level, tokens.get(i).text()));
            }
            i++;
        }
        return i;
    }

    private int statement(int i, int level) {
        i = comments(i, level);
        if (i >= tokens.size()) {
            return i;
        }
        blank(i);
        String w = word(i);
        String next = word(i + 1);
        if (symbol(i).equals(";")) {
            if (out.isEmpty()) {
                out.add(new Line(level, ";"));
            } else {
                Line last = out.removeLast();
                out.add(new Line(last.level, last.text + (last.text.contains("--") ? "\n;" : ";")));
            }
            return i + 1;
        }
        if (w.equals("BEGIN") && !next.equals("TRAN") && !next.equals("TRANSACTION") && !next.equals("DISTRIBUTED")) {
            return block(i, level);
        }
        if (w.equals("END")) {
            throw unrecognized(i);
        }
        if (w.equals("IF") || w.equals("WHILE")) {
            return condition(i, i, level);
        }
        if ((w.equals("CREATE") || w.equals("ALTER")) && (ROUTINES.contains(next) || next.equals("OR"))) {
            return routine(i, level);
        }
        int end = end(i);
        if (SQL.contains(w)) {
            sql(i, end, level);
        } else {
            out.add(new Line(level, join(i, end)));
        }
        return end;
    }

    private int block(int i, int level) {
        String kind = word(i + 1);
        int body = kind.equals("TRY") || kind.equals("CATCH") ? i + 2 : i + 1;
        out.add(new Line(level, join(i, body)));
        int j = comments(body, level + 1);
        while (!word(j).equals("END")) {
            if (j >= tokens.size()) {
                throw unrecognized(i);
            }
            j = comments(statement(j, level + 1), level + 1);
        }
        int end = word(j + 1).equals("TRY") || word(j + 1).equals("CATCH") ? j + 2 : j + 1;
        if (symbol(end).equals(";")) {
            end++;
        }
        out.add(new Line(level, join(j, end)));
        return end;
    }

    /** IF o WHILE: la condizione su una riga, il corpo rientrato; {@code from} è l'ELSE di «ELSE IF». */
    private int condition(int from, int at, int level) {
        int body = end(at);
        boolean ifs = word(at).equals("IF");
        out.add(new Line(level, join(from, body)));
        int i = body(body, level);
        int after = i;
        while (after < tokens.size() && tokens.get(after).type() == TokenType.COMMENT) {
            after++;
        }
        if (!ifs || !word(after).equals("ELSE")) {
            return i;
        }
        comments(i, level);
        if (word(after + 1).equals("IF")) {
            return condition(after, after + 1, level);
        }
        out.add(new Line(level, join(after, after + 1)));
        return body(after + 1, level);
    }

    private int body(int i, int level) {
        int j = comments(i, level + 1);
        if (j >= tokens.size()) {
            throw unrecognized(i);
        }
        return statement(j, word(j).equals("BEGIN") ? level : level + 1);
    }

    /** Intestazione fino all'AS, un parametro per riga; il resto del lotto è il corpo. */
    private int routine(int i, int level) {
        int depth = 0;
        int as = -1;
        for (int j = i; j < tokens.size() && as < 0; j++) {
            depth += symbol(j).equals("(") ? 1 : symbol(j).equals(")") ? -1 : 0;
            String before = word(j - 1);
            if (depth == 0 && word(j).equals("AS") && !before.equals("EXEC") && !before.equals("EXECUTE")
                    && !symbol(j - 1).startsWith("@") && !symbol(j - 2).equals("@")) {
                as = j;
            }
        }
        if (as < 0) {
            throw unrecognized(i);
        }
        int from = i;
        int line = level;
        depth = 0;
        for (int j = i; j < as; j++) {
            depth += symbol(j).equals("(") ? 1 : symbol(j).equals(")") ? -1 : 0;
            // Il primo parametro va a capo, e così ognuno dopo una virgola.
            boolean first = from == i && depth <= 1 && (symbol(j).startsWith("@")) && j > i;
            boolean comma = symbol(j).equals(",") && depth <= 1 && from > i;
            if (first) {
                out.add(new Line(line, join(from, j)));
                from = j;
                line = level + 1;
            } else if (comma) {
                int cut = options.leadingCommas() ? j : j + 1;
                out.add(new Line(line, join(from, cut)));
                from = cut;
            }
        }
        out.add(new Line(line, join(from, as)));
        out.add(new Line(level, join(as, as + 1)));
        int j = comments(as + 1, level);
        while (j < tokens.size()) {
            j = comments(statement(j, level), level);
        }
        return j;
    }

    /** Dove finisce l'istruzione che comincia in {@code first}. */
    private int end(int first) {
        int depth = 0;
        int cases = 0;
        int j = first + 1;
        for (; j < tokens.size(); j++) {
            String w = word(j);
            if (symbol(j).equals("(")) {
                depth++;
            } else if (symbol(j).equals(")")) {
                depth--;
            } else if (w.equals("CASE")) {
                cases++;
            } else if (w.equals("END") && cases > 0) {
                cases--;
            } else if (depth == 0 && symbol(j).equals(";")) {
                return j + 1;
            } else if (depth == 0 && cases == 0 && (w.equals("END") || starts(j, first))) {
                break;
            }
        }
        // I commenti su righe loro appartengono a ciò che segue.
        while (j - 1 > first && tokens.get(j - 1).type() == TokenType.COMMENT && newlines.get(j - 1) > 0) {
            j--;
        }
        return j;
    }

    /** Vero se la parola in {@code j} apre un'istruzione nuova. */
    private boolean starts(int j, int first) {
        String w = word(j);
        String head = word(first);
        String prev = word(j - 1);
        if (w.isEmpty() || symbol(j - 1).equals(".") || symbol(j - 1).equals(",") || head.equals("MERGE")) {
            return false;
        }
        boolean grant = head.equals("GRANT") || head.equals("REVOKE") || head.equals("DENY");
        return switch (w) {
            case "IF" -> !(word(j + 1).equals("EXISTS") && OBJECTS.contains(prev));
            case "SELECT" -> !grant && !Set.of("UNION", "ALL", "EXCEPT", "INTERSECT", "FOR", "AS").contains(prev)
                    && !symbol(j - 1).equals("(") && !(head.equals("INSERT") && !seen(first, j, "SELECT", "VALUES",
                            "EXEC", "EXECUTE"))
                    && !(head.equals("WITH") && !seen(first, j, "SELECT", "INSERT", "UPDATE", "DELETE", "MERGE"));
            case "INSERT", "UPDATE", "DELETE", "MERGE" -> !grant && !Set.of("THEN", "ON", "FOR", "AFTER", "OF")
                    .contains(prev)
                    && !(head.equals("WITH") && !seen(first, j, "SELECT", "INSERT", "UPDATE", "DELETE", "MERGE"));
            case "SET" -> !head.equals("ALTER") && !(head.equals("UPDATE") && !seen(first, j, "SET"))
                    && !(head.equals("WITH") && seen(first, j, "UPDATE") && !seen(first, j, "SET"))
                    && !prev.equals("DELETE") && !prev.equals("UPDATE");
            case "EXEC", "EXECUTE" -> !grant && !prev.equals("WITH")
                    && !(head.equals("INSERT") && !seen(first, j, "SELECT", "VALUES", "EXEC", "EXECUTE"));
            case "DROP", "ALTER" -> !head.equals("ALTER") && !grant;
            case "FETCH" -> !head.equals("SELECT") && !head.equals("WITH");
            case "WITH" -> word(j + 2).equals("AS") && !symbol(j + 1).equals("(");
            default -> ALWAYS.contains(w) && !grant;
        };
    }

    private boolean seen(int from, int to, String... words) {
        int depth = 0;
        for (int i = from; i < to; i++) {
            depth += symbol(i).equals("(") ? 1 : symbol(i).equals(")") ? -1 : 0;
            if (depth == 0) {
                for (String w : words) {
                    if (word(i).equals(w)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void sql(int from, int to, int level) {
        boolean semicolon = symbol(to - 1).equals(";");
        Token last = tokens.get(semicolon ? to - 2 : to - 1);
        String body = source.substring(tokens.get(from).start(), last.end());
        String formatted = new SqlFormatter(options).format(body, SqlFlavor.SQLSERVER);
        boolean comment = last.type() == TokenType.COMMENT && last.text().startsWith("--");
        out.add(new Line(level, semicolon ? formatted + (comment ? "\n;" : ";") : formatted));
    }

    /** I token su una riga, con uno spazio dove ce n'era uno; a capo solo per i commenti. */
    private String join(int from, int to) {
        StringBuilder line = new StringBuilder();
        for (int i = from; i < to; i++) {
            Token t = tokens.get(i);
            if (i > from) {
                Token prev = tokens.get(i - 1);
                boolean afterComment = prev.type() == TokenType.COMMENT && prev.text().startsWith("--");
                if (afterComment || t.type() == TokenType.COMMENT && newlines.get(i) > 0) {
                    line.append('\n');
                } else if (prev.end() < t.start() && !t.text().equals(",") && !t.text().equals(";")
                        || prev.text().equals(",")) {
                    line.append(' ');
                }
            }
            boolean dotted = symbol(i - 1).equals(".") || symbol(i + 1).equals(".");
            if (!dotted && (t.type() == TokenType.KEYWORD || WORDS.contains(word(i)))) {
                line.append(options.keywordCase().apply(t.text()));
            } else if (t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER) {
                line.append(t.text().startsWith("@") ? t.text() : options.identifierCase().apply(t.text()));
            } else {
                line.append(t.text());
            }
        }
        return line.toString();
    }

    private void blank(int i) {
        if (newlines.get(i) > 1 && !out.isEmpty()) {
            out.add(new Line(0, ""));
        }
    }

    private String render() {
        String unit = options.useTabs() ? "\t" : " ".repeat(options.indent());
        SqlLexer lexer = new SqlLexer(SqlFlavor.SQLSERVER);
        StringBuilder s = new StringBuilder();
        for (int k = 0; k < out.size(); k++) {
            Line line = out.get(k);
            if (k > 0) {
                s.append('\n');
            }
            if (line.text.isEmpty()) {
                continue;
            }
            String indent = unit.repeat(line.level);
            s.append(indent);
            // A capo dentro un testo o un commento non si rientra.
            for (Token t : lexer.tokenize(line.text)) {
                s.append(t.type() == TokenType.WHITESPACE ? t.text().replace("\n", "\n" + indent) : t.text());
            }
        }
        return s.toString();
    }
}
