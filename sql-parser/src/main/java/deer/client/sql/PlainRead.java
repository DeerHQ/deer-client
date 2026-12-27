package deer.client.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Riconosce, con certezza e senza guardare il database, la lettura più
 * semplice: una sola {@code SELECT} di colonne da una sola tabella (o vista),
 * con un filtro, un ordinamento e un limite facoltativi. La sessione la può
 * leggere a blocchi dentro una transazione sua.
 *
 * <p>È una lista di ciò che è ammesso, non di ciò che è vietato: tutto quello
 * che non è scritto qui non passa, e nel dubbio la risposta è falso. Non
 * passano quindi le funzioni e le conversioni di tipo, le sottoquery, i
 * {@code WITH}, le giunzioni, gli aggregati e i raggruppamenti,
 * {@code DISTINCT}, {@code INTO}, {@code FOR UPDATE} e {@code FOR SHARE},
 * {@code UNION}, i parametri e più istruzioni insieme.
 *
 * <p>Il testo non dice che cosa c'è dietro un nome: può essere una vista che
 * chiama una funzione, e {@code t.h} può essere la funzione {@code h(t)}. Chi
 * esegue deve controllare nel catalogo il {@link Target}.
 */
public final class PlainRead {
    private static final SqlLexer LEXER = new SqlLexer(SqlFlavor.POSTGRESQL);
    /** Parole che non possono essere il nome di una colonna, di una tabella o di un alias. */
    private static final Set<String> RESERVED = Set.of("ALL", "AND", "ANY", "ARRAY", "AS", "ASC", "BETWEEN", "BY",
            "CASE", "CAST", "CROSS", "DESC", "DISTINCT", "ELSE", "END", "EXCEPT", "EXISTS", "FALSE", "FETCH", "FOR",
            "FROM", "FULL", "GROUP", "HAVING", "ILIKE", "IN", "INNER", "INTERSECT", "INTO", "IS", "JOIN", "LATERAL",
            "LEFT", "LIKE", "LIMIT", "NATURAL", "NOT", "NULL", "NULLS", "OFFSET", "ON", "ONLY", "OR", "ORDER",
            "OUTER", "RETURNING", "RIGHT", "ROW", "SELECT", "SOME", "TABLE", "TABLESAMPLE", "THEN", "TRUE",
            "UNION", "USING", "VALUES", "WHEN", "WHERE", "WINDOW", "WITH");
    /** Oltre queste parentesi una dentro l'altra non si guarda: non è un'istruzione semplice. */
    private static final int MAX_DEPTH = 32;

    /**
     * Che cosa la lettura nomina.
     *
     * @param table il nome dopo {@code FROM}, com'è scritto, anche con lo schema
     * @param columns le colonne scritte con un punto davanti ({@code a.nome}), con
     *     il nome come lo tiene il server: minuscolo senza virgolette
     */
    public record Target(String table, List<String> columns) {}

    private final List<Token> tokens;
    private final List<String> qualified = new ArrayList<>();
    private String table;
    private int at;
    private int depth;

    private PlainRead(List<Token> tokens) {
        this.tokens = tokens;
    }

    /**
     * Vero se l'istruzione è di certo una lettura semplice che può dare più di
     * {@code pageSize} righe: con un {@code LIMIT} che sta in una pagina non
     * c'è niente da leggere a blocchi.
     */
    public static boolean matches(String sql, int pageSize) {
        return target(sql, pageSize).isPresent();
    }

    /** Come {@link #matches}, con ciò che la lettura nomina; vuoto se non è una lettura semplice. */
    public static Optional<Target> target(String sql, int pageSize) {
        if (sql == null) {
            return Optional.empty();
        }
        PlainRead read = new PlainRead(LEXER.tokenize(sql).stream().filter(Token::significant).toList());
        return read.select(pageSize)
                ? Optional.of(new Target(read.table, List.copyOf(read.qualified))) : Optional.empty();
    }

    private boolean select(int pageSize) {
        if (!take("SELECT") || !selectList() || !take("FROM")) {
            return false;
        }
        int from = at;
        int before = qualified.size();
        if (!qualifiedName()) {
            return false;
        }
        // Lo schema davanti alla tabella non è una colonna.
        qualified.subList(before, qualified.size()).clear();
        table = tokens.subList(from, at).stream().map(Token::text).collect(java.util.stream.Collectors.joining());
        if (take("AS")) {
            if (!name()) {
                return false;
            }
        } else {
            name();
        }
        if (take("WHERE") && !condition()) {
            return false;
        }
        if (take("ORDER") && (!take("BY") || !orderList())) {
            return false;
        }
        if (take("LIMIT") && !take("ALL")) {
            if (!number()) {
                return false;
            }
            String limit = tokens.get(at - 1).text();
            if (limit.length() < 10 && limit.chars().allMatch(Character::isDigit)
                    && Integer.parseInt(limit) <= pageSize + 1) {
                return false;
            }
        }
        if (take("OFFSET") && !number()) {
            return false;
        }
        take(";");
        return at == tokens.size();
    }

    private boolean selectList() {
        do {
            if (take("*")) {
                continue;
            }
            if (!name()) {
                return false;
            }
            while (take(".")) {
                if (take("*")) {
                    break;
                }
                if (!name()) {
                    return false;
                }
                qualified.add(folded(tokens.get(at - 1)));
            }
            if (take("AS")) {
                if (!name()) {
                    return false;
                }
            } else {
                name();
            }
        } while (take(","));
        return true;
    }

    private boolean condition() {
        do {
            if (!predicate()) {
                return false;
            }
        } while (take("AND") || take("OR"));
        return true;
    }

    private boolean predicate() {
        while (take("NOT")) {
            // Le negazioni si consumano: non cambiano che cosa si legge.
        }
        if (take("(")) {
            if (++depth > MAX_DEPTH || !condition() || !take(")")) {
                return false;
            }
            depth--;
            return true;
        }
        if (!operand()) {
            return false;
        }
        if (comparison()) {
            return operand();
        }
        if (take("IS")) {
            take("NOT");
            return take("NULL") || take("TRUE") || take("FALSE");
        }
        boolean not = take("NOT");
        if (take("IN")) {
            if (!take("(")) {
                return false;
            }
            do {
                if (!literal()) {
                    return false;
                }
            } while (take(","));
            return take(")");
        }
        if (take("LIKE") || take("ILIKE")) {
            return literal();
        }
        if (take("BETWEEN")) {
            return operand() && take("AND") && operand();
        }
        // Una colonna booleana da sola.
        return !not;
    }

    /** {@code = <> != < > <= >=}; il lexer dà un token per carattere. */
    private boolean comparison() {
        if (take("=")) {
            return true;
        }
        if (take("<")) {
            if (!take("=")) {
                take(">");
            }
            return true;
        }
        if (take(">")) {
            take("=");
            return true;
        }
        return take("!") && take("=");
    }

    private boolean orderList() {
        do {
            if (!number() && !qualifiedName()) {
                return false;
            }
            if (!take("ASC")) {
                take("DESC");
            }
            if (take("NULLS") && !take("FIRST") && !take("LAST")) {
                return false;
            }
        } while (take(","));
        return true;
    }

    private boolean operand() {
        return literal() || qualifiedName();
    }

    private boolean literal() {
        if (take("NULL") || take("TRUE") || take("FALSE")) {
            return true;
        }
        if (take("-")) {
            return number();
        }
        if (at < tokens.size() && tokens.get(at).type() == TokenType.STRING && closed(tokens.get(at).text(), '\'')) {
            at++;
            return true;
        }
        return number();
    }

    private boolean number() {
        if (at < tokens.size() && tokens.get(at).type() == TokenType.NUMBER) {
            at++;
            return true;
        }
        return false;
    }

    private boolean qualifiedName() {
        if (!name()) {
            return false;
        }
        boolean dotted = false;
        while (take(".")) {
            if (!name()) {
                return false;
            }
            dotted = true;
        }
        if (dotted) {
            qualified.add(folded(tokens.get(at - 1)));
        }
        return true;
    }

    /** Il nome come lo tiene il server: tra virgolette com'è, altrimenti con le lettere ASCII minuscole. */
    private static String folded(Token token) {
        String text = token.text();
        if (token.type() == TokenType.QUOTED_IDENTIFIER) {
            return text.substring(1, text.length() - 1).replace("\"\"", "\"");
        }
        StringBuilder out = new StringBuilder(text);
        for (int i = 0; i < out.length(); i++) {
            char c = out.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                out.setCharAt(i, (char) (c + ('a' - 'A')));
            }
        }
        return out.toString();
    }

    private boolean name() {
        if (at >= tokens.size()) {
            return false;
        }
        Token t = tokens.get(at);
        boolean plain = (t.type() == TokenType.IDENTIFIER || t.type() == TokenType.KEYWORD)
                && !RESERVED.contains(t.text().toUpperCase(Locale.ROOT));
        if (plain || t.type() == TokenType.QUOTED_IDENTIFIER && closed(t.text(), '"')) {
            at++;
            return true;
        }
        return false;
    }

    /**
     * Vero se il testo comincia e finisce con le virgolette. Le stringhe con
     * un prefisso ({@code E'…'}) o tra dollari non passano: si leggono con
     * regole che qui non si controllano.
     */
    private static boolean closed(String text, char quote) {
        return text.length() >= 2 && text.charAt(0) == quote && text.charAt(text.length() - 1) == quote
                && text.chars().filter(c -> c == quote).count() % 2 == 0;
    }

    private boolean take(String word) {
        if (at < tokens.size() && tokens.get(at).type() != TokenType.STRING
                && tokens.get(at).type() != TokenType.QUOTED_IDENTIFIER
                && tokens.get(at).text().equalsIgnoreCase(word)) {
            at++;
            return true;
        }
        return false;
    }
}
