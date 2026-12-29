package deer.client.sql;

import java.util.ArrayList;
import java.util.List;

/**
 * Come mettere in uno script una query scritta da altri perché resti
 * un'istruzione a sé: non si spezza quella sotto il cursore, a quella prima si
 * aggiunge il punto e virgola se manca (prima dei suoi commenti finali), e la
 * query ne riceve uno se dopo c'è altro codice.
 *
 * @param terminatorAt dove va il terminatore mancante dell'istruzione prima, o -1
 * @param terminator il terminatore mancante, vuoto se non serve
 * @param at dove va il blocco, nello script com'era
 * @param before i ritorni a capo prima della query
 * @param query la query, con il suo terminatore se serve
 */
public record StatementInsertion(int terminatorAt, String terminator, int at, String before, String query) {

    /** Il testo da inserire in {@link #at}. */
    public String block() {
        return before + query + "\n";
    }

    /** Dove comincia la query nello script, dopo i due inserimenti. */
    public int queryStart() {
        return at + terminator.length() + before.length();
    }

    public static StatementInsertion plan(String script, int caret, String query, SqlFlavor flavor) {
        SqlScriptSplitter splitter = new SqlScriptSplitter(flavor);
        List<SqlStatement> statements = splitter.split(script);
        int at = caret;
        for (Token t : tokens(script, flavor)) {
            if (t.type() == TokenType.COMMENT && t.start() < caret && caret < t.end()) {
                at = t.end();
            }
        }
        SqlStatement previous = null;
        for (SqlStatement s : statements) {
            if (s.start() < at) {
                previous = s;
            }
        }
        int terminatorAt = -1;
        String terminator = "";
        if (previous != null) {
            at = Math.max(at, previous.end());
            int codeEnd = previous.start();
            Token closing = null;
            Token last = null;
            for (Token t : tokens(script, flavor)) {
                if (t.start() < previous.start() || t.type() == TokenType.WHITESPACE
                        || t.type() == TokenType.COMMENT) {
                    continue;
                }
                if (t.start() >= previous.end()) {
                    closing = t.type() == TokenType.SEMICOLON || t.type() == TokenType.SLASH_TERMINATOR ? t : null;
                    break;
                }
                last = t;
                codeEnd = t.end();
            }
            if (closing != null) {
                at = Math.max(at, closing.end());
            } else if (last == null || last.type() != TokenType.SEMICOLON) {
                terminatorAt = codeEnd;
                terminator = ";";
            } else if (flavor.slashTerminator()) {
                // Un blocco Oracle senza «/» ingloberebbe ciò che segue.
                terminatorAt = codeEnd;
                terminator = "\n/";
            }
        }
        int after = at;
        String text = query.strip();
        if (statements.stream().anyMatch(s -> s.start() >= after)) {
            text = terminated(text, flavor);
        }
        String before = at == 0 || script.substring(0, at).endsWith("\n\n") ? ""
                : script.charAt(at - 1) == '\n' ? "\n" : "\n\n";
        return new StatementInsertion(terminatorAt, terminator, at, before, text);
    }

    /** La query con il suo punto e virgola, messo se manca prima dei commenti finali. */
    public static String terminated(String query, SqlFlavor flavor) {
        int codeEnd = -1;
        TokenType last = null;
        for (Token t : tokens(query, flavor)) {
            if (t.type() != TokenType.WHITESPACE && t.type() != TokenType.COMMENT) {
                codeEnd = t.end();
                last = t.type();
            }
        }
        if (codeEnd < 0 || last == TokenType.SEMICOLON || last == TokenType.SLASH_TERMINATOR) {
            return query;
        }
        return query.substring(0, codeEnd) + ";" + query.substring(codeEnd);
    }

    private static List<Token> tokens(String script, SqlFlavor flavor) {
        List<Token> out = new ArrayList<>();
        SqlLexer.Cursor t = new SqlLexer(flavor).cursor(script, 0);
        while (t.next()) {
            out.add(new Token(t.type(), t.start(), t.end(), script.substring(t.start(), t.end())));
        }
        return out;
    }
}
