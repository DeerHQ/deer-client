package deer.client.sql;

import java.util.List;
import java.util.Locale;

/**
 * Riconosce in un sorgente le istruzioni costruite come testo a tempo di
 * esecuzione: le dipendenze che passano di lì il catalogo non le conosce.
 */
public final class DynamicSql {
    private DynamicSql() {}

    public static boolean uses(String source, SqlFlavor flavor) {
        if (source == null || source.isEmpty()) {
            return false;
        }
        List<Token> tokens = new SqlLexer(flavor).tokenize(source).stream().filter(Token::significant).toList();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            // Il corpo di una funzione tra dollari è una stringa: ci si guarda dentro.
            if (t.type() == TokenType.STRING && flavor.dollarQuotes() && t.text().startsWith("$")) {
                int open = t.text().indexOf('$', 1) + 1;
                if (open > 0 && t.text().length() >= 2 * open
                        && uses(t.text().substring(open, t.text().length() - open), flavor)) {
                    return true;
                }
                continue;
            }
            switch (word(tokens, i)) {
                case "DBMS_SQL", "SP_EXECUTESQL" -> {
                    return true;
                }
                case "EXECUTE", "EXEC" -> {
                    if (dynamic(tokens, i, flavor)) {
                        return true;
                    }
                }
                case "PREPARE" -> {
                    if (word(tokens, i + 2).equals("FROM")) {
                        return true;
                    }
                }
                default -> { }
            }
        }
        return false;
    }

    private static boolean dynamic(List<Token> tokens, int i, SqlFlavor flavor) {
        String before = word(tokens, i - 1);
        if (before.equals("GRANT") || before.equals("REVOKE") || before.equals("DENY") || i + 1 >= tokens.size()) {
            return false;
        }
        String next = word(tokens, i + 1);
        // EXECUTE FUNCTION nei trigger, EXECUTE AS nei permessi: non sono testo eseguito.
        if (next.equals("FUNCTION") || next.equals("PROCEDURE") || next.equals("ON") || next.equals("AS")
                || next.equals(",")) {
            return false;
        }
        if (flavor.dollarQuotes() || next.equals("IMMEDIATE") || next.equals("(")
                || tokens.get(i + 1).type() == TokenType.STRING) {
            return true;
        }
        // «EXEC @nome» chiama ciò che dice la variabile; «EXEC @esito = proc» no.
        // Il lessico separa la chiocciola dal nome: il segno di uguale sta un token più in là.
        return next.equals("@") && !word(tokens, i + 3).equals("=");
    }

    private static String word(List<Token> tokens, int i) {
        return i < 0 || i >= tokens.size() ? "" : tokens.get(i).text().toUpperCase(Locale.ROOT);
    }
}
