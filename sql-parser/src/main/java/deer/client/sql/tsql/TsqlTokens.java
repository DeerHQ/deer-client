package deer.client.sql.tsql;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** I token di uno script, lotto per lotto, con variabili, temporanee e operatori ricomposti. */
final class TsqlTokens {
    enum Type { WORD, QUOTED, STRING, NUMBER, VARIABLE, SYMBOL }

    /**
     * @param word il testo in maiuscolo; vuoto per stringhe e nomi tra virgolette
     * @param firstOnLine vero se è il primo della sua riga
     */
    record Token(Type type, int start, int end, String text, String word, boolean firstOnLine) {}

    /** {@code tolerant}: nel lotto c'è qualcosa che non si legge, e non si possono dare errori. */
    record Batch(List<Token> tokens, boolean tolerant) {}

    private static final java.util.regex.Pattern PREFIX = java.util.regex.Pattern.compile("@{1,2}|#{1,2}|\\$");
    private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("[\\p{L}\\p{N}_$#@]+");
    private static final Set<String> PAIRS = Set.of("<>", "!=", "<=", ">=", "!<", "!>", "+=", "-=", "*=", "/=",
            "%=", "&=", "|=", "^=", "::", "||");

    private TsqlTokens() {}

    static List<Batch> of(String script) {
        List<Batch> batches = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        boolean tolerant = false;
        boolean newLine = true;
        SqlLexer.Cursor c = new SqlLexer(SqlFlavor.SQLSERVER).cursor(script, 0);
        while (c.next()) {
            TokenType kind = c.type();
            int start = c.start();
            int end = c.end();
            if (kind == TokenType.WHITESPACE) {
                for (int i = start; i < end; i++) {
                    newLine |= script.charAt(i) == '\n';
                }
                continue;
            }
            if (kind == TokenType.COMMENT) {
                tolerant |= script.startsWith("/*", start) && !script.substring(start, end).endsWith("*/");
                continue;
            }
            if (kind == TokenType.SLASH_TERMINATOR) {
                if (!current.isEmpty()) {
                    batches.add(new Batch(current, tolerant));
                    current = new ArrayList<>();
                }
                tolerant = false;
                newLine = true;
                continue;
            }
            String text = script.substring(start, end);
            Type type = switch (kind) {
                case STRING -> Type.STRING;
                case NUMBER -> Type.NUMBER;
                case QUOTED_IDENTIFIER -> Type.QUOTED;
                case KEYWORD, IDENTIFIER -> Type.WORD;
                default -> Type.SYMBOL;
            };
            if (type == Type.STRING) {
                tolerant |= !closed(text.substring(text.indexOf('\'') + 1), "'");
            } else if (type == Type.QUOTED) {
                tolerant |= !closed(text.substring(1), text.startsWith("[") ? "]" : "\"");
            }
            // Comandi del client, segnaposto SQLCMD e sequenze ODBC non sono T-SQL.
            tolerant |= text.equals("{") || newLine && (text.startsWith(":") || text.equals("!"))
                    || text.equals("(") && !current.isEmpty() && current.getLast().text().equals("$");
            Token last = current.isEmpty() ? null : current.getLast();
            boolean joined = last != null && last.end() == start;
            boolean first = newLine;
            newLine = false;
            if (joined && (PREFIX.matcher(last.text()).matches() && NAME.matcher(text).matches()
                    || text.equals(last.text()) && (text.equals("@") || text.equals("#")))) {
                current.removeLast();
                start = last.start();
                first = last.firstOnLine();
                text = last.text() + text;
                type = text.startsWith("@") ? Type.VARIABLE : Type.WORD;
            } else if (last != null && last.type() == Type.SYMBOL && type == Type.SYMBOL
                    && PAIRS.contains(last.text() + text) && (joined || !text.equals("|") && !text.equals(":"))) {
                current.removeLast();
                start = last.start();
                first = last.firstOnLine();
                text = last.text() + text;
            }
            String word = type == Type.STRING || type == Type.QUOTED ? "" : text.toUpperCase(Locale.ROOT);
            current.add(new Token(type, start, end, text, word, first));
        }
        if (!current.isEmpty()) {
            batches.add(new Batch(current, tolerant));
        }
        return batches;
    }

    private static boolean closed(String rest, String quote) {
        return rest.replace(quote + quote, "").endsWith(quote);
    }
}
