package deer.client.simulation;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * I nomi delle colonne di una {@code SELECT}, quando si leggono dal testo:
 * colonne semplici ({@code a}, {@code t.a}) e alias ({@code ... AS x}).
 * Basta un'espressione senza alias, o un {@code *}, e i nomi non si sanno:
 * allora non si controllano.
 */
final class SelectColumns {
    private SelectColumns() {}

    static Optional<List<String>> of(String sql, SqlFlavor flavor) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant).toList();
        if (tokens.isEmpty() || !word(tokens.getFirst(), "SELECT")) {
            return Optional.empty();
        }
        int i = 1;
        if (i < tokens.size() && (word(tokens.get(i), "DISTINCT") || word(tokens.get(i), "ALL"))) {
            i++;
        }
        List<List<Token>> items = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        int depth = 0;
        for (; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.text().equals("(")) {
                depth++;
            } else if (t.text().equals(")")) {
                depth--;
            }
            if (depth == 0 && (word(t, "FROM") || t.type() == TokenType.SEMICOLON)) {
                break;
            }
            if (depth == 0 && t.text().equals(",")) {
                items.add(current);
                current = new ArrayList<>();
                continue;
            }
            current.add(t);
        }
        items.add(current);
        List<String> names = new ArrayList<>();
        for (List<Token> item : items) {
            Optional<String> name = name(item);
            if (name.isEmpty()) {
                return Optional.empty();
            }
            names.add(name.get());
        }
        return Optional.of(names);
    }

    private static Optional<String> name(List<Token> item) {
        if (item.isEmpty()) {
            return Optional.empty();
        }
        Token last = item.getLast();
        if (item.size() >= 3 && word(item.get(item.size() - 2), "AS") && identifier(last)) {
            return Optional.of(unquote(last));
        }
        // a, t.a, s.t.a
        for (int i = 0; i < item.size(); i++) {
            boolean even = i % 2 == 0;
            if (even ? !identifier(item.get(i)) : !item.get(i).text().equals(".")) {
                return Optional.empty();
            }
        }
        return item.size() % 2 == 1 ? Optional.of(unquote(last)) : Optional.empty();
    }

    private static boolean identifier(Token t) {
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER;
    }

    private static boolean word(Token t, String w) {
        return (t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER) && t.text().equalsIgnoreCase(w);
    }

    private static String unquote(Token t) {
        String s = t.text();
        if (t.type() == TokenType.QUOTED_IDENTIFIER && s.length() >= 2) {
            return s.substring(1, s.length() - 1);
        }
        return s.toLowerCase(Locale.ROOT);
    }
}
