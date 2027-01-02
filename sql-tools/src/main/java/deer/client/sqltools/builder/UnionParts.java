package deer.client.sqltools.builder;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Una query unita con {@code UNION} e simili, parte per parte.
 *
 * @param queries le singole SELECT
 * @param operators fra una parte e la successiva ({@code UNION ALL}…), una in meno delle parti
 */
public record UnionParts(List<String> queries, List<String> operators) {

    public UnionParts {
        queries = List.copyOf(queries);
        operators = List.copyOf(operators);
    }

    /** Divide agli operatori di insieme fuori da ogni parentesi. */
    public static UnionParts split(String sql, SqlFlavor flavor) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant).toList();
        List<String> queries = new ArrayList<>();
        List<String> operators = new ArrayList<>();
        int depth = 0;
        int from = 0;
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            String word = t.text().toUpperCase(Locale.ROOT);
            if (word.equals("(")) {
                depth++;
            } else if (word.equals(")")) {
                depth--;
            } else if (depth == 0 && Set.of("UNION", "INTERSECT", "EXCEPT", "MINUS").contains(word)
                    && t.type() != TokenType.STRING) {
                queries.add(sql.substring(from, t.start()).strip());
                int end = t.end();
                if (i + 1 < tokens.size() && tokens.get(i + 1).text().equalsIgnoreCase("ALL")) {
                    end = tokens.get(++i).end();
                    word += " ALL";
                }
                operators.add(word);
                from = end;
            }
        }
        queries.add(sql.substring(from).strip());
        return new UnionParts(queries, operators);
    }

    public String join() {
        StringBuilder out = new StringBuilder(queries.getFirst());
        for (int i = 1; i < queries.size(); i++) {
            String part = queries.get(i);
            out.append('\n').append(operators.get(i - 1)).append('\n').append(part);
        }
        return out.toString();
    }

    /**
     * Il corpo di un {@code CREATE VIEW … AS corpo}, o il testo com'è se non si trova.
     */
    public static String viewBody(String ddl, SqlFlavor flavor) {
        int depth = 0;
        boolean view = false;
        for (Token t : new SqlLexer(flavor).tokenize(ddl)) {
            if (!t.significant()) {
                continue;
            }
            String word = t.text().toUpperCase(Locale.ROOT);
            if (word.equals("(")) {
                depth++;
            } else if (word.equals(")")) {
                depth--;
            } else if (word.equals("VIEW")) {
                view = true;
            } else if (view && depth == 0 && word.equals("AS")) {
                return ddl.substring(t.end()).strip();
            }
        }
        return ddl.strip();
    }
}
