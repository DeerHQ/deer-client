package deer.client.db;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.List;
import java.util.Locale;

/**
 * I nomi dentro un pezzo di SQL scritto dal server: la condizione di un
 * indice, la formula di una colonna calcolata. Valgono le regole lessicali di
 * PostgreSQL: gli altri motori lì non nominano oggetti di uno schema, salvo
 * Oracle, che li scrive allo stesso modo.
 */
public final class SqlNames {
    private SqlNames() {}

    /**
     * Lo stesso testo per un'altra copia dello schema: gli oggetti di
     * {@code from} diventano quelli di {@code to}.
     *
     * @param to lo schema di arrivo; {@code null} per togliere il nome dello schema, come serve a un confronto
     */
    public static String moved(String text, String from, String to) {
        if (text == null || text.isEmpty() || from == null || from.isEmpty() || from.equals(to)) {
            return text;
        }
        List<Token> tokens = tokens(text);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            boolean qualifier = i + 1 < tokens.size() && tokens.get(i + 1).text().equals(".")
                    && (i == 0 || !tokens.get(i - 1).text().equals(".")) && names(t, from);
            if (!qualifier) {
                out.append(t.text());
            } else if (to == null) {
                i++;
            } else {
                out.append('"').append(to.replace("\"", "\"\"")).append('"');
            }
        }
        return out.toString();
    }

    /** Vero se il testo nomina questa colonna. */
    public static boolean mentions(String text, String column) {
        return !text.isEmpty() && tokens(text).stream().anyMatch(t -> names(t, column));
    }

    /** Vero se il testo contiene un nome che il dialetto legge come questa colonna. */
    public static boolean mentions(String text, String column, DatabasePlugin plugin) {
        if (text.isEmpty()) {
            return false;
        }
        var casing = plugin.identifierCase();
        List<String> columns = List.of(column);
        return new SqlLexer(plugin.flavor()).tokenize(text).stream().anyMatch(token -> switch (token.type()) {
            case IDENTIFIER, KEYWORD -> casing.resolve(token.text(), false, columns).isPresent();
            case QUOTED_IDENTIFIER -> casing.resolve(unquoted(token.text()), true, columns).isPresent();
            default -> false;
        });
    }

    private static String unquoted(String token) {
        char open = token.charAt(0);
        char close = open == '[' ? ']' : open;
        if (token.length() < 2 || token.charAt(token.length() - 1) != close) {
            return token;
        }
        String quote = String.valueOf(close);
        return token.substring(1, token.length() - 1).replace(quote + quote, quote);
    }

    /**
     * Il testo in minuscolo, tranne ciò che sta tra apici: due testi che cambiano solo per le maiuscole dei
     * nomi dicono la stessa cosa, {@code 'A'} e {@code 'a'} no.
     */
    public static String foldCase(String text) {
        return foldCase(text, true);
    }

    /** Come {@link #foldCase(String)}, con la scelta di conservare le maiuscole dei nomi tra virgolette. */
    public static String foldCase(String text, boolean ignoreQuotedCase) {
        StringBuilder out = new StringBuilder();
        for (Token t : tokens(text)) {
            boolean preserve = t.type() == TokenType.STRING
                    || !ignoreQuotedCase && t.type() == TokenType.QUOTED_IDENTIFIER;
            out.append(preserve ? t.text() : t.text().toLowerCase(Locale.ROOT));
        }
        return out.toString();
    }

    private static List<Token> tokens(String text) {
        return new SqlLexer(SqlFlavor.POSTGRESQL).tokenize(text);
    }

    private static boolean names(Token t, String name) {
        return t.type() == TokenType.QUOTED_IDENTIFIER ? t.text().equals('"' + name.replace("\"", "\"\"") + '"')
                : (t.type() == TokenType.IDENTIFIER || t.type() == TokenType.KEYWORD) && t.text().equals(name);
    }
}
