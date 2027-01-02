package deer.client.sqltools.review;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import deer.client.sql.review.CodeRule.Severity;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Una regola scritta dall'utente. Di testo: un'espressione regolare sul codice
 * senza i commenti. Di struttura: parole del codice in fila, dove {@code $x} è
 * una parola qualsiasi e {@code ...} un tratto qualsiasi della stessa istruzione;
 * spazi, maiuscole, commenti e testi fra apici non contano.
 *
 * @param id il nome, quello che si scrive in {@code lint:ignore}
 * @param message il rischio, come lo ha scritto l'utente
 */
public record UserRule(String id, boolean structural, String pattern, String message, Severity severity) {
    public UserRule {
        if (!id.matches("[a-zA-Z0-9_-]+")) {
            throw new IllegalArgumentException(id);
        }
        if (structural) {
            if (words(pattern).isEmpty()) {
                throw new IllegalArgumentException(pattern);
            }
        } else {
            Pattern.compile(pattern);
        }
    }

    /** Le posizioni trovate nel testo. */
    public List<Integer> find(String text, SqlFlavor flavor) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(text);
        List<Integer> out = new ArrayList<>();
        if (!structural) {
            char[] code = text.toCharArray();
            for (Token t : tokens) {
                if (t.type() == TokenType.COMMENT) {
                    for (int i = t.start(); i < t.end(); i++) {
                        code[i] = code[i] == '\n' ? '\n' : ' ';
                    }
                }
            }
            Matcher m = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE).matcher(new String(code));
            while (m.find()) {
                out.add(m.start());
            }
            return out;
        }
        List<Token> code = tokens.stream().filter(Token::significant).toList();
        List<String> wanted = words(pattern);
        for (int i = 0; i < code.size(); i++) {
            if (matches(code, i, wanted, 0)) {
                out.add(code.get(i).start());
            }
        }
        return out;
    }

    private static boolean matches(List<Token> code, int at, List<String> wanted, int w) {
        if (w == wanted.size()) {
            return true;
        }
        String want = wanted.get(w);
        if (want.equals("...")) {
            for (int i = at; i < code.size(); i++) {
                if (matches(code, i, wanted, w + 1)) {
                    return true;
                }
                if (code.get(i).type() == TokenType.SEMICOLON) {
                    return false;
                }
            }
            return false;
        }
        if (at >= code.size()) {
            return false;
        }
        boolean here = want.startsWith("$") && code.get(at).type() != TokenType.SEMICOLON
                || code.get(at).text().toUpperCase(Locale.ROOT).equals(want);
        return here && matches(code, at + 1, wanted, w + 1);
    }

    /** Le parole del modello, divise come quelle del codice. */
    private static List<String> words(String pattern) {
        List<String> out = new ArrayList<>();
        for (String part : pattern.strip().split("\\s+")) {
            if (part.equals("...") || part.startsWith("$")) {
                out.add(part);
            } else {
                new SqlLexer(SqlFlavor.STANDARD).tokenize(part).stream().filter(Token::significant)
                        .forEach(t -> out.add(t.text().toUpperCase(Locale.ROOT)));
            }
        }
        return out;
    }
}
