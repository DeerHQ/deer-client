package deer.client.analysis.querystats;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;

/**
 * Toglie i valori scritti in una query prima di salvarla: stringhe e numeri diventano segnaposto, i commenti
 * spariscono. I segnaposto hanno la forma che il motore sa spiegare ({@code $1}, {@code :v1}, {@code ?}).
 */
public final class LiteralMasker {
    private LiteralMasker() {}

    public static String mask(String sql, SqlFlavor flavor) {
        StringBuilder out = new StringBuilder();
        int n = highestParameter(sql, flavor);
        for (Token t : new SqlLexer(flavor).tokenize(sql)) {
            // In MySQL le virgolette racchiudono una stringa.
            boolean value = t.type() == TokenType.STRING || t.type() == TokenType.NUMBER
                    || (t.type() == TokenType.QUOTED_IDENTIFIER && flavor.backtickIdentifiers()
                            && t.text().startsWith("\""));
            if (value) {
                n++;
                out.append(flavor.dollarQuotes() ? "$" + n : flavor.qQuotes() ? ":v" + n : "?");
            } else if (t.type() == TokenType.COMMENT) {
                out.append(' ');
            } else {
                out.append(t.text());
            }
        }
        return out.toString().strip();
    }

    private static int highestParameter(String sql, SqlFlavor flavor) {
        int max = 0;
        for (Token t : new SqlLexer(flavor).tokenize(sql)) {
            if (t.type() == TokenType.PARAMETER && t.text().matches("\\$[0-9]{1,6}")) {
                max = Math.max(max, Integer.parseInt(t.text().substring(1)));
            }
        }
        return max;
    }
}
