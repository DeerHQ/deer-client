package deer.client.app.sqleditor;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Il nome sotto il mouse o il cursore, con lo schema se è scritto davanti:
 * {@code vendite.ordini} dà schema {@code vendite} e nome {@code ordini}. I
 * nomi tra virgolette si restituiscono senza virgolette.
 */
public final class IdentifierAt {
    /** Oltre questa lunghezza il testo non si analizza. */
    public static final int MAX_TEXT = 300_000;

    /**
     * Un nome nel testo.
     *
     * @param schema il nome scritto prima del punto, o {@code null}
     * @param name il nome
     * @param start inizio del nome (senza schema) nel testo
     * @param end fine del nome nel testo
     * @param database il database di un nome a tre parti, o {@code null}
     */
    public record Name(String schema, String name, int start, int end, String database) {
        public Name(String schema, String name, int start, int end) {
            this(schema, name, start, end, null);
        }
    }

    private IdentifierAt() {}

    /**
     * Il nome alla posizione, se c'è.
     *
     * @param text il testo
     * @param index la posizione di un carattere
     * @param flavor il dialetto
     * @return il nome, vuoto se lì non c'è un identificatore
     */
    public static Optional<Name> at(String text, int index, SqlFlavor flavor) {
        if (text.length() > MAX_TEXT || index < 0 || index >= text.length()) {
            return Optional.empty();
        }
        List<Token> tokens = new ArrayList<>();
        int found = -1;
        for (Token t : new SqlLexer(flavor).tokenize(text)) {
            if (t.type() == TokenType.WHITESPACE || t.type() == TokenType.COMMENT) {
                continue;
            }
            if (t.start() <= index && index < t.end()) {
                found = tokens.size();
            }
            tokens.add(t);
        }
        if (found < 0 || !isName(tokens.get(found))) {
            return Optional.empty();
        }
        Token t = tokens.get(found);
        String schema = null;
        if (found >= 2 && tokens.get(found - 1).text().equals(".") && isName(tokens.get(found - 2))) {
            schema = unquote(tokens.get(found - 2).text());
        }
        String database = null;
        if (schema != null && found >= 4 && tokens.get(found - 3).text().equals(".")
                && isName(tokens.get(found - 4))) {
            database = unquote(tokens.get(found - 4).text());
        }
        return Optional.of(new Name(schema, unquote(t.text()), t.start(), t.end(), database));
    }

    private static boolean isName(Token t) {
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER;
    }

    static String unquote(String s) {
        if (s.length() < 2) {
            return s;
        }
        char open = s.charAt(0);
        char close = open == '[' ? ']' : open;
        if ((open == '"' || open == '`' || open == '[') && s.charAt(s.length() - 1) == close) {
            String inner = s.substring(1, s.length() - 1);
            return open == '[' ? inner : inner.replace(String.valueOf(open) + open, String.valueOf(open));
        }
        return s;
    }
}
