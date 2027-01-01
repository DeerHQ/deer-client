package deer.client.sqltools.editing;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.List;
import java.util.Optional;

/** Le sostituzioni automatiche scelte dall'utente, ciascuna scritta come {@code sigla=testo}. */
public final class Substitutions {
    private Substitutions() {}

    /**
     * La sostituzione della parola che finisce al cursore.
     *
     * @return la modifica; vuota se la parola non è una sigla o sta in un testo o in un commento
     */
    public static Optional<LineOps.Edit> at(String text, int caret, List<String> rules, SqlFlavor flavor) {
        int start = caret;
        while (start > 0 && (Character.isLetterOrDigit(text.charAt(start - 1)) || text.charAt(start - 1) == '_')) {
            start--;
        }
        if (start == caret || start > 0 && ".:@$\"`[".indexOf(text.charAt(start - 1)) >= 0) {
            return Optional.empty();
        }
        String word = text.substring(start, caret);
        for (String rule : rules) {
            int eq = rule.indexOf('=');
            if (eq > 0 && rule.substring(0, eq).strip().equalsIgnoreCase(word)) {
                String replacement = rule.substring(eq + 1).strip();
                if (replacement.isEmpty() || literal(text.substring(0, caret), flavor)) {
                    return Optional.empty();
                }
                int end = start + replacement.length();
                return Optional.of(new LineOps.Edit(start, caret, replacement, end, end));
            }
        }
        return Optional.empty();
    }

    private static boolean literal(String head, SqlFlavor flavor) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(head);
        Token last = tokens.get(tokens.size() - 1);
        return last.type() == TokenType.COMMENT || last.type() == TokenType.STRING
                || last.type() == TokenType.QUOTED_IDENTIFIER;
    }
}
